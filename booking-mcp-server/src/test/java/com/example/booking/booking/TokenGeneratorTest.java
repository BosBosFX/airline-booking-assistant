package com.example.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TokenGeneratorTest {

  private final TokenGenerator generator = new TokenGenerator();

  @Test
  void tokenIs43UrlSafeCharactersFrom32RandomBytes() {
    assertThat(generator.newToken()).matches("[A-Za-z0-9_-]{43}");
  }

  @Test
  void tokensDoNotRepeat() {
    Set<String> seen = new HashSet<>();
    for (int i = 0; i < 1000; i++) {
      seen.add(generator.newToken());
    }
    assertThat(seen).hasSize(1000);
  }

  @Test
  void referenceMatchesTheDatabaseCheckWithoutAmbiguousCharacters() {
    for (int i = 0; i < 500; i++) {
      assertThat(generator.newReference()).matches("^[A-HJ-NP-Z2-9]{6}$");
    }
  }
}
