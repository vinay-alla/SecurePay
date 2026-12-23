package com.securepay.repository;

import com.securepay.model.Account;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

public interface AccountRepository extends JpaRepository<Account, Long> {

    List<Account> findByUserIdInOrderByIdAsc(java.util.Collection<Long> userIds);

    List<Account> findByUserIdOrderByIdAsc(Long userId);

    Optional<Account> findByAccountNumber(String accountNumber);

    Optional<Account> findFirstBySystemAccountTrue();

    boolean existsByAccountNumber(String accountNumber);

    List<Account> findByMerchantCategoryIsNotNullOrderByIdAsc();

    @Query("select coalesce(sum(a.balancePaise), 0) from Account a")
    long sumAllBalancesPaise();

    @Query("select coalesce(sum(a.balancePaise), 0) from Account a where a.systemAccount = false")
    long sumCustomerBalancesPaise();
}
