package com.example.booking.support;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

/**
 * A ChatModel that plays a script, so tests never call OpenAI. Each model call takes the next step:
 * plain text, a tool call, or a failure. When the script is empty it answers with a fixed text, so
 * simple tests need no script at all. Every prompt the model receives is kept, so a test can check
 * what the application sent (history, system prompt, tool results).
 */
public class ScriptedChatModel implements ChatModel {

  private final Deque<Function<Prompt, ChatResponse>> script = new ArrayDeque<>();
  private final List<Prompt> prompts = new CopyOnWriteArrayList<>();
  private final AtomicInteger streamChunksSent = new AtomicInteger();
  private final AtomicInteger streamsCancelled = new AtomicInteger();
  private volatile Duration streamChunkGap = Duration.ZERO;
  private volatile boolean streamOnAnotherThread;
  private volatile boolean streamEndsWithUsageChunk;

  public synchronized void reset() {
    script.clear();
    prompts.clear();
    streamChunksSent.set(0);
    streamsCancelled.set(0);
    streamChunkGap = Duration.ZERO;
    streamOnAnotherThread = false;
    streamEndsWithUsageChunk = false;
  }

  public synchronized ScriptedChatModel thenReply(String text) {
    script.add(prompt -> response(AssistantMessage.builder().content(text).build()));
    return this;
  }

  public synchronized ScriptedChatModel thenCallTool(
      String callId, String toolName, String argumentsJson) {
    return thenCallToolWith(callId, toolName, prompt -> argumentsJson);
  }

  /**
   * A tool call whose arguments depend on what the model has been shown so far, for example the
   * confirmation token that an earlier tool result carried. A real model does the same: it copies
   * the token from the conversation.
   */
  public synchronized ScriptedChatModel thenCallToolWith(
      String callId, String toolName, Function<Prompt, String> argumentsFromPrompt) {
    script.add(prompt -> {
      AssistantMessage.ToolCall call =
          new AssistantMessage.ToolCall(
              callId, "function", toolName, argumentsFromPrompt.apply(prompt));
      return response(AssistantMessage.builder().toolCalls(List.of(call)).build());
    });
    return this;
  }

  public synchronized ScriptedChatModel thenFail(RuntimeException failure) {
    script.add(prompt -> {
      throw failure;
    });
    return this;
  }

  /** Streamed text arrives with this pause between chunks, so a test can disconnect mid-stream. */
  public void streamChunksEvery(Duration gap) {
    this.streamChunkGap = gap;
  }

  /**
   * Streams emit on another thread, like the OpenAI client, whose responses arrive on its own
   * threads. Without this the whole stream runs on the request thread and a test cannot see whether
   * the current span (a thread-local) follows the stream to other threads.
   */
  public void streamOnAnotherThread() {
    this.streamOnAnotherThread = true;
  }

  /**
   * Text streams end with one more chunk that has no choices and only token counts, like OpenAI's
   * last chunk when it is asked for usage (gen_ai.client.token.usage).
   */
  public void streamEndsWithUsageChunk() {
    this.streamEndsWithUsageChunk = true;
  }

  /** Chunks of text that streams have emitted since the last {@link #reset()}. */
  public int streamChunksSent() {
    return streamChunksSent.get();
  }

  /** Streams that the application cancelled before they finished (a client that went away). */
  public int streamsCancelled() {
    return streamsCancelled.get();
  }

  /** Every prompt received since the last {@link #reset()}, oldest first. */
  public List<Prompt> prompts() {
    return List.copyOf(prompts);
  }

  public Prompt lastPrompt() {
    return prompts.getLast();
  }

  @Override
  public ChatResponse call(Prompt prompt) {
    prompts.add(prompt);
    Function<Prompt, ChatResponse> step;
    synchronized (this) {
      step = script.poll();
    }
    return step != null
        ? step.apply(prompt)
        : response(AssistantMessage.builder().content(defaultReply(prompt)).build());
  }

  /** Text arrives in word-sized chunks, like a real stream; a tool call arrives in one piece. */
  @Override
  public Flux<ChatResponse> stream(Prompt prompt) {
    Flux<ChatResponse> chunks = streamOnThisThread(prompt);
    return streamOnAnotherThread ? chunks.publishOn(Schedulers.boundedElastic()) : chunks;
  }

  private Flux<ChatResponse> streamOnThisThread(Prompt prompt) {
    return Flux.defer(() -> {
      ChatResponse full = call(prompt);
      AssistantMessage message = full.getResult().getOutput();
      if (message.hasToolCalls()) {
        return Flux.just(full);
      }
      Flux<String> chunks = Flux.fromArray(message.getText().split("(?<= )"));
      Duration gap = streamChunkGap;
      if (!gap.isZero()) {
        chunks = chunks.delayElements(gap);
      }
      Flux<ChatResponse> pieces =
          chunks
              .doOnNext(chunk -> streamChunksSent.incrementAndGet())
              .doOnCancel(streamsCancelled::incrementAndGet)
              .map(chunk -> response(AssistantMessage.builder().content(chunk).build()));
      return streamEndsWithUsageChunk ? pieces.concatWith(Flux.just(usageOnlyChunk())) : pieces;
    });
  }

  /** The ChatClient adds the tools to these options, so they must be tool-calling options. */
  @Override
  public ChatOptions getOptions() {
    return ToolCallingChatOptions.builder().build();
  }

  private static String defaultReply(Prompt prompt) {
    List<Message> messages = prompt.getInstructions();
    Message last = messages.getLast();
    if (!(last instanceof UserMessage user)) {
      return "Stub reply.";
    }
    // The policy advisor appends its context to the user's text; the echo keeps only the question.
    return "Stub reply to: " + user.getText().split("\n\nPolicy context", 2)[0];
  }

  private static ChatResponse usageOnlyChunk() {
    return new ChatResponse(
        List.of(), ChatResponseMetadata.builder().usage(new DefaultUsage(12, 3, 15)).build());
  }

  private static ChatResponse response(AssistantMessage message) {
    return new ChatResponse(List.of(new Generation(message)));
  }
}
