package com.example.booking.chat;

import java.util.List;

/**
 * @param sources knowledge documents the answer used; always empty until RAG is added
 */
public record ChatResponse(String conversationId, String reply, List<SourceRef> sources) {}
