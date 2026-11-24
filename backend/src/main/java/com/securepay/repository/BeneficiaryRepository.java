package com.securepay.repository;

import com.securepay.model.Beneficiary;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface BeneficiaryRepository extends JpaRepository<Beneficiary, Long> {
    List<Beneficiary> findByUserIdOrderByNicknameAsc(Long userId);

    boolean existsByUserIdAndAccountNumber(Long userId, String accountNumber);

    Optional<Beneficiary> findByUserIdAndAccountNumber(Long userId, String accountNumber);
}
