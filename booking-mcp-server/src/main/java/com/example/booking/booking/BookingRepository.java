package com.example.booking.booking;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Every lookup that takes a user's input also takes their email. */
interface BookingRepository extends JpaRepository<Booking, Long> {

  boolean existsByReference(String reference);

  /** One query for reference and email: a wrong reference and a wrong email look the same. */
  @EntityGraph(
      attributePaths = {"fare", "fare.flight", "fare.flight.origin", "fare.flight.destination"})
  Optional<Booking> findByReferenceAndContactEmail(String reference, String contactEmail);

  /**
   * Same lookup, but locks the booking row until the transaction ends. This must be the FIRST load
   * of that booking in the transaction: Hibernate does not re-read an entity it has already loaded,
   * so a second concurrent cancel could otherwise still see CONFIRMED. No fetch graph on purpose:
   * the fare and flight are lazy-loaded afterwards, so only the booking row is locked.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<Booking> findForUpdateByReferenceAndContactEmail(String reference, String contactEmail);

  @EntityGraph(
      attributePaths = {"fare", "fare.flight", "fare.flight.origin", "fare.flight.destination"})
  Optional<Booking> findWithFlightById(Long id);

  @Query(
      """
      select b from Booking b
        join fetch b.fare fa join fetch fa.flight f join fetch f.origin join fetch f.destination
      where b.contactEmail = :email
        and exists (select 1 from Passenger p
                    where p.booking = b and lower(p.lastName) = lower(:lastName))
      order by f.departureTime
      """)
  List<Booking> findByEmailAndLastName(
      @Param("email") String email, @Param("lastName") String lastName, Limit limit);
}
