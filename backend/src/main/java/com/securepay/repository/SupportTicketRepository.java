package com.securepay.repository;

import com.securepay.model.SupportTicket;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface SupportTicketRepository extends JpaRepository<SupportTicket, Long> {
    List<SupportTicket> findByUserIdOrderByUpdatedAtDesc(Long userId);

    Page<SupportTicket> findByStatusInOrderByUpdatedAtDesc(Collection<SupportTicket.Status> statuses, Pageable pageable);

    long countByStatusIn(Collection<SupportTicket.Status> statuses);
}
