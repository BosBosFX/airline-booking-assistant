package com.example.booking.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A tiny OpenAI API for tests that need the real OpenAI client (its timeout and retry settings)
 * without the network: {@code POST /v1/chat/completions} and {@code POST /v1/embeddings}. It counts
 * the requests per endpoint, and an endpoint can be made to hang, which is how a model that is too
 * slow looks from the outside. A hanging request waits on a latch until the server is closed, so
 * the server code has no timed sleep for it. Only the streaming mode sleeps between pieces, because
 * that delay is what is being simulated.
 */
public class FakeOpenAiServer implements AutoCloseable {

  private static final int EMBEDDING_SIZE = 1536;

  private final HttpServer server;
  private final ExecutorService executor = Executors.newCachedThreadPool();
  private final CountDownLatch release = new CountDownLatch(1);
  private final AtomicInteger chatCalls = new AtomicInteger();
  private final AtomicInteger embeddingCalls = new AtomicInteger();
  private volatile boolean chatHangs;
  private volatile boolean embeddingsHang;
  private volatile int streamPieces;
  private volatile long pieceDelayMillis;

  public FakeOpenAiServer() {
    try {
      server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
    // One thread per request: a retry must not queue behind the hanging attempt before it.
    server.setExecutor(executor);
    server.createContext("/v1/chat/completions", exchange -> handle(exchange, true));
    server.createContext("/v1/embeddings", exchange -> handle(exchange, false));
    server.start();
  }

  /** The value for {@code spring.ai.openai.base-url}. */
  public String baseUrl() {
    return "http://localhost:" + server.getAddress().getPort() + "/v1";
  }

  public void reset() {
    chatCalls.set(0);
    embeddingCalls.set(0);
    chatHangs = false;
    streamPieces = 0;
    embeddingsHang = false;
  }

  public void chatHangs() {
    chatHangs = true;
  }

  public void embeddingsHang() {
    embeddingsHang = true;
  }

  /** Chat answers as a stream of this many pieces, one every {@code delay}. */
  public void chatStreams(int pieces, java.time.Duration delay) {
    streamPieces = pieces;
    pieceDelayMillis = delay.toMillis();
  }

  public int chatCalls() {
    return chatCalls.get();
  }

  public int embeddingCalls() {
    return embeddingCalls.get();
  }

  @Override
  public void close() {
    release.countDown();
    server.stop(0);
    executor.shutdownNow();
  }

  private void handle(HttpExchange exchange, boolean chat) throws IOException {
    try (exchange) {
      exchange.getRequestBody().readAllBytes();
      (chat ? chatCalls : embeddingCalls).incrementAndGet();
      if (chat ? chatHangs : embeddingsHang) {
        awaitRelease();
        return; // the client has given up long ago; there is nobody to answer
      }
      if (chat && streamPieces > 0) {
        stream(exchange);
        return;
      }
      byte[] body = (chat ? chatCompletion() : embedding()).getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().set("Content-Type", "application/json");
      exchange.sendResponseHeaders(200, body.length);
      exchange.getResponseBody().write(body);
    }
  }

  private void stream(HttpExchange exchange) throws IOException {
    exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
    exchange.sendResponseHeaders(200, 0);
    var out = exchange.getResponseBody();
    for (int i = 0; i < streamPieces; i++) {
      String piece =
          "data: {\"id\":\"c\",\"object\":\"chat.completion.chunk\",\"created\":1,\"model\":\"fake\","
              + "\"choices\":[{\"index\":0,\"delta\":{\"content\":\"word \"}}]}\n\n";
      out.write(piece.getBytes(StandardCharsets.UTF_8));
      out.flush();
      try {
        Thread.sleep(pieceDelayMillis);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return;
      }
    }
    out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
  }

  private void awaitRelease() {
    try {
      release.await(60, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static String chatCompletion() {
    return """
    {"id":"chatcmpl-fake","object":"chat.completion","created":1,"model":"fake",
     "choices":[{"index":0,"finish_reason":"stop",
                 "message":{"role":"assistant","content":"Hello from the fake model."}}],
     "usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}
    """;
  }

  /** A unit vector: the cosine distance is undefined for a zero vector. */
  private static String embedding() {
    double[] vector = new double[EMBEDDING_SIZE];
    vector[0] = 1.0;
    return """
    {"object":"list","model":"fake",
     "data":[{"object":"embedding","index":0,"embedding":%s}],
     "usage":{"prompt_tokens":1,"total_tokens":1}}
    """
        .formatted(Arrays.toString(vector));
  }
}
