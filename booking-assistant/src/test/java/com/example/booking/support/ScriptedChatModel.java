package com.example.booking.support;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import reactor.core.publisher.Flux;

/**
 * A ChatModel that plays a script, so tests never call OpenAI. Each model call takes the next step:
 * plain text, a tool call, or a failure. When the script is empty it answers with a fixed text, so
 * simple tests need no script at all. Every prompt the model receives is kept, so a test can check
 * what the application sent (history, system prompt, tool results).
 */
public class ScriptedChatModel implements ChatModel {

  private final Deque<Supplier<ChatResponse>> script = new ArrayDeque<>();
  private final List<Prompt> prompts = new CopyOnWriteArrayList<>();

  public synchronized void reset() {
    script.clear();
    prompts.clear();
  }

  public synchronized ScriptedChatModel thenReply(String text) {
    script.add(() -> response(AssistantMessage.builder().content(text).build()));
    return this;
  }

  public synchronized ScriptedChatModel thenCallTool(
      String callId, String toolName, String argumentsJson) {
    AssistantMessage.ToolCall call =
        new AssistantMessage.ToolCall(callId, "function", toolName, argumentsJson);
    script.add(() -> response(AssistantMessage.builder().toolCalls(List.of(call)).build()));
    return this;
  }

  public synchronized ScriptedChatModel thenFail(RuntimeException failure) {
    script.add(() -> {
      throw failure;
    });
    return this;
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
    Supplier<ChatResponse> step;
    synchronized (this) {
      step = script.poll();
    }
    return step != null
        ? step.get()
        : response(AssistantMessage.builder().content(defaultReply(prompt)).build());
  }

  /** Text arrives in word-sized chunks, like a real stream; a tool call arrives in one piece. */
  @Override
  public Flux<ChatResponse> stream(Prompt prompt) {
    return Flux.defer(() -> {
      ChatResponse full = call(prompt);
      AssistantMessage message = full.getResult().getOutput();
      if (message.hasToolCalls()) {
        return Flux.just(full);
      }
      return Flux.fromArray(message.getText().split("(?<= )"))
          .map(chunk -> response(AssistantMessage.builder().content(chunk).build()));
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

  private static ChatResponse response(AssistantMessage message) {
    return new ChatResponse(List.of(new Generation(message)));
  }
}
