package com.example.booking.support;

import static com.example.booking.TestData.CLOCK;
import static com.example.booking.TestData.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.booking.booking.TokenGenerator;
import com.example.booking.error.BookingException;
import com.example.booking.error.ErrorCode;
import com.example.booking.outbox.OutboxWriter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Rules of SupportTicketService with a fixed clock. The repository and the outbox writer are mocks:
 * that both rows share one transaction is proved in SupportTicketIntegrationTest.
 */
@ExtendWith(MockitoExtension.class)
class SupportTicketServiceTest {

  private static final String EMAIL = "jane.doe@example.com";
  private static final String SUMMARY = "Jane needs a wheelchair from check-in to the gate.";

  @Mock SupportTicketRepository tickets;
  @Mock OutboxWriter outbox;
  @Mock TokenGenerator generator;

  SupportTicketService service;

  @BeforeEach
  void setUp() {
    service = new SupportTicketService(tickets, outbox, generator, CLOCK);
  }

  /** What save returns in production: the same entity, with an id. */
  private void saveReturnsItsArgument() {
    when(tickets.save(any(SupportTicket.class))).thenAnswer(call -> call.getArgument(0));
  }

  private SupportTicket savedTicket() {
    ArgumentCaptor<SupportTicket> captor = ArgumentCaptor.forClass(SupportTicket.class);
    verify(tickets).save(captor.capture());
    return captor.getValue();
  }

  private SupportTicketCreatedV1 appendedPayload() {
    ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
    verify(outbox).append(anyString(), anyString(), anyString(), anyInt(), captor.capture());
    return (SupportTicketCreatedV1) captor.getValue();
  }

  private void assertValidationError(Runnable call, String field) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(
            BookingException.class,
            e -> {
              assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR);
              assertThat(e.getMessage()).startsWith(field);
            });
    verify(tickets, never()).save(any());
    verifyNoInteractions(outbox);
  }

  @Test
  void aValidTicketIsSavedOpenWithAPrefixedReferenceAndTheClocksTime() {
    when(generator.newReference()).thenReturn("4KX9QP");
    when(tickets.existsByReference("T-4KX9QP")).thenReturn(false);
    saveReturnsItsArgument();

    CreatedTicket result =
        service.createTicket(
            TicketCategory.SPECIAL_ASSISTANCE,
            "Jane.Doe@Example.com",
            SUMMARY,
            "Jane Doe",
            "K7Q2ZP");

    assertThat(result.ticketReference()).isEqualTo("T-4KX9QP");
    assertThat(result.status()).isEqualTo("OPEN");
    assertThat(result.nextStep())
        .contains("will contact them by email", "Do not say that the chat");
    SupportTicket ticket = savedTicket();
    assertThat(ticket.getReference()).isEqualTo("T-4KX9QP");
    assertThat(ticket.getCategory()).isEqualTo(TicketCategory.SPECIAL_ASSISTANCE);
    assertThat(ticket.getContactEmail()).isEqualTo(EMAIL);
    assertThat(ticket.getName()).isEqualTo("Jane Doe");
    assertThat(ticket.getBookingReference()).isEqualTo("K7Q2ZP");
    assertThat(ticket.getSummary()).isEqualTo(SUMMARY);
    assertThat(ticket.getStatus()).isEqualTo("OPEN");
    assertThat(ticket.getCreatedAt()).isEqualTo(NOW);
  }

  @Test
  void theResultDoesNotEchoTheEmailOrTheSummary() {
    when(generator.newReference()).thenReturn("4KX9QP");
    saveReturnsItsArgument();

    CreatedTicket result =
        service.createTicket(TicketCategory.COMPLAINT, EMAIL, SUMMARY, null, null);

    assertThat(result.toString()).doesNotContain(EMAIL, SUMMARY);
  }

  @Test
  void theOutboxEventCarriesTheV1PayloadWithTheSameValuesAsTheTicket() {
    when(generator.newReference()).thenReturn("4KX9QP");
    saveReturnsItsArgument();

    service.createTicket(TicketCategory.SPECIAL_ASSISTANCE, EMAIL, SUMMARY, "Jane Doe", "K7Q2ZP");

    verify(outbox)
        .append(eq("support_ticket"), eq("T-4KX9QP"), eq("support_ticket.created"), eq(1), any());
    assertThat(appendedPayload())
        .isEqualTo(
            new SupportTicketCreatedV1(
                "T-4KX9QP",
                TicketCategory.SPECIAL_ASSISTANCE,
                EMAIL,
                "Jane Doe",
                "K7Q2ZP",
                SUMMARY,
                NOW.toString()));
  }

  @Test
  void blankOptionalFieldsAreStoredAsNullAndTheBookingReferenceIsKeptAsWritten() {
    when(generator.newReference()).thenReturn("4KX9QP");
    saveReturnsItsArgument();

    service.createTicket(TicketCategory.OTHER, EMAIL, SUMMARY, "   ", "  k7q2zp ");

    SupportTicket ticket = savedTicket();
    assertThat(ticket.getName()).isNull();
    // Not upper-cased and not checked against a booking: a typo must not block someone in need.
    assertThat(ticket.getBookingReference()).isEqualTo("k7q2zp");
    assertThat(appendedPayload().name()).isNull();
  }

  @Test
  void aReferenceThatIsAlreadyTakenIsDrawnAgain() {
    when(generator.newReference()).thenReturn("AAAAAA", "BBBBBB");
    when(tickets.existsByReference("T-AAAAAA")).thenReturn(true);
    when(tickets.existsByReference("T-BBBBBB")).thenReturn(false);
    saveReturnsItsArgument();

    CreatedTicket result = service.createTicket(TicketCategory.OTHER, EMAIL, SUMMARY, null, null);

    assertThat(result.ticketReference()).isEqualTo("T-BBBBBB");
  }

  @Test
  void threeTakenReferencesInARowFailAndWriteNothing() {
    when(generator.newReference()).thenReturn("AAAAAA");
    when(tickets.existsByReference("T-AAAAAA")).thenReturn(true);

    assertThatThrownBy(() -> service.createTicket(TicketCategory.OTHER, EMAIL, SUMMARY, null, null))
        .isInstanceOf(IllegalStateException.class);

    verify(tickets, never()).save(any());
    verifyNoInteractions(outbox);
  }

  @Test
  void aMissingCategoryIsRejected() {
    assertValidationError(() -> service.createTicket(null, EMAIL, SUMMARY, null, null), "category");
  }

  @Test
  void aMissingOrMalformedEmailIsRejected() {
    for (String bad :
        new String[] {null, "", "  ", "jane.example.com", "a".repeat(250) + "@b.co"}) {
      assertValidationError(
          () -> service.createTicket(TicketCategory.OTHER, bad, SUMMARY, null, null), "email");
    }
  }

  @Test
  void aMissingOrBlankSummaryIsRejected() {
    for (String bad : new String[] {null, "", "   "}) {
      assertValidationError(
          () -> service.createTicket(TicketCategory.OTHER, EMAIL, bad, null, null), "summary");
    }
  }

  @Test
  void aSummaryOfExactly1000CharactersIsAccepted() {
    when(generator.newReference()).thenReturn("4KX9QP");
    saveReturnsItsArgument();

    service.createTicket(TicketCategory.OTHER, EMAIL, "a".repeat(1000), null, null);

    assertThat(savedTicket().getSummary()).hasSize(1000);
  }

  @Test
  void aSummaryOf1001CharactersIsRejected() {
    assertValidationError(
        () -> service.createTicket(TicketCategory.OTHER, EMAIL, "a".repeat(1001), null, null),
        "summary");
  }

  @Test
  void aNameLongerThan100CharactersIsRejected() {
    assertValidationError(
        () -> service.createTicket(TicketCategory.OTHER, EMAIL, SUMMARY, "n".repeat(101), null),
        "name");
  }

  @Test
  void aBookingReferenceLongerThan20CharactersIsRejected() {
    assertValidationError(
        () -> service.createTicket(TicketCategory.OTHER, EMAIL, SUMMARY, null, "R".repeat(21)),
        "bookingReference");
  }
}
