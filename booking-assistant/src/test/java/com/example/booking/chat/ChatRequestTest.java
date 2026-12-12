package com.example.booking.chat;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ChatRequestTest {

  private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

  @Test
  void aUuidAndAShortMessageAreValid() {
    assertThat(validator.validate(new ChatRequest(UUID.randomUUID().toString(), "hi"))).isEmpty();
  }

  @Test
  void anUppercaseUuidIsValid() {
    String id = UUID.randomUUID().toString().toUpperCase();

    assertThat(validator.validate(new ChatRequest(id, "hi"))).isEmpty();
  }

  @Test
  void aGuessableIdIsNotValid() {
    assertThat(validator.validate(new ChatRequest("user-42", "hi"))).hasSize(1);
    assertThat(validator.validate(new ChatRequest("", "hi"))).hasSize(1);
    assertThat(validator.validate(new ChatRequest(null, "hi"))).hasSize(1);
  }

  @Test
  void aUuidWithTrailingTextIsNotValid() {
    String id = UUID.randomUUID() + "\nextra";

    assertThat(validator.validate(new ChatRequest(id, "hi"))).hasSize(1);
  }

  @Test
  void theMessageMustHaveTextAndAtMost2000Characters() {
    String id = UUID.randomUUID().toString();

    assertThat(validator.validate(new ChatRequest(id, null))).hasSize(1);
    assertThat(validator.validate(new ChatRequest(id, " "))).hasSize(1);
    assertThat(validator.validate(new ChatRequest(id, "a".repeat(2000)))).isEmpty();
    assertThat(validator.validate(new ChatRequest(id, "a".repeat(2001)))).hasSize(1);
  }

  @Test
  void theSessionIdIsLowerCase() {
    String id = UUID.randomUUID().toString();

    assertThat(new ChatRequest(id.toUpperCase(), "hi").sessionId()).isEqualTo(id);
  }
}
