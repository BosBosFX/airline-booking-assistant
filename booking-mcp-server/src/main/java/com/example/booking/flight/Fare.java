package com.example.booking.flight;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import java.math.BigDecimal;

/**
 * One fare class of a flight. There is deliberately no setter for seatsAvailable: seats change only
 * through FareRepository's conditional UPDATE, and an entity that can never be dirty can never
 * write a stale seat count back.
 */
@Entity
public class Fare {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  private Flight flight;

  @Enumerated(EnumType.STRING)
  private FareClass fareClass;

  @Column(name = "price_amount")
  private BigDecimal price;

  private String currency;

  private boolean refundable;

  private int seatsAvailable;

  protected Fare() {}

  // Used by test fixtures; production never creates flight data (the seed migration does).
  public Fare(
      Flight flight,
      FareClass fareClass,
      BigDecimal price,
      String currency,
      boolean refundable,
      int seatsAvailable) {
    this.flight = flight;
    this.fareClass = fareClass;
    this.price = price;
    this.currency = currency;
    this.refundable = refundable;
    this.seatsAvailable = seatsAvailable;
  }

  public Long getId() {
    return id;
  }

  public Flight getFlight() {
    return flight;
  }

  public FareClass getFareClass() {
    return fareClass;
  }

  public BigDecimal getPrice() {
    return price;
  }

  public String getCurrency() {
    return currency;
  }

  public boolean isRefundable() {
    return refundable;
  }

  public int getSeatsAvailable() {
    return seatsAvailable;
  }
}
