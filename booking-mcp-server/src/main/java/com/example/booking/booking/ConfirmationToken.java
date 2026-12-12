package com.example.booking.booking;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * A single-use token. BOOK tokens carry a snapshot of the request (fare, passengers, email, price);
 * CANCEL tokens carry the booking and the refund quoted. fareId and bookingId are plain numbers,
 * not associations: the token is a snapshot that nothing navigates from.
 *
 * <p>Two static factories instead of one constructor, because each kind leaves half the fields
 * empty and a constructor full of nulls is easy to call wrongly.
 */
@Entity
public class ConfirmationToken {

  @Id private String token;

  @Enumerated(EnumType.STRING)
  private ConfirmationAction action;

  private Long fareId;

  private Long bookingId;

  private String contactEmail;

  @JdbcTypeCode(SqlTypes.JSON)
  private List<PassengerName> passengers;

  private Integer passengerCount;

  private BigDecimal quotedAmount;

  private String currency;

  private Instant createdAt;

  private Instant expiresAt;

  private Instant usedAt;

  protected ConfirmationToken() {}

  public static ConfirmationToken forBooking(
      String token,
      long fareId,
      String contactEmail,
      List<PassengerName> passengers,
      BigDecimal totalAmount,
      String currency,
      Instant createdAt,
      Instant expiresAt) {
    ConfirmationToken t = new ConfirmationToken();
    t.token = token;
    t.action = ConfirmationAction.BOOK;
    t.fareId = fareId;
    t.contactEmail = contactEmail;
    t.passengers = passengers;
    t.passengerCount = passengers.size();
    t.quotedAmount = totalAmount;
    t.currency = currency;
    t.createdAt = createdAt;
    t.expiresAt = expiresAt;
    return t;
  }

  public static ConfirmationToken forCancellation(
      String token,
      long bookingId,
      BigDecimal refund,
      String currency,
      Instant createdAt,
      Instant expiresAt) {
    ConfirmationToken t = new ConfirmationToken();
    t.token = token;
    t.action = ConfirmationAction.CANCEL;
    t.bookingId = bookingId;
    t.quotedAmount = refund;
    t.currency = currency;
    t.createdAt = createdAt;
    t.expiresAt = expiresAt;
    return t;
  }

  /** Marks a CANCEL token as used. */
  public void markUsed(Instant at) {
    this.usedAt = at;
  }

  /**
   * Marks a BOOK token as used and points it to its booking in the same step: the table requires a
   * used BOOK token to have a booking, which is what makes confirm idempotent.
   */
  public void markBooked(long bookingId, Instant at) {
    this.bookingId = bookingId;
    this.usedAt = at;
  }

  public String getToken() {
    return token;
  }

  public ConfirmationAction getAction() {
    return action;
  }

  public Long getFareId() {
    return fareId;
  }

  public Long getBookingId() {
    return bookingId;
  }

  public String getContactEmail() {
    return contactEmail;
  }

  public List<PassengerName> getPassengers() {
    return passengers;
  }

  public Integer getPassengerCount() {
    return passengerCount;
  }

  public BigDecimal getQuotedAmount() {
    return quotedAmount;
  }

  public String getCurrency() {
    return currency;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public Instant getExpiresAt() {
    return expiresAt;
  }

  public Instant getUsedAt() {
    return usedAt;
  }
}
