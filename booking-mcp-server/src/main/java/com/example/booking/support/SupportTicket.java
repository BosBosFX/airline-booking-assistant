package com.example.booking.support;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * A request for a person to contact the user by email. bookingReference is a plain string, not an
 * association: it is not checked and may be wrong (a ticket is a request, not an authorisation).
 */
@Entity
public class SupportTicket {

  /** The only status for now; the table's CHECK allows nothing else. */
  static final String OPEN = "OPEN";

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  private String reference;

  @Enumerated(EnumType.STRING)
  private TicketCategory category;

  private String contactEmail;

  private String name;

  private String bookingReference;

  private String summary;

  private String status;

  private Instant createdAt;

  protected SupportTicket() {}

  SupportTicket(
      String reference,
      TicketCategory category,
      String contactEmail,
      String name,
      String bookingReference,
      String summary,
      Instant createdAt) {
    this.reference = reference;
    this.category = category;
    this.contactEmail = contactEmail;
    this.name = name;
    this.bookingReference = bookingReference;
    this.summary = summary;
    this.status = OPEN;
    this.createdAt = createdAt;
  }

  public Long getId() {
    return id;
  }

  public String getReference() {
    return reference;
  }

  public TicketCategory getCategory() {
    return category;
  }

  public String getContactEmail() {
    return contactEmail;
  }

  public String getName() {
    return name;
  }

  public String getBookingReference() {
    return bookingReference;
  }

  public String getSummary() {
    return summary;
  }

  public String getStatus() {
    return status;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }
}
