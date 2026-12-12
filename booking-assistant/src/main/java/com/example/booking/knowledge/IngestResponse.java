package com.example.booking.knowledge;

/**
 * @param documents markdown files read
 * @param chunks chunks embedded and stored
 * @param vectorTable the table written to, which depends on the provider profile
 */
public record IngestResponse(int documents, int chunks, String vectorTable) {}
