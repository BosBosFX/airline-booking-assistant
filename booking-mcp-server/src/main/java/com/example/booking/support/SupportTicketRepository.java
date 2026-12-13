package com.example.booking.support;

import org.springframework.data.jpa.repository.JpaRepository;

interface SupportTicketRepository extends JpaRepository<SupportTicket, Long> {

  boolean existsByReference(String reference);
}
