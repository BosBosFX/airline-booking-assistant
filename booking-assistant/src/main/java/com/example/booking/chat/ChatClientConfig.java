package com.example.booking.chat;

import com.example.booking.mcp.LoggingToolCallbackProvider;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.advisor.SessionAdvisors;
import org.springframework.ai.session.compaction.TurnCountTrigger;
import org.springframework.ai.session.compaction.WindowCompactionStrategy;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;

@Configuration
class ChatClientConfig {

  /** After 20 turns the history sent to the model is cut to the last 10 (the log is kept). */
  private static final int COMPACT_AFTER_TURNS = 20;

  private static final int KEEP_TURNS = 10;

  @Bean
  ChatClient chatClient(
      ChatClient.Builder builder,
      SessionService sessionService,
      ObjectProvider<ToolCallbackProvider> toolProviders,
      @Value("classpath:prompts/system.st") Resource systemPrompt) {
    // The tools are not listed here. The MCP client starter exposes the server's tools as a
    // ToolCallbackProvider, and the provider asks the server on the first request.
    ToolCallbackProvider[] tools =
        toolProviders
            .orderedStream()
            .map(LoggingToolCallbackProvider::new)
            .toArray(ToolCallbackProvider[]::new);
    return builder
        .defaultSystem(systemPrompt)
        .defaultAdvisors(
            SessionAdvisors.builder(sessionService)
                .compaction(
                    new TurnCountTrigger(COMPACT_AFTER_TURNS),
                    WindowCompactionStrategy.builder().lastTurns(KEEP_TURNS).build())
                .build())
        .defaultToolCallbacks(tools)
        .build();
  }
}
