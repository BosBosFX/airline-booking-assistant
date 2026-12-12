package com.example.booking.flight;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.ZoneId;

/** Only the columns we use are mapped; name, city and country stay unmapped on purpose. */
@Entity
public class Airport {

  @Id private String code;

  private ZoneId timeZone;

  protected Airport() {}

  // Used by test fixtures; production never creates flight data (the seed migration does).
  public Airport(String code, ZoneId timeZone) {
    this.code = code;
    this.timeZone = timeZone;
  }

  public String getCode() {
    return code;
  }

  public ZoneId getTimeZone() {
    return timeZone;
  }
}
