package com.securepay.repository;

import com.securepay.model.FraudRule;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface FraudRuleRepository extends JpaRepository<FraudRule, Long> {
    Optional<FraudRule> findByCode(String code);

    List<FraudRule> findAllByOrderByIdAsc();
}
