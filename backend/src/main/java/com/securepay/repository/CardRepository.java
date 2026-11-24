package com.securepay.repository;

import com.securepay.model.Card;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CardRepository extends JpaRepository<Card, Long> {
    List<Card> findByUserIdOrderByIdAsc(Long userId);

    long countByUserIdAndStatusNot(Long userId, Card.Status status);
}
