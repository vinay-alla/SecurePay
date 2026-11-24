package com.securepay.service;

import com.securepay.dto.AccountDtos.AddBeneficiaryRequest;
import com.securepay.dto.AccountDtos.BeneficiaryDto;
import com.securepay.exception.ApiException;
import com.securepay.model.Account;
import com.securepay.model.Alert;
import com.securepay.model.Beneficiary;
import com.securepay.model.User;
import com.securepay.repository.AccountRepository;
import com.securepay.repository.BeneficiaryRepository;
import com.securepay.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;

@Service
public class BeneficiaryService {

    private final BeneficiaryRepository repo;
    private final AccountRepository accounts;
    private final UserRepository users;
    private final AlertService alerts;
    private final AuditService audit;
    private final Clock clock;

    public BeneficiaryService(BeneficiaryRepository repo, AccountRepository accounts, UserRepository users,
                              AlertService alerts, AuditService audit, Clock clock) {
        this.repo = repo;
        this.accounts = accounts;
        this.users = users;
        this.alerts = alerts;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<BeneficiaryDto> list(Long userId) {
        return repo.findByUserIdOrderByNicknameAsc(userId).stream()
                .map(b -> BeneficiaryDto.of(b, holderName(b.getAccountNumber())))
                .toList();
    }

    @Transactional
    public BeneficiaryDto add(Long userId, AddBeneficiaryRequest req) {
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        String number = req.accountNumber().trim().toUpperCase();
        Account target = accounts.findByAccountNumber(number)
                .filter(a -> !a.isSystemAccount())
                .orElseThrow(() -> ApiException.notFound("No SecurePay account has that number"));
        if (target.isOwnedBy(userId)) {
            throw ApiException.badRequest("That is your own account; use it directly as a transfer destination");
        }
        if (repo.existsByUserIdAndAccountNumber(userId, number)) {
            throw ApiException.conflict("This beneficiary is already saved");
        }
        Beneficiary saved = repo.save(new Beneficiary(user, number, req.nickname().trim(), clock.instant()));
        alerts.notify(user, "BENEFICIARY_ADDED", Alert.Severity.INFO,
                "New beneficiary " + saved.getNickname() + " (" + number + ") was added. "
                        + "Large first payments to new beneficiaries get extra checks.", null);
        audit.log(user.getEmail(), "BENEFICIARY_ADDED", number, "nickname=" + saved.getNickname());
        return BeneficiaryDto.of(saved, target.getUser().getFullName());
    }

    @Transactional
    public void delete(Long userId, Long beneficiaryId) {
        Beneficiary b = repo.findById(beneficiaryId)
                .filter(x -> x.getUser().getId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("Beneficiary not found"));
        repo.delete(b);
        audit.log(b.getUser().getEmail(), "BENEFICIARY_REMOVED", b.getAccountNumber(), null);
    }

    private String holderName(String accountNumber) {
        return accounts.findByAccountNumber(accountNumber)
                .map(a -> a.getUser() == null ? null : a.getUser().getFullName())
                .orElse(null);
    }
}
