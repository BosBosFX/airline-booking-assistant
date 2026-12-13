package com.example.booking.outbox;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Only OutboxWriter uses it. There is no reader before Phase K. */
interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {}
