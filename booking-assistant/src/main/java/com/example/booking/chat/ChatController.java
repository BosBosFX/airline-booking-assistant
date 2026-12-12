package com.example.booking.chat;

import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

/** Thin adapter: validation here, everything else in {@link ChatService}. */
@RestController
@RequestMapping("/api/chat")
class ChatController {

  private final ChatService chatService;

  ChatController(ChatService chatService) {
    this.chatService = chatService;
  }

  @PostMapping
  ChatResponse chat(@Valid @RequestBody ChatRequest request) {
    return chatService.chat(request);
  }

  /**
   * POST with the same body as {@link #chat}, so the message never appears in a URL. The browser
   * reads it with fetch; EventSource (GET only) is not used.
   */
  @PostMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  Flux<ServerSentEvent<Object>> stream(@Valid @RequestBody ChatRequest request) {
    return chatService.stream(request);
  }
}
