package com.example.booking.flight;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import java.time.Instant;

/** A flight as stored: instants in UTC; the airports carry the time zones for local times. */
@Entity
public class Flight {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  private String flightNumber;

  // The join column is named explicitly: the default would be origin_code.
  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "origin")
  private Airport origin;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "destination")
  private Airport destination;

  private Instant departureTime;

  private Instant arrivalTime;

  private String status;

  private int delayMinutes;

  protected Flight() {}

  // Used by test fixtures; production never creates flight data (the seed migration does).
  public Flight(
      String flightNumber,
      Airport origin,
      Airport destination,
      Instant departureTime,
      Instant arrivalTime,
      String status,
      int delayMinutes) {
    this.flightNumber = flightNumber;
    this.origin = origin;
    this.destination = destination;
    this.departureTime = departureTime;
    this.arrivalTime = arrivalTime;
    this.status = status;
    this.delayMinutes = delayMinutes;
  }

  public Long getId() {
    return id;
  }

  public String getFlightNumber() {
    return flightNumber;
  }

  public Airport getOrigin() {
    return origin;
  }

  public Airport getDestination() {
    return destination;
  }

  public Instant getDepartureTime() {
    return departureTime;
  }

  public Instant getArrivalTime() {
    return arrivalTime;
  }

  public String getStatus() {
    return status;
  }

  public int getDelayMinutes() {
    return delayMinutes;
  }
}
