package com.example.booking.flight;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.query.Param;

/** Queries only. The rules (cutoff, status) are in FlightService. */
interface FlightRepository extends JpaRepository<Flight, Long> {

  // Native SQL because JPQL has no AT TIME ZONE: "departs on this date" means the date at the
  // origin.
  @NativeQuery(
      """
      SELECT f.* FROM flight f JOIN airport oa ON oa.code = f.origin
      WHERE f.origin = :origin AND f.destination = :destination
        AND CAST(f.departure_time AT TIME ZONE oa.time_zone AS date) = :date
      ORDER BY f.departure_time
      """)
  List<Flight> findOnRouteDepartingOn(
      @Param("origin") String origin,
      @Param("destination") String destination,
      @Param("date") LocalDate date);

  // LIMIT 1: the seed has one departure per flight number per day, but Optional must stay safe.
  @NativeQuery(
      """
      SELECT f.* FROM flight f JOIN airport oa ON oa.code = f.origin
      WHERE f.flight_number = :flightNumber
        AND CAST(f.departure_time AT TIME ZONE oa.time_zone AS date) = :date
      ORDER BY f.departure_time
      LIMIT 1
      """)
  Optional<Flight> findByNumberDepartingOn(
      @Param("flightNumber") String flightNumber, @Param("date") LocalDate date);
}
