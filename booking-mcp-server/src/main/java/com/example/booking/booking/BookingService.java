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
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * All booking rules. Booking and cancelling take two calls: the first returns a summary and a
 * single-use token, the second needs that token. Write methods are transactional, so a rule that
 * throws also undoes the token being marked as used.
 */
@Service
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
                Inputs.email(email), Inputs.lastNameFilter(lastName), MAX_LISTED_BOOKINGS)
            .stream()
            .map(row -> {
              FlightInfo flight = FlightInfo.of(row.flight());
              return new BookingSummary(
                  row.reference(),
                  row.status(),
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
              + flight.flightNumber()
              + " cannot be booked: it is cancelled, has departed or leaves too soon."
              + " Search for another flight.");
    }
    Fare fare = flightService.findFare(flight, fareClass);
    if (fare.seatsAvailable() < names.size()) {
      throw notEnoughSeats();
    }

    Money pricePerPassenger = new Money(fare.price(), fare.currency());
    Money total = pricePerPassenger.times(names.size());
    Instant now = clock.instant();
    Instant expiresAt = now.plus(properties.tokenTtl());
    String token = generator.newToken();
    tokens.insert(
        new ConfirmationToken(
            token,
            ConfirmationAction.BOOK,
            fare.id(),
            null,
            contactEmail,
            names,
            names.size(),
            total.amount(),
            total.currency(),
            now,
            expiresAt,
            null));

    FlightInfo info = FlightInfo.of(flight);
    PreparedSummary summary =
        new PreparedSummary(
            info.flightNumber(),
            info.origin(),
            info.destination(),
            info.departureTime(),
            info.arrivalTime(),
            fare.fareClass(),
            fare.refundable(),
            names,
            pricePerPassenger,
            total);
    return new PreparedBooking(
        token,
        expiresAt,
        summary,
        "Show this summary to the user and ask for an explicit yes."
            + " Then call confirm_booking with confirmationToken.");
  }

  /** Step 2: creates the booking. Calling it again with the same token returns the same booking. */
  @Transactional
  public BookingView confirmBooking(String confirmationToken) {
    String token = Inputs.token(confirmationToken);

    Instant now = clock.instant();

    // Locks the token row, so a concurrent confirm with the same token waits for this one.
    ConfirmationToken prepared =
        tokens
            .findForUpdate(token)
            .filter(t -> t.action() == ConfirmationAction.BOOK)
            .orElseThrow(BookingService::tokenInvalid);
    if (prepared.usedAt() != null) {
      // Idempotent: a repeat gets the same booking, even after the token's expiry time.
      return toView(bookings.findById(prepared.bookingId()).orElseThrow());
    }
    requireNotExpired(prepared, now);

    Fare fare = flightService.getFare(prepared.fareId());
    Flight flight = flightService.getFlight(fare.flightId());
    if (!flightService.isBookable(flight)) {
      throw new BookingException(
          ErrorCode.FLIGHT_NOT_BOOKABLE,
          "Flight "
              + flight.flightNumber()
              + " can no longer be booked. Search for another flight.");
    }
    flightService.reserveSeats(fare.id(), prepared.passengerCount());

    long bookingId = insertWithFreshReference(prepared, fare);
    bookings.insertPassengers(bookingId, prepared.passengers());
    tokens.markBooked(token, bookingId, now);
    return toView(bookings.findById(bookingId).orElseThrow());
  }

  /**
   * Without a token: checks the rules, quotes the refund and issues a token, cancelling nothing.
   * With the token: cancels.
   */
  @Transactional
  public CancelResult cancelBooking(String reference, String email, String confirmationToken) {
    BookingRow booking = findOwnBooking(reference, email);
    boolean hasToken = confirmationToken != null && !confirmationToken.isBlank();
    return hasToken
        ? completeCancellation(booking, Inputs.token(confirmationToken))
        : requestCancellation(booking);
  }

  private CancelResult requestCancellation(BookingRow booking) {
    if (booking.isCancelled()) {
      throw new BookingException(
          ErrorCode.BOOKING_ALREADY_CANCELLED, "This booking is already cancelled.");
    }
    requireCancellable(booking);

    Money refund = refundFor(booking);
    Instant now = clock.instant();
    Instant expiresAt = now.plus(properties.tokenTtl());
    String token = generator.newToken();
    tokens.insert(
        new ConfirmationToken(
            token,
            ConfirmationAction.CANCEL,
            null,
            booking.id(),
            null,
            null,
            null,
            refund.amount(),
            refund.currency(),
            now,
            expiresAt,
            null));
    return CancelResult.quote(
        booking,
        refund,
        token,
        expiresAt,
        "Show the refund amount and ask for an explicit yes."
            + " Then call cancel_booking again with confirmationToken.");
  }

  private CancelResult completeCancellation(BookingRow booking, String token) {
    Instant now = clock.instant();
    ConfirmationToken issued =
        tokens
            .findForUpdate(token)
            .filter(t -> t.action() == ConfirmationAction.CANCEL)
            .filter(t -> Objects.equals(t.bookingId(), booking.id()))
            .orElseThrow(BookingService::tokenInvalid);
    if (issued.usedAt() != null) {
      // Idempotent: the same token again returns the same result.
      return cancelledResult(bookings.findById(booking.id()).orElseThrow());
    }
    requireNotExpired(issued, now);

    // Another token may have cancelled it first; then there is nothing left to do.
    if (booking.isCancelled()) {
      tokens.markUsed(token, now);
      return cancelledResult(booking);
    }
    requireCancellable(booking);

    tokens.markUsed(token, now);
    boolean changed = bookings.markCancelled(booking.id(), now, issued.quotedAmount());
    if (changed) {
      flightService.releaseSeats(booking.fareId(), booking.passengerCount());
    }
    return cancelledResult(bookings.findById(booking.id()).orElseThrow());
  }

  /** A token is valid only before its expiry time. */
  private static void requireNotExpired(ConfirmationToken token, Instant now) {
    if (!token.expiresAt().isAfter(now)) {
      throw tokenExpired();
    }
  }

  private long insertWithFreshReference(ConfirmationToken prepared, Fare fare) {
    Instant now = clock.instant();
    for (int attempt = 0; attempt < REFERENCE_ATTEMPTS; attempt++) {
      Optional<Long> id =
          bookings.insert(
              generator.newReference(),
              fare.id(),
              prepared.contactEmail(),
              prepared.passengerCount(),
              prepared.quotedAmount(),
              prepared.currency(),
              now);
      if (id.isPresent()) {
        return id.get();
      }
    }
    throw new IllegalStateException("Could not find a free booking reference");
  }

  private void requireCancellable(BookingRow booking) {
    if (!flightService.isBeyondCutoff(booking.flight())) {
      throw new BookingException(
          ErrorCode.CANCELLATION_NOT_ALLOWED,
          "This booking can no longer be cancelled: the flight has departed or leaves too soon.");
    }
  }

  /** Refundable fares get the full total back, Saver gets nothing. */
  private static Money refundFor(BookingRow booking) {
    BigDecimal amount = booking.refundable() ? booking.totalAmount() : BigDecimal.ZERO.setScale(2);
    return new Money(amount, booking.currency());
  }

  private CancelResult cancelledResult(BookingRow booking) {
    Money refund = new Money(booking.refundAmount(), booking.currency());
    return CancelResult.cancelled(booking, refund);
  }

  /** Same answer for a wrong reference and a wrong email, so nobody can probe for references. */
  private BookingRow findOwnBooking(String reference, String email) {
    String ref = Inputs.reference(reference);
    String contactEmail = Inputs.email(email);
    return bookings
        .findByReferenceAndEmail(ref, contactEmail)
        .orElseThrow(() ->
            new BookingException(
                ErrorCode.BOOKING_NOT_FOUND,
                "No booking found for this reference and email." + " Ask the user to check both."));
  }

  private BookingView toView(BookingRow row) {
    Money refund =
        row.refundAmount() == null ? null : new Money(row.refundAmount(), row.currency());
    return new BookingView(
        row.reference(),
        row.status(),
        FlightInfo.of(row.flight()),
        row.fareClass(),
        row.refundable(),
        bookings.findPassengers(row.id()),
        new Money(row.totalAmount(), row.currency()),
        refund,
        row.createdAt());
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
