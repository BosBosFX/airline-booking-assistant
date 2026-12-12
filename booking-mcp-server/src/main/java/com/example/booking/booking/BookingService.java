package com.example.booking.booking;

import com.example.booking.config.BookingProperties;
import com.example.booking.error.BookingException;
import com.example.booking.error.ErrorCode;
import com.example.booking.flight.Fare;
import com.example.booking.flight.FareClass;
import com.example.booking.flight.Flight;
import com.example.booking.flight.FlightInfo;
import com.example.booking.flight.FlightService;
import com.example.booking.flight.Money;
import com.example.booking.validation.Inputs;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * All booking rules. Booking and cancelling take two calls: the first returns a summary and a
 * single-use token, the second needs that token. Write methods are transactional, so a rule that
 * throws also undoes the token being marked as used. Entities stay inside this class: every public
 * method returns records, built before the transaction ends, so lazy loading never runs outside it.
 */
@Service
@Transactional(readOnly = true)
public class BookingService {

  private static final int MAX_LISTED_BOOKINGS = 20;
  private static final int REFERENCE_ATTEMPTS = 3;

  private final BookingRepository bookings;
  private final ConfirmationTokenRepository tokens;
  private final FlightService flightService;
  private final TokenGenerator generator;
  private final BookingProperties properties;
  private final Clock clock;

  public BookingService(
      BookingRepository bookings,
      ConfirmationTokenRepository tokens,
      FlightService flightService,
      TokenGenerator generator,
      BookingProperties properties,
      Clock clock) {
    this.bookings = bookings;
    this.tokens = tokens;
    this.flightService = flightService;
    this.generator = generator;
    this.properties = properties;
    this.clock = clock;
  }

  public BookingView getBooking(String reference, String email) {
    return toView(findOwnBooking(reference, email));
  }

  public BookingList listBookings(String email, String lastName) {
    List<BookingSummary> found =
        bookings
            .findByEmailAndLastName(
                Inputs.email(email), Inputs.lastNameFilter(lastName), Limit.of(MAX_LISTED_BOOKINGS))
            .stream()
            .map(booking -> {
              FlightInfo flight = FlightInfo.of(booking.getFare().getFlight());
              return new BookingSummary(
                  booking.getReference(),
                  booking.getStatus(),
                  flight.flightNumber(),
                  flight.origin(),
                  flight.destination(),
                  flight.departureTime());
            })
            .toList();
    return new BookingList(found);
  }

  /** Step 1: checks everything and issues a token. Books nothing and holds no seats. */
  @Transactional
  public PreparedBooking prepareBooking(
      String flightNumber,
      String date,
      FareClass fareClass,
      List<PassengerName> passengers,
      String email) {
    String number = Inputs.flightNumber(flightNumber);
    var day = Inputs.date("date", date);
    String contactEmail = Inputs.email(email);
    List<PassengerName> names = validPassengers(passengers);
    if (fareClass == null) {
      throw new BookingException(ErrorCode.VALIDATION_ERROR, "fareClass is required");
    }

    Flight flight = flightService.findFlight(number, day);
    if (!flightService.isBookable(flight)) {
      throw new BookingException(
          ErrorCode.FLIGHT_NOT_BOOKABLE,
          "Flight "
              + flight.getFlightNumber()
              + " cannot be booked: it is cancelled, has departed or leaves too soon."
              + " Search for another flight.");
    }
    Fare fare = flightService.findFare(flight, fareClass);
    if (fare.getSeatsAvailable() < names.size()) {
      throw notEnoughSeats();
    }

    Money pricePerPassenger = new Money(fare.getPrice(), fare.getCurrency());
    Money total = pricePerPassenger.times(names.size());
    Instant now = clock.instant();
    Instant expiresAt = now.plus(properties.tokenTtl());
    String token = generator.newToken();
    tokens.save(
        ConfirmationToken.forBooking(
            token,
            fare.getId(),
            contactEmail,
            names,
            total.amount(),
            total.currency(),
            now,
            expiresAt));

    FlightInfo info = FlightInfo.of(flight);
    PreparedSummary summary =
        new PreparedSummary(
            info.flightNumber(),
            info.origin(),
            info.destination(),
            info.departureTime(),
            info.arrivalTime(),
            fare.getFareClass(),
            fare.isRefundable(),
            names,
            contactEmail,
            pricePerPassenger,
            total);
    return new PreparedBooking(
        token,
        expiresAt,
        summary,
        "Show this summary to the user, ask the user to check the contact email, and ask for an"
            + " explicit yes. Then call confirm_booking with confirmationToken.");
  }

  /** Step 2: creates the booking. Calling it again with the same token returns the same booking. */
  @Transactional
  public BookingView confirmBooking(String confirmationToken) {
    String token = Inputs.token(confirmationToken);

    Instant now = clock.instant();

    // Locks the token row, so a concurrent confirm with the same token waits for this one.
    ConfirmationToken prepared =
        tokens
            .findForUpdateByToken(token)
            .filter(t -> t.getAction() == ConfirmationAction.BOOK)
            .orElseThrow(BookingService::tokenInvalid);
    if (prepared.getUsedAt() != null) {
      // Idempotent: a repeat gets the same booking, even after the token's expiry time.
      return toView(bookings.findWithFlightById(prepared.getBookingId()).orElseThrow());
    }
    requireNotExpired(prepared, now);

    Fare fare = flightService.getFare(prepared.getFareId());
    Flight flight = fare.getFlight();
    if (!flightService.isBookable(flight)) {
      throw new BookingException(
          ErrorCode.FLIGHT_NOT_BOOKABLE,
          "Flight "
              + flight.getFlightNumber()
              + " can no longer be booked. Search for another flight.");
    }
    flightService.reserveSeats(fare.getId(), prepared.getPassengerCount());

    Booking booking =
        bookings.save(
            new Booking(
                freshReference(),
                fare,
                prepared.getContactEmail(),
                prepared.getQuotedAmount(),
                prepared.getCurrency(),
                now,
                prepared.getPassengers()));
    // Written at commit in one UPDATE, so "a used BOOK token has a booking" always holds.
    prepared.markBooked(booking.getId(), now);
    return toView(booking);
  }

  /**
   * Without a token: checks the rules, quotes the refund and issues a token, cancelling nothing.
   * With the token: cancels.
   */
  @Transactional
  public CancelResult cancelBooking(String reference, String email, String confirmationToken) {
    boolean hasToken = confirmationToken != null && !confirmationToken.isBlank();
    if (!hasToken) {
      return requestCancellation(findOwnBooking(reference, email));
    }
    // The locked read must be the first load of this booking in the transaction (see
    // BookingRepository), so the unlocked findOwnBooking is not called on this path.
    Booking booking = lockOwnBooking(reference, email);
    return completeCancellation(booking, Inputs.token(confirmationToken));
  }

  private CancelResult requestCancellation(Booking booking) {
    if (booking.isCancelled()) {
      throw new BookingException(
          ErrorCode.BOOKING_ALREADY_CANCELLED, "This booking is already cancelled.");
    }
    requireCancellable(booking);

    Money refund = refundFor(booking);
    Instant now = clock.instant();
    Instant expiresAt = now.plus(properties.tokenTtl());
    String token = generator.newToken();
    tokens.save(
        ConfirmationToken.forCancellation(
            token, booking.getId(), refund.amount(), refund.currency(), now, expiresAt));
    return CancelResult.quote(
        booking,
        refund,
        token,
        expiresAt,
        "Show the refund amount and ask for an explicit yes."
            + " Then call cancel_booking again with confirmationToken.");
  }

  /** Lock order is always booking first, then token. */
  private CancelResult completeCancellation(Booking booking, String token) {
    Instant now = clock.instant();
    ConfirmationToken issued =
        tokens
            .findForUpdateByToken(token)
            .filter(t -> t.getAction() == ConfirmationAction.CANCEL)
            .filter(t -> Objects.equals(t.getBookingId(), booking.getId()))
            .orElseThrow(BookingService::tokenInvalid);
    if (issued.getUsedAt() != null) {
      // Idempotent: the same token again returns the same result.
      return cancelledResult(booking);
    }
    requireNotExpired(issued, now);

    // Another token may have cancelled it first; then there is nothing left to do. Because the
    // booking row is locked, this is the committed state, so seats are never released twice.
    if (booking.isCancelled()) {
      issued.markUsed(now);
      return cancelledResult(booking);
    }
    requireCancellable(booking);

    issued.markUsed(now);
    booking.cancel(now, issued.getQuotedAmount());
    flightService.releaseSeats(booking.getFare().getId(), booking.getPassengerCount());
    return cancelledResult(booking);
  }

  /** A token is valid only before its expiry time. */
  private static void requireNotExpired(ConfirmationToken token, Instant now) {
    if (!token.getExpiresAt().isAfter(now)) {
      throw tokenExpired();
    }
  }

  /**
   * Checks before inserting instead of catching the unique violation: a violation aborts the whole
   * Postgres transaction, so a retry would be impossible. The UNIQUE constraint stays as the safety
   * net for the rare race between the check and the insert.
   */
  private String freshReference() {
    for (int attempt = 0; attempt < REFERENCE_ATTEMPTS; attempt++) {
      String reference = generator.newReference();
      if (!bookings.existsByReference(reference)) {
        return reference;
      }
    }
    throw new IllegalStateException("Could not find a free booking reference");
  }

  private void requireCancellable(Booking booking) {
    if (!flightService.isBeyondCutoff(booking.getFare().getFlight())) {
      throw new BookingException(
          ErrorCode.CANCELLATION_NOT_ALLOWED,
          "This booking can no longer be cancelled: the flight has departed or leaves too soon.");
    }
  }

  /** Refundable fares get the full total back, Saver gets nothing. */
  private static Money refundFor(Booking booking) {
    BigDecimal amount =
        booking.getFare().isRefundable() ? booking.getTotalAmount() : BigDecimal.ZERO.setScale(2);
    return new Money(amount, booking.getCurrency());
  }

  private CancelResult cancelledResult(Booking booking) {
    Money refund = new Money(booking.getRefundAmount(), booking.getCurrency());
    return CancelResult.cancelled(booking, refund);
  }

  /** Same answer for a wrong reference and a wrong email, so nobody can probe for references. */
  private Booking findOwnBooking(String reference, String email) {
    return bookings
        .findByReferenceAndContactEmail(Inputs.reference(reference), Inputs.email(email))
        .orElseThrow(BookingService::bookingNotFound);
  }

  private Booking lockOwnBooking(String reference, String email) {
    return bookings
        .findForUpdateByReferenceAndContactEmail(Inputs.reference(reference), Inputs.email(email))
        .orElseThrow(BookingService::bookingNotFound);
  }

  private BookingView toView(Booking booking) {
    Fare fare = booking.getFare();
    Money refund =
        booking.getRefundAmount() == null
            ? null
            : new Money(booking.getRefundAmount(), booking.getCurrency());
    List<PassengerName> names =
        booking.getPassengers().stream()
            .map(p -> new PassengerName(p.getFirstName(), p.getLastName()))
            .toList();
    return new BookingView(
        booking.getReference(),
        booking.getStatus(),
        FlightInfo.of(fare.getFlight()),
        fare.getFareClass(),
        fare.isRefundable(),
        names,
        new Money(booking.getTotalAmount(), booking.getCurrency()),
        refund,
        booking.getCreatedAt());
  }

  private List<PassengerName> validPassengers(List<PassengerName> passengers) {
    if (passengers == null || passengers.isEmpty() || passengers.size() > Inputs.MAX_PASSENGERS) {
      throw new BookingException(
          ErrorCode.VALIDATION_ERROR,
          "passengers must contain 1 to " + Inputs.MAX_PASSENGERS + " names");
    }
    return passengers.stream()
        .map(p -> {
          if (p == null) {
            throw new BookingException(
                ErrorCode.VALIDATION_ERROR, "passengers must not contain empty entries");
          }
          return new PassengerName(
              Inputs.personName("firstName", p.firstName()),
              Inputs.personName("lastName", p.lastName()));
        })
        .toList();
  }

  private static BookingException notEnoughSeats() {
    return new BookingException(
        ErrorCode.NOT_ENOUGH_SEATS,
        "There are not enough seats left in this fare class for all passengers."
            + " Search again for other options.");
  }

  private static BookingException bookingNotFound() {
    return new BookingException(
        ErrorCode.BOOKING_NOT_FOUND,
        "No booking found for this reference and email. Ask the user to check both.");
  }

  private static BookingException tokenInvalid() {
    return new BookingException(
        ErrorCode.TOKEN_INVALID,
        "The confirmation token is not valid for this action. Start again from the first step.");
  }

  private static BookingException tokenExpired() {
    return new BookingException(
        ErrorCode.TOKEN_EXPIRED,
        "The confirmation token has expired. Call the first step again to get a new summary and token.");
  }
}
