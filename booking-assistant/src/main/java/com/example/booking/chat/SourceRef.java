package com.example.booking.chat;

/** A knowledge chunk that was given to the model, shown to the caller as a citation. */
public record SourceRef(String source, String title, String section) {}
