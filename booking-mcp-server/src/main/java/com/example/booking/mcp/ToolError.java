package com.example.booking.mcp;

/** The body of an error result: {"error": {"code": "...", "message": "..."}}. */
public record ToolError(String code, String message) {}
