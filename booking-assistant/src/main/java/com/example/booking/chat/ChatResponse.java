package com.example.booking.chat;

import java.util.List;

/**
 * @param sources the knowledge sections given to the model for this answer, unique by file and
 *     section
 */
public record ChatResponse(String conversationId, String reply, List<SourceRef> sources) {}
