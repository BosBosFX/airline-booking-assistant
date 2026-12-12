package com.example.booking.flight;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface FareRepository extends JpaRepository<Fare, Long> {

  List<Fare> findByFlightIdIn(Collection<Long> flightIds);

  Optional<Fare> findByFlightAndFareClass(Flight flight, FareClass fareClass);

  /**
   * The check and the decrement are one statement, so two buyers can never take the last seat: the
   * second UPDATE waits for the first and then matches no row. No clearAutomatically: that would
   * detach the locked token the caller still has to change.
   *
   * @return 1 if the seats were taken, 0 if fewer than {@code count} were left
   */
  @Modifying
  @Query(
      "update Fare f set f.seatsAvailable = f.seatsAvailable - :count"
          + " where f.id = :id and f.seatsAvailable >= :count")
  int decrementSeats(@Param("id") long id, @Param("count") int count);

  @Modifying
  @Query("update Fare f set f.seatsAvailable = f.seatsAvailable + :count where f.id = :id")
  int incrementSeats(@Param("id") long id, @Param("count") int count);
}
