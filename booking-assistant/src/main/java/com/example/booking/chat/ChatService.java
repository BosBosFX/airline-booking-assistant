package com.example.booking.chat;

import com.example.booking.error.ErrorCode;
import com.example.booking.error.Problems;
import com.example.booking.logging.CorrelationIdFilter;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.document.Document;
import org.springframework.ai.session.advisor.SessionAdvisors;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

/**
 * Runs one user message through the ChatClient. Memory (the conversation history) and the tools are
 * wired into the client in {@link ChatClientConfig}; this class only starts a request on the right
 * conversation.
 */
@Service
public class ChatService {

  private static final Logger log = LoggerFactory.getLogger(ChatService.class);

  private final ChatClient chatClient;
  private final Clock clock;

  ChatService(ChatClient chatClient, Clock clock) {
    this.chatClient = chatClient;
    this.clock = clock;
  }

  public ChatResponse chat(ChatRequest request) {
    long start = System.nanoTime();
    ChatClientResponse response = prompt(request).call().chatClientResponse();
    log.info("chat outcome=ok durationMs={}", millisSince(start));
    return new ChatResponse(request.conversationId(), replyText(response), sources(response));
  }

  private static String replyText(ChatClientResponse response) {
    org.springframework.ai.chat.model.ChatResponse chatResponse = response.chatResponse();
    String text =
        chatResponse == null || chatResponse.getResult() == null
            ? null
            : chatResponse.getResult().getOutput().getText();
    return Objects.requireNonNullElse(text, "");
  }

  /**
   * The chunks the advisor gave the model, one entry per file and section. Empty when nothing
   * passed the similarity threshold, which is also when the model is told to say it does not know.
   */
  private static List<SourceRef> sources(ChatClientResponse response) {
    if (!(response.context().get(QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS)
        instanceof List<?> retrieved)) {
      return List.of();
    }
    return retrieved.stream()
        .filter(Document.class::isInstance)
        .map(doc -> ((Document) doc).getMetadata())
        .filter(meta -> meta.get("source") != null)
        .map(meta ->
            new SourceRef(
                meta.get("source").toString(),
                String.valueOf(meta.get("title")),
                String.valueOf(meta.get("section"))))
        .distinct()
        .toList();
  }

  /**
   * The reply as Server-Sent Events: many {@code token} events, then one {@code done}. Once the
   * stream has started the HTTP status can no longer change, so a failure becomes an {@code error}
   * event that carries the same ProblemDetail the REST API would have returned.
   */
  public Flux<ServerSentEvent<Object>> stream(ChatRequest request) {
    // Read now, on the request thread: the Reactor threads that run the stream have no MDC.
    String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
    long start = System.nanoTime();
    Flux<ServerSentEvent<Object>> tokens =
        prompt(request).stream()
            .content()
            .map(text -> ServerSentEvent.<Object>builder(text).event("token").build());
    ServerSentEvent<Object> done =
        ServerSentEvent.<Object>builder(Map.of("conversationId", request.conversationId()))
            .event("done")
            .build();
    return tokens
        .concatWith(Flux.just(done))
        .doOnComplete(() -> {
          // These callbacks run on Reactor threads, which have no MDC: put the id back.
          try (var ignored = MDC.putCloseable(CorrelationIdFilter.MDC_KEY, correlationId)) {
            log.info("chat stream outcome=ok durationMs={}", millisSince(start));
          }
        })
        .onErrorResume(failure -> Flux.just(errorEvent(failure, correlationId)));
  }

  private ServerSentEvent<Object> errorEvent(Throwable failure, String correlationId) {
    ErrorCode code = Problems.classify(failure);
    try (var ignored = MDC.putCloseable(CorrelationIdFilter.MDC_KEY, correlationId)) {
      if (code == ErrorCode.INTERNAL_ERROR) {
        log.error("chat stream failed", failure);
      } else {
        log.warn("chat stream failed code={} cause={}", code, failure.getClass().getSimpleName());
      }
    }
    return ServerSentEvent.<Object>builder(Problems.of(code, "/api/chat/stream", correlationId))
        .event("error")
        .build();
  }

  private ChatClient.ChatClientRequestSpec prompt(ChatRequest request) {
    return chatClient
        .prompt()
        // The model has no clock, so "tomorrow" or "20 Dec" needs today's date from us.
        .system(system -> system.param("today", LocalDate.now(clock).toString()))
        .user(request.message())
        .advisors(SessionAdvisors.session(request.sessionId()));
  }

  private static long millisSince(long startNanos) {
    return Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
  }
}
