package com.example.booking.flight;

import java.time.LocalDate;
import java.util.List;

public record FlightSearchResult(
    String origin, String destination, LocalDate date, int passengers, List<FlightOffer> flights) {}
