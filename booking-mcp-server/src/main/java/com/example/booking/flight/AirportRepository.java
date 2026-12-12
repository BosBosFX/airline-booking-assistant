package com.example.booking.flight;

import org.springframework.data.jpa.repository.JpaRepository;

/** Package-private: other features reach flight data only through FlightService. */
interface AirportRepository extends JpaRepository<Airport, String> {}
