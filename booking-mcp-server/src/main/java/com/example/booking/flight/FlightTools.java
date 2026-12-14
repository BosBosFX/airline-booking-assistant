package com.example.booking.flight;

import com.example.booking.mcp.ToolExecutor;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpTool.McpAnnotations;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/** MCP adapter for flights. No rules here: they live in FlightService. */
@Component
public class FlightTools {

  private final FlightService flightService;
  private final ToolExecutor executor;

  public FlightTools(FlightService flightService, ToolExecutor executor) {
    this.flightService = flightService;
    this.executor = executor;
  }

  @McpTool(
      name = "search_flights",
      description =
          "Searches Oases Airlines flights from an origin to a destination airport on one date."
              + " Origin and destination are 3-letter airport codes, not city codes or names: map"
              + " the city the user names to its airport. Every Oases Airlines flight starts or"
              + " ends in Dubai (DXB): there is no flight between two other airports, so for such a"
              + " trip offer to search the two flights via DXB, which are two separate bookings. Returns up"
              + " to 10 flights, ordered by departure"
              + " time, with the fare classes that still have enough seats for the given number of"
              + " passengers, and the price per passenger and in total. Use this before"
              + " prepare_booking. Use it for availability and prices, not for the live status of a"
              + " flight (use get_flight_status). Returns an empty list when nothing is available;"
              + " do not invent flights.",
      annotations =
          @McpAnnotations(readOnlyHint = true, idempotentHint = true, openWorldHint = false))
  public CallToolResult searchFlights(
      @McpToolParam(
              description =
                  "Origin airport code, 3 letters, e.g. DXB. City codes such as LON or PAR are not"
                      + " accepted; use the city's airport (London is LHR).")
          String origin,
      @McpToolParam(
              description =
                  "Destination airport code, 3 letters, e.g. LHR. City codes such as LON or PAR are"
                      + " not accepted; use the city's airport (London is LHR).")
          String destination,
      @McpToolParam(
              description =
                  "Departure date in the origin's local time, yyyy-MM-dd. Not in the past.")
          String date,
      @McpToolParam(required = false, description = "Number of passengers, 1 to 6. Default 1.")
          Integer passengers) {
    return executor.run(
        "search_flights", () -> flightService.search(origin, destination, date, passengers));
  }

  @McpTool(
      name = "get_flight_status",
      description =
          "Gets the current status of one Oases Airlines flight on a date: scheduled and estimated"
              + " departure and arrival times, delay in minutes, and status (SCHEDULED, DELAYED,"
              + " DEPARTED, ARRIVED, CANCELLED). Use it when the user asks whether a flight is on"
              + " time. It does not need a booking.",
      annotations =
          @McpAnnotations(readOnlyHint = true, idempotentHint = true, openWorldHint = false))
  public CallToolResult getFlightStatus(
      @McpToolParam(description = "Flight number, e.g. OX101.") String flightNumber,
      @McpToolParam(description = "Departure date in the origin's local time, yyyy-MM-dd.")
          String date) {
    return executor.run("get_flight_status", () -> flightService.status(flightNumber, date));
  }
}
