package com.example.booking.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A tiny MCP server over streamable HTTP (stateless, JSON replies) for tests that need tools to be
 * discovered and called over the wire. It behaves like the real server in the one way that matters
 * here: a request without the right X-API-Key gets 401. It records every request, so a test can
 * check the headers the assistant sent.
 */
public class FakeMcpServer implements AutoCloseable {

  /** What the assistant sent: the JSON-RPC method and the headers we care about. */
  public record Received(
      String rpcMethod, String apiKey, String correlationId, String toolName, String traceparent) {}

  /**
   * A tool's answer: {@code text} is returned as the tool result, or as an error if {@code
   * isError}.
   */
  public record ToolOutput(String text, boolean isError) {
    public static ToolOutput ok(String text) {
      return new ToolOutput(text, false);
    }

    public static ToolOutput error(String code, String message) {
      return new ToolOutput(
          "{\"error\":{\"code\":\"" + code + "\",\"message\":\"" + message + "\"}}", true);
    }
  }

  private final JsonMapper json = JsonMapper.builder().build();
  private final HttpServer server;
  private final String expectedApiKey;
  private final List<String> toolNames;
  private final Map<String, Function<JsonNode, ToolOutput>> handlers = new LinkedHashMap<>();
  private final List<Received> received = new CopyOnWriteArrayList<>();
  private final AtomicInteger toolCallsToDrop = new AtomicInteger();

  /**
   * The tool names are fixed for the life of the server, because the assistant lists the tools once
   * and keeps them (like it would with the real server). Tests only change what each tool answers.
   */
  public FakeMcpServer(String expectedApiKey, String... toolNames) {
    this.expectedApiKey = expectedApiKey;
    this.toolNames = List.of(toolNames);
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

  /** Sets what a tool answers; the handler gets the call's arguments. */
  public FakeMcpServer tool(String name, Function<JsonNode, ToolOutput> handler) {
    handlers.put(name, handler);
    return this;
  }

  /**
   * The next {@code count} tool calls are recorded and then dropped: the server closes the
   * connection without answering, like a restart or a network cut. The handler does not run, so a
   * dropped call changes nothing, which is the case that is safe to retry.
   */
  public void dropNextToolCalls(int count) {
    toolCallsToDrop.set(count);
  }

  public void reset() {
    handlers.clear();
    received.clear();
    toolCallsToDrop.set(0);
  }

  public List<Received> received() {
    return List.copyOf(received);
  }

  public List<Received> toolCalls() {
    return received.stream().filter(r -> r.rpcMethod().equals("tools/call")).toList();
  }

  @Override
  public void close() {
    server.stop(0);
  }

  private void handle(HttpExchange exchange) throws IOException {
    try (exchange) {
      // The client's optional listening stream (GET) is not supported by this fake.
      if (!exchange.getRequestMethod().equals("POST")) {
        exchange.sendResponseHeaders(405, -1);
        return;
      }
      String apiKey = exchange.getRequestHeaders().getFirst("X-API-Key");
      if (!expectedApiKey.equals(apiKey)) {
        exchange.sendResponseHeaders(401, -1);
        return;
      }
      JsonNode request = json.readTree(exchange.getRequestBody().readAllBytes());
      String method = request.path("method").asString();
      received.add(
          new Received(
              method,
              apiKey,
              exchange.getRequestHeaders().getFirst("X-Correlation-Id"),
              request.path("params").path("name").asString(null),
              exchange.getRequestHeaders().getFirst("traceparent")));
      if (method.equals("tools/call")
          && toolCallsToDrop.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
        // Closing the exchange before any response header makes the JDK server close the socket.
        return;
      }
      if (!request.has("id")) { // a notification: nothing to answer
        exchange.sendResponseHeaders(202, -1);
        return;
      }
      Map<String, Object> result =
          switch (method) {
            case "initialize" ->
                Map.of(
                    "protocolVersion", request.path("params").path("protocolVersion").asString(),
                    "capabilities", Map.of("tools", Map.of()),
                    "serverInfo", Map.of("name", "fake-booking", "version", "1"));
            case "tools/list" -> Map.of("tools", toolList());
            case "tools/call" -> callTool(request.path("params"));
            default -> Map.of();
          };
      byte[] body =
          json.writeValueAsBytes(
              Map.of("jsonrpc", "2.0", "id", request.get("id"), "result", result));
      exchange.getResponseHeaders().set("Content-Type", "application/json");
      exchange.sendResponseHeaders(200, body.length);
      exchange.getResponseBody().write(body);
    }
  }

  private List<Map<String, Object>> toolList() {
    List<Map<String, Object>> list = new ArrayList<>();
    toolNames.forEach(name ->
        list.add(
            Map.of(
                "name",
                name,
                "description",
                "Fake " + name,
                "inputSchema",
                Map.of("type", "object", "properties", Map.of()))));
    return list;
  }

  private Map<String, Object> callTool(JsonNode params) {
    Function<JsonNode, ToolOutput> handler = handlers.get(params.path("name").asString());
    if (handler == null) {
      return Map.of(
          "content", List.of(Map.of("type", "text", "text", "no handler set")), "isError", true);
    }
    ToolOutput output = handler.apply(params.path("arguments"));
    return Map.of(
        "content", List.of(Map.of("type", "text", "text", output.text())),
        "isError", output.isError());
  }
}
