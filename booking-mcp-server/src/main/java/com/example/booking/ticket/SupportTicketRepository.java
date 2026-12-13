package com.example.booking.ticket;

import org.springframework.data.jpa.repository.JpaRepository;

interface SupportTicketRepository extends JpaRepository<SupportTicket, Long> {

  boolean existsByReference(String reference);
}
