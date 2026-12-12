package com.example.booking.booking;

import java.security.SecureRandom;
import java.util.Base64;
import org.springframework.stereotype.Component;

/** Random tokens and booking references; SecureRandom so they cannot be guessed. */
@Component
public class TokenGenerator {

  /** No 0, O, 1 or I: easy to read out over the phone. Matches the booking.reference CHECK. */
  private static final String REFERENCE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

  private final SecureRandom random = new SecureRandom();

  /** 32 random bytes as base64url: 43 characters. */
  public String newToken() {
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  public String newReference() {
    StringBuilder reference = new StringBuilder(6);
    for (int i = 0; i < 6; i++) {
      reference.append(REFERENCE_ALPHABET.charAt(random.nextInt(REFERENCE_ALPHABET.length())));
    }
    return reference.toString();
  }
}
