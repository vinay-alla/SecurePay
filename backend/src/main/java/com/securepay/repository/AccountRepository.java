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

    List<Account> findByUserIdOrderByIdAsc(Long userId);

    Optional<Account> findByAccountNumber(String accountNumber);

    Optional<Account> findFirstBySystemAccountTrue();

    boolean existsByAccountNumber(String accountNumber);

    List<Account> findByMerchantCategoryIsNotNullOrderByIdAsc();

    /** SELECT ... FOR UPDATE: blocks other transactions from changing this row until we commit. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.id = :id")
    Optional<Account> findByIdForUpdate(@Param("id") Long id);

    @Query("select coalesce(sum(a.balance), 0) from Account a")
    BigDecimal sumAllBalances();

    @Query("select coalesce(sum(a.balance), 0) from Account a where a.systemAccount = false")
    BigDecimal sumCustomerBalances();
}
