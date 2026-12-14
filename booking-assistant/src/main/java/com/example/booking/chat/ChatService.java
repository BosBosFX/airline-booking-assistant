package com.example.booking.chat;

import com.example.booking.error.ErrorCode;
import com.example.booking.error.Problems;
import com.example.booking.logging.CorrelationIdFilter;
import com.example.booking.mcp.McpToolCallbacks;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.document.Document;
import org.springframework.ai.session.EventFilter;
import org.springframework.ai.session.SessionEvent;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.advisor.SessionAdvisors;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Runs one user message through the ChatClient. Memory (the conversation history) and the tools are
 * wired into the client in {@link ChatClientConfig}; this class starts a request on the right
 * conversation and hands the tools the user's own messages, which the email guard checks.
 */
@Service
public class ChatService {

  private static final Logger log = LoggerFactory.getLogger(ChatService.class);

  private final ChatClient chatClient;
  private final SessionService sessionService;
  private final Clock clock;

  ChatService(ChatClient chatClient, SessionService sessionService, Clock clock) {
    this.chatClient = chatClient;
    this.sessionService = sessionService;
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
    return sources(response.context());
  }

  private static List<SourceRef> sources(Map<String, Object> context) {
    if (!(context.get(QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS) instanceof List<?> retrieved)) {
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
   * The reply as Server-Sent Events: many {@code token} events, one {@code sources} event (the same
   * list as {@code sources} of POST /api/chat, {@code []} when nothing was retrieved), then one
   * {@code done}. Once the stream has started the HTTP status can no longer change, so a failure
   * becomes an {@code error} event that carries the same ProblemDetail the REST API would have
   * returned; the stream then has no {@code sources} event.
   */
  public Flux<ServerSentEvent<Object>> stream(ChatRequest request) {
    // Read now, on the request thread: the Reactor threads that run the stream have no MDC.
    String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
    long start = System.nanoTime();
    // The stream is built now, not on subscription: listing the tools can fail with a 503, and that
    // must still happen before the response starts. The Flux is subscribed once, so one holder is
    // enough. The advisor puts the retrieved chunks in the context of every streamed piece; after a
    // tool loop the last piece belongs to the last model round.
    AtomicReference<List<SourceRef>> retrieved = new AtomicReference<>(List.of());
    Flux<ServerSentEvent<Object>> tokens =
        prompt(request).stream()
            .chatClientResponse()
            .doOnNext(piece -> {
              if (piece.context().get(QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS) != null) {
                retrieved.set(sources(piece));
              }
            })
            .mapNotNull(ChatService::pieceText)
            .map(text -> ServerSentEvent.<Object>builder(text).event("token").build());
    // Built after the last token, so it holds what the last model round retrieved.
    Mono<ServerSentEvent<Object>> sourcesEvent =
        Mono.fromSupplier(
            () -> ServerSentEvent.<Object>builder(retrieved.get()).event("sources").build());
    ServerSentEvent<Object> done =
        ServerSentEvent.<Object>builder(Map.of("conversationId", request.conversationId()))
            .event("done")
            .build();
    return tokens
        .concatWith(sourcesEvent)
        .concatWith(Flux.just(done))
        .doOnComplete(() -> {
          // These callbacks run on Reactor threads, which have no MDC: put the id back.
          try (var ignored = MDC.putCloseable(CorrelationIdFilter.MDC_KEY, correlationId)) {
            log.info("chat stream outcome=ok durationMs={}", millisSince(start));
          }
        })
        .onErrorResume(failure -> Flux.just(errorEvent(failure, correlationId)));
  }

  /**
   * The text of one streamed piece; null for pieces without text: tool calls, empty pieces, and the
   * last chunk OpenAI adds for token usage, which has no choices at all.
   */
  private static String pieceText(ChatClientResponse piece) {
    org.springframework.ai.chat.model.ChatResponse chatResponse = piece.chatResponse();
    if (chatResponse == null || chatResponse.getResult() == null) {
      return null;
    }
    String text = chatResponse.getResult().getOutput().getText();
    return text == null || text.isEmpty() ? null : text;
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
        .advisors(SessionAdvisors.session(request.sessionId()))
        // The tool wrapper checks the contact email against these (EmailGuard).
        .toolContext(Map.of(McpToolCallbacks.USER_MESSAGES_KEY, userMessages(request)));
  }

  /**
   * Everything the user wrote in this conversation, including the message being answered. It reads
   * the whole log, not the shortened history the model gets. The synthetic filter is defensive: the
   * window compaction used here writes no summaries, but a summary would be the model's text and
   * must not count as the user's. The advisor stores the user's own words, not the policy text
   * added by the RAG advisor. A new conversation has no events yet.
   */
  private List<String> userMessages(ChatRequest request) {
    EventFilter usersOwn =
        EventFilter.builder().messageTypes(Set.of(MessageType.USER)).excludeSynthetic(true).build();
    List<String> messages = new ArrayList<>();
    for (SessionEvent event : sessionService.getEvents(request.sessionId(), usersOwn)) {
      messages.add(event.getMessage().getText());
    }
    messages.add(request.message());
    return messages;
  }

  private static long millisSince(long startNanos) {
    return Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
  }
}
