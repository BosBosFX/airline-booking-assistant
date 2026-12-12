package com.example.booking.support;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * {@link PostgresIntegrationTest} plus a {@link FakeMcpServer} that the MCP client connects to. Its
 * API key is the one in application-test.yml, so the key header is checked on every call. Tests
 * that need the real MCP server later can replace this base class and keep their test bodies.
 */
public abstract class McpBackedIntegrationTest extends PostgresIntegrationTest {

  protected static final FakeMcpServer MCP =
      new FakeMcpServer(
          "test-key", "search_flights", "prepare_booking", "confirm_booking", "cancel_booking");

  @DynamicPropertySource
  static void mcpServerUrl(DynamicPropertyRegistry registry) {
    registry.add("spring.ai.mcp.client.streamable-http.connections.booking.url", MCP::url);
  }

  @BeforeEach
  void resetFakeMcpServer() {
    MCP.reset();
  }

  @AfterAll
  static void stopFakeMcpServer() {
    // Other subclasses share this server and context, so it is only reset, never stopped, here.
    MCP.reset();
  }
}
