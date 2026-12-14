package com.example.booking.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.booking.error.BookingException;
import com.example.booking.error.ErrorCode;
import org.junit.jupiter.api.Test;

class InputsTest {

  @Test
  void emailIsTrimmedAndLowerCased() {
    assertThat(Inputs.email("  Jane.Doe@Example.COM ")).isEqualTo("jane.doe@example.com");
  }

  @Test
  void emailWithoutAtSignOrOver254CharactersIsRejected() {
    assertThatThrownBy(() -> Inputs.email("jane.example.com")).isInstanceOf(BookingException.class);
    assertThatThrownBy(() -> Inputs.email("a".repeat(250) + "@b.co"))
        .isInstanceOf(BookingException.class);
  }

  @Test
  void referenceIsUpperCasedAndMustBeSixAlphanumericCharacters() {
    assertThat(Inputs.reference("k7q2zp")).isEqualTo("K7Q2ZP");
    assertThatThrownBy(() -> Inputs.reference("K7Q2Z")).isInstanceOf(BookingException.class);
    assertThatThrownBy(() -> Inputs.reference("K7Q2Z!")).isInstanceOf(BookingException.class);
  }

  @Test
  void flightNumberIsUpperCased() {
    assertThat(Inputs.flightNumber("ox101")).isEqualTo("OX101");
  }

  @Test
  void flightNumberOfTheOldCarrierIsRejectedWithAnExample() {
    assertThatThrownBy(() -> Inputs.flightNumber("AU101"))
        .isInstanceOfSatisfying(
            BookingException.class,
            e -> {
              assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR);
              assertThat(e.getMessage()).isEqualTo("flightNumber must look like OX101");
            });
  }

  @Test
  void flightNumberNeedsOneToFourDigits() {
    assertThat(Inputs.flightNumber("OX1")).isEqualTo("OX1");
    assertThat(Inputs.flightNumber("OX1234")).isEqualTo("OX1234");
    for (String bad : new String[] {"OX", "OX12345", "OX10A", "XO101"}) {
      assertThatThrownBy(() -> Inputs.flightNumber(bad)).isInstanceOf(BookingException.class);
    }
  }

  @Test
  void airportCodeMessageUsesTheHubAsExample() {
    assertThatThrownBy(() -> Inputs.airportCode("origin", "DX"))
        .hasMessageContaining("such as DXB");
  }

  @Test
  void impossibleDateIsRejectedWithTheFieldName() {
    assertThatThrownBy(() -> Inputs.date("date", "2026-02-30"))
        .isInstanceOfSatisfying(
            BookingException.class,
            e -> {
              assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR);
              assertThat(e.getMessage()).startsWith("date");
            });
  }

  @Test
  void textIsTrimmedAndKeptAtExactlyTheMaximumLength() {
    assertThat(Inputs.text("summary", "  help  ", 10)).isEqualTo("help");
    assertThat(Inputs.text("summary", "a".repeat(10), 10)).hasSize(10);
  }

  @Test
  void textThatIsMissingBlankOrOneCharacterTooLongIsRejectedWithTheFieldName() {
    for (String bad : new String[] {null, "", "   ", "a".repeat(11)}) {
      assertThatThrownBy(() -> Inputs.text("summary", bad, 10))
          .isInstanceOfSatisfying(
              BookingException.class,
              e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                assertThat(e.getMessage()).startsWith("summary");
              });
    }
  }

  @Test
  void optionalTextIsNullWhenMissingOrBlankAndOtherwiseTrimmedAndLimited() {
    assertThat(Inputs.optionalText("name", null, 5)).isNull();
    assertThat(Inputs.optionalText("name", "   ", 5)).isNull();
    assertThat(Inputs.optionalText("name", " Ann ", 5)).isEqualTo("Ann");
    assertThatThrownBy(() -> Inputs.optionalText("name", "abcdef", 5))
        .isInstanceOfSatisfying(
            BookingException.class, e -> assertThat(e.getMessage()).startsWith("name"));
  }
}
