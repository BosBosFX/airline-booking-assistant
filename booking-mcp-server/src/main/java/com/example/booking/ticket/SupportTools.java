package com.example.booking.ticket;

import com.example.booking.mcp.ToolExecutor;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpTool.McpAnnotations;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/** MCP adapter for support tickets. No rules here: they live in SupportTicketService. */
@Component
public class SupportTools {

  private final SupportTicketService supportTicketService;
  private final ToolExecutor executor;

  public SupportTools(SupportTicketService supportTicketService, ToolExecutor executor) {
    this.supportTicketService = supportTicketService;
    this.executor = executor;
  }

  @McpTool(
      name = "create_support_ticket",
      description =
          "Creates a support ticket so that a person from the Oases Airlines support team contacts"
              + " the user by email. It does not transfer the chat: nobody joins this conversation,"
              + " and you must never say that you are transferring the user or that you are a"
              + " human. Use it when the user asks for a human, for a complaint, a special"
              + " assistance or medical need, a refund dispute, or anything the other tools and"
              + " the policies cannot settle, or after two failed attempts at the same task."
              + " Never use it for something the other tools can do (search, flight status,"
              + " booking lookups, booking, cancelling). If the user asks for a person for"
              + " something the tools can do, say you can do it here; offer the ticket only if"
              + " they still want a person. Before calling it: get the contact email"
              + " from the user (never guess it), write a short summary of the request from the"
              + " user's words, show the summary to the user and ask whether to send it. Call it"
              + " only after the user explicitly said yes in a later message. Never put card"
              + " numbers, passwords or other secrets in the summary. Calling it twice creates two"
              + " tickets. After it succeeds, give the user the ticket reference and say that a"
              + " person will contact them by email; do not promise an outcome.",
      annotations =
          @McpAnnotations(
              readOnlyHint = false,
              destructiveHint = false,
              idempotentHint = false,
              openWorldHint = false))
  public CallToolResult createSupportTicket(
      @McpToolParam(
              description =
                  "Kind of request: HUMAN_REQUEST (the user asks for a person), COMPLAINT,"
                      + " SPECIAL_ASSISTANCE (wheelchair, medical or other help), REFUND_DISPUTE"
                      + " (the user disagrees with a refund), OTHER.")
          TicketCategory category,
      @McpToolParam(
              description =
                  "Contact email exactly as the user wrote it in this conversation. Support"
                      + " answers to this address.")
          String email,
      @McpToolParam(
              description =
                  "The request in the user's words, as shown to the user and agreed by them. No"
                      + " card numbers or passwords.")
          String summary,
      @McpToolParam(required = false, description = "Optional. The user's name, if they gave it.")
          String name,
      @McpToolParam(
              required = false,
              description =
                  "Optional. A booking reference the user mentioned, as written. It is not"
                      + " checked.")
          String bookingReference) {
    return executor.run(
        "create_support_ticket",
        () -> supportTicketService.createTicket(category, email, summary, name, bookingReference));
  }
}
