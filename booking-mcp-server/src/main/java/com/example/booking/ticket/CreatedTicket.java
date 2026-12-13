package com.example.booking.support;

/**
 * What the tool returns. The email and summary are not echoed back: the user just agreed to them.
 */
public record CreatedTicket(String ticketReference, String status, String nextStep) {}
