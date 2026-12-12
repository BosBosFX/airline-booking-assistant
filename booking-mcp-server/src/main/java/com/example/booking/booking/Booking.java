package com.example.booking.booking;

import com.example.booking.flight.Fare;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * A booking. The flight comes through the fare. Which transitions are allowed (for example "only a
 * CONFIRMED booking can be cancelled") is decided in BookingService, not here.
 */
@Entity
public class Booking {

  static final String CONFIRMED = "CONFIRMED";
  static final String CANCELLED = "CANCELLED";

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  private String reference;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  private Fare fare;

  private String contactEmail;

  private int passengerCount;

  private BigDecimal totalAmount;

  private String currency;

  private String status;

  private BigDecimal refundAmount;

  private Instant createdAt;

  private Instant cancelledAt;

  @OneToMany(mappedBy = "booking", cascade = CascadeType.ALL)
  @OrderBy("position")
  private List<Passenger> passengers = new ArrayList<>();

  protected Booking() {}

  /** A new booking is CONFIRMED; its passengers are numbered from 1 in the order given. */
  public Booking(
      String reference,
      Fare fare,
      String contactEmail,
      BigDecimal totalAmount,
      String currency,
      Instant createdAt,
      List<PassengerName> names) {
    this.reference = reference;
    this.fare = fare;
    this.contactEmail = contactEmail;
    this.passengerCount = names.size();
    this.totalAmount = totalAmount;
    this.currency = currency;
    this.status = CONFIRMED;
    this.createdAt = createdAt;
    int position = 1;
    for (PassengerName name : names) {
      passengers.add(new Passenger(this, position++, name.firstName(), name.lastName()));
    }
  }

  public void cancel(Instant at, BigDecimal refund) {
    this.status = CANCELLED;
    this.cancelledAt = at;
    this.refundAmount = refund;
  }

  public boolean isCancelled() {
    return CANCELLED.equals(status);
  }

  public Long getId() {
    return id;
  }

  public String getReference() {
    return reference;
  }

  public Fare getFare() {
    return fare;
  }

  public String getContactEmail() {
    return contactEmail;
  }

  public int getPassengerCount() {
    return passengerCount;
  }

  public BigDecimal getTotalAmount() {
    return totalAmount;
  }

  public String getCurrency() {
    return currency;
  }

  public String getStatus() {
    return status;
  }

  public BigDecimal getRefundAmount() {
    return refundAmount;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public Instant getCancelledAt() {
    return cancelledAt;
  }

  public List<Passenger> getPassengers() {
    return passengers;
  }
}
