package com.securepay.repository;

import com.securepay.model.Budget;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface BudgetRepository extends JpaRepository<Budget, Long> {
    List<Budget> findByUserIdOrderByCategoryAsc(Long userId);

    Optional<Budget> findByUserIdAndCategory(Long userId, com.securepay.model.BankTransaction.Category category);
}
