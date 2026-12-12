package com.example.booking.flight;

import java.math.BigDecimal;

public record Money(BigDecimal amount, String currency) {

  public Money times(int factor) {
    return new Money(amount.multiply(BigDecimal.valueOf(factor)), currency);
  }
}
