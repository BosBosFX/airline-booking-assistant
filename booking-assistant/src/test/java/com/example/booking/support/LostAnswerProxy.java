package com.example.booking.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import tools.jackson.databind.json.JsonMapper;

/**
 * A pass-through in front of the real MCP server that can lose one answer: it forwards the next
 * {@code tools/call} to the server, waits for the server to finish, and then closes the connection
 * without passing the answer on. For the client this is a network cut after the request arrived,
 * the case in which a retry is only safe if the tool is idempotent.
 */
public final class LostAnswerProxy implements AutoCloseable {

  // Headers that the JDK HTTP client sets itself and refuses to take from the caller.
  private static final Set<String> NOT_COPIED =
      Set.of("host", "content-length", "connection", "expect", "upgrade");

  private final JsonMapper json = JsonMapper.builder().build();
  private final HttpClient client = HttpClient.newHttpClient();
  private final HttpServer server;
  private final String targetUrl;
  private final AtomicInteger answersToLose = new AtomicInteger();
  private final List<String> toolCalls = new CopyOnWriteArrayList<>();

  public LostAnswerProxy(String targetUrl) {
    this.targetUrl = targetUrl;
    try {
      server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
    server.createContext("/mcp", this::handle);
    server.start();
  }

  public String url() {
    return "http://localhost:" + server.getAddress().getPort();
  }

  /** The answers of the next {@code count} tool calls are lost, after the server did the work. */
  public void loseNextAnswers(int count) {
    answersToLose.set(count);
  }

  /** The tool names of the tools/call requests that were forwarded, in order. */
  public List<String> forwardedToolCalls() {
    return List.copyOf(toolCalls);
  }

  public void reset() {
    answersToLose.set(0);
    toolCalls.clear();
  }

  @Override
  public void close() {
    server.stop(0);
  }

  private void handle(HttpExchange exchange) throws IOException {
    try (exchange) {
      if (!exchange.getRequestMethod().equals("POST")) { // no listening stream, like the fake
        exchange.sendResponseHeaders(405, -1);
        return;
      }
      byte[] body = exchange.getRequestBody().readAllBytes();
      var request = json.readTree(body);
      boolean toolCall = request.path("method").asString("").equals("tools/call");
      if (toolCall) {
        toolCalls.add(request.path("params").path("name").asString());
      }
      HttpRequest.Builder forward =
          HttpRequest.newBuilder(URI.create(targetUrl + "/mcp"))
              .POST(HttpRequest.BodyPublishers.ofByteArray(body));
      exchange
          .getRequestHeaders()
          .forEach((name, values) -> {
            if (!NOT_COPIED.contains(name.toLowerCase())) {
              values.forEach(value -> forward.header(name, value));
            }
          });
      HttpResponse<byte[]> answer;
      try {
        answer = client.send(forward.build(), HttpResponse.BodyHandlers.ofByteArray());
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return;
      }
      if (toolCall && answersToLose.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
        return; // closed before any response header: the connection is dropped
      }
      answer
          .headers()
          .firstValue("Content-Type")
          .ifPresent(type -> exchange.getResponseHeaders().set("Content-Type", type));
      if (answer.body().length == 0) {
        exchange.sendResponseHeaders(answer.statusCode(), -1);
        return;
      }
      exchange.sendResponseHeaders(answer.statusCode(), answer.body().length);
      exchange.getResponseBody().write(answer.body());
    }
  }
}
