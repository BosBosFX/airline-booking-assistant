package com.example.booking.booking;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface ConfirmationTokenRepository extends JpaRepository<ConfirmationToken, String> {

  /**
   * Reads the token and locks its row until the transaction ends (Postgres: FOR NO KEY UPDATE). Two
   * concurrent confirms with the same token therefore run one after the other: the second one
   * waits, then sees the token as used and returns the booking the first one made. Needs a write
   * transaction, because Postgres rejects a row lock in a read-only one.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<ConfirmationToken> findForUpdateByToken(String token);

  /**
   * One bulk DELETE, not load-and-delete: the purge never needs the rows in memory. Tokens point to
   * bookings and fares (foreign keys), never the other way round, so this cannot touch a booking.
   * Returns the number of rows deleted.
   */
  @Modifying
  @Query("delete from ConfirmationToken t where t.expiresAt < :cutoff")
  int deleteByExpiresAtBefore(@Param("cutoff") Instant cutoff);
}
