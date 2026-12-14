package com.example.booking.booking;

import com.example.booking.flight.FareClass;
import com.example.booking.mcp.ToolExecutor;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import java.util.List;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpTool.McpAnnotations;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/** MCP adapter for bookings. No rules here: they live in BookingService. */
@Component
public class BookingTools {

  private final BookingService bookingService;
  private final ToolExecutor executor;

  public BookingTools(BookingService bookingService, ToolExecutor executor) {
    this.bookingService = bookingService;
    this.executor = executor;
  }

  @McpTool(
      name = "get_booking",
      description =
          "Gets one booking. Requires both the 6-character booking reference and the contact"
              + " email used when booking; if either does not match, the result is"
              + " BOOKING_NOT_FOUND. Ask the user for both; never guess them. Returns flight,"
              + " fare, passengers, status, total price and refund (if cancelled).",
      annotations =
          @McpAnnotations(readOnlyHint = true, idempotentHint = true, openWorldHint = false))
  public CallToolResult getBooking(
      @McpToolParam(description = "Booking reference, 6 characters, e.g. K7Q2ZP.") String reference,
      @McpToolParam(description = "Contact email of the booking.") String email) {
    return executor.run("get_booking", () -> bookingService.getBooking(reference, email));
  }

  @McpTool(
      name = "list_bookings_by_email",
      description =
          "Lists the bookings made with a contact email where one of the passengers has the"
              + " given last name. Both are required; ask the user for them. Returns references,"
              + " flights and status only, no passenger details; use get_booking for details."
              + " Returns an empty list when nothing matches; do not say whether the email"
              + " exists.",
      annotations =
          @McpAnnotations(readOnlyHint = true, idempotentHint = true, openWorldHint = false))
  public CallToolResult listBookingsByEmail(
      @McpToolParam(description = "Contact email used when booking.") String email,
      @McpToolParam(description = "Last name of a passenger on the booking (case-insensitive).")
          String lastName) {
    return executor.run(
        "list_bookings_by_email", () -> bookingService.listBookings(email, lastName));
  }

  @McpTool(
      name = "prepare_booking",
      description =
          "Step 1 of 2 to book a flight. Every parameter is required: before calling it, ask the"
              + " user for any missing detail (passenger names, contact email, fare class, date);"
              + " never guess or leave one out. Checks the flight, fare class and seats, and"
              + " returns a price summary plus a single-use confirmationToken that expires in 10"
              + " minutes. It does NOT book and does NOT hold seats. After calling it, show the"
              + " summary to the user (flight, times, fare, passengers, contact email, total"
              + " price), ask them to check the email, and ask for an explicit yes. Only after the"
              + " user says yes, call confirm_booking with the token. If the user changes anything,"
              + " call prepare_booking again.",
      annotations =
          @McpAnnotations(
              readOnlyHint = false,
              destructiveHint = false,
              idempotentHint = false,
              openWorldHint = false))
  public CallToolResult prepareBooking(
      @McpToolParam(description = "Flight number from search_flights, e.g. OX101.")
          String flightNumber,
      @McpToolParam(description = "Departure date (origin local), yyyy-MM-dd.") String date,
      @McpToolParam(description = "Fare class chosen by the user.") FareClass fareClass,
      @McpToolParam(description = "Passengers as on their passports.")
          List<PassengerName> passengers,
      @McpToolParam(description = "Contact email for the booking.") String email) {
    return executor.run(
        "prepare_booking",
        () -> bookingService.prepareBooking(flightNumber, date, fareClass, passengers, email));
  }

  @McpTool(
      name = "confirm_booking",
      description =
          "Step 2 of 2: creates the booking prepared by prepare_booking. Call ONLY after the user"
              + " explicitly said yes to the summary in their latest message. Requires the"
              + " confirmationToken from prepare_booking; never invent or alter it. Idempotent:"
              + " calling it again with the same token returns the same booking. If the token"
              + " expired, call prepare_booking again and ask the user again.",
      annotations =
          @McpAnnotations(
              readOnlyHint = false,
              destructiveHint = false,
              idempotentHint = true,
              openWorldHint = false))
  public CallToolResult confirmBooking(
      @McpToolParam(description = "Token returned by prepare_booking.") String confirmationToken) {
    return executor.run("confirm_booking", () -> bookingService.confirmBooking(confirmationToken));
  }

  @McpTool(
      name = "cancel_booking",
      description =
          "Cancels a booking in two calls. First call with reference and email only: nothing is"
              + " cancelled; it returns the refund amount and a confirmationToken. Show the refund"
              + " to the user and ask for an explicit yes. Only after the user says yes, call"
              + " again with the same reference, email and the confirmationToken to cancel. Saver"
              + " fares are non-refundable (refund 0). Calling again with the same token returns"
              + " the same result.",
      annotations =
          @McpAnnotations(
              readOnlyHint = false,
              destructiveHint = true,
              idempotentHint = true,
              openWorldHint = false))
  public CallToolResult cancelBooking(
      @McpToolParam(description = "Booking reference.") String reference,
      @McpToolParam(description = "Contact email of the booking.") String email,
      @McpToolParam(
              required = false,
              description =
                  "Leave empty on the first call. On the second call, the token from the first"
                      + " call, after the user said yes.")
          String confirmationToken) {
    return executor.run(
        "cancel_booking", () -> bookingService.cancelBooking(reference, email, confirmationToken));
  }
}
