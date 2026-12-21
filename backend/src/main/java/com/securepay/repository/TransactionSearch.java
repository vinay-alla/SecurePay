package com.securepay.repository;

import com.securepay.model.RiskLevel;
import com.securepay.ledger.Money;
import com.securepay.model.Account;
import com.securepay.model.BankTransaction;
import com.securepay.model.BankTransaction.Status;
import com.securepay.model.User;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * Filters for transaction lists, turned into one parameterised database query. Every value is bound as a
 * parameter, never pasted into the query text, so search text cannot change the query.
 *
 * @param q         part of a reference, description, account number or the other party's name
 * @param direction DEBIT (money out) or CREDIT (money in); customer lists only
 */
public record TransactionSearch(String q, BankTransaction.Type type, Status status, String direction, LocalDate from,
                                LocalDate to, BigDecimal min, BigDecimal max, RiskLevel risk) {

    /** What a customer may see: everything they sent, and money they received once it really arrived. */
    public static final List<Status> VISIBLE_TO_RECIPIENT = List.of(Status.COMPLETED, Status.REVERSED);

    public Specification<BankTransaction> forCustomer(Collection<Long> accountIds, ZoneId zone) {
        return (root, query, cb) -> {
            Join<BankTransaction, Account> fromAcc = root.join("fromAccount", JoinType.LEFT);
            Join<BankTransaction, Account> toAcc = root.join("toAccount", JoinType.LEFT);
            Predicate sent = fromAcc.get("id").in(accountIds);
            Predicate received = cb.and(toAcc.get("id").in(accountIds), root.get("status").in(VISIBLE_TO_RECIPIENT));
            List<Predicate> all = new ArrayList<>();
            all.add(cb.or(sent, received));
            if ("DEBIT".equalsIgnoreCase(direction)) all.add(sent);
            if ("CREDIT".equalsIgnoreCase(direction)) all.add(cb.and(received, cb.or(fromAcc.isNull(), cb.not(sent))));
            common(all, root, fromAcc, toAcc, cb, zone);
            return cb.and(all.toArray(Predicate[]::new));
        };
    }

    public Specification<BankTransaction> forAdmin(ZoneId zone) {
        return (root, query, cb) -> {
            Join<BankTransaction, Account> fromAcc = root.join("fromAccount", JoinType.LEFT);
            Join<BankTransaction, Account> toAcc = root.join("toAccount", JoinType.LEFT);
            List<Predicate> all = new ArrayList<>();
            if (risk != null) all.add(cb.equal(root.get("riskLevel"), risk));
            common(all, root, fromAcc, toAcc, cb, zone);
            return cb.and(all.toArray(Predicate[]::new));
        };
    }

    private void common(List<Predicate> all, jakarta.persistence.criteria.Root<BankTransaction> root,
                        Join<BankTransaction, Account> fromAcc, Join<BankTransaction, Account> toAcc,
                        jakarta.persistence.criteria.CriteriaBuilder cb, ZoneId zone) {
        if (type != null) all.add(cb.equal(root.get("type"), type));
        if (status != null) all.add(cb.equal(root.get("status"), status));
        if (from != null) all.add(cb.greaterThanOrEqualTo(root.get("createdAt"), from.atStartOfDay(zone).toInstant()));
        if (to != null) all.add(cb.lessThan(root.get("createdAt"), to.plusDays(1).atStartOfDay(zone).toInstant()));
        if (min != null) all.add(cb.greaterThanOrEqualTo(root.get("amountPaise"), Money.toPaise(min)));
        if (max != null) all.add(cb.lessThanOrEqualTo(root.get("amountPaise"), Money.toPaise(max)));
        if (q != null && !q.isBlank()) {
            String like = "%" + q.trim().toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            Join<Account, User> fromUser = fromAcc.join("user", JoinType.LEFT);
            Join<Account, User> toUser = toAcc.join("user", JoinType.LEFT);
            List<Path<String>> fields = List.of(root.get("reference"), root.get("description"), root.get("merchantReference"),
                    fromAcc.get("accountNumber"), toAcc.get("accountNumber"), fromUser.get("fullName"), toUser.get("fullName"));
            all.add(cb.or(fields.stream().map(f -> cb.like(cb.lower(f), like, '\\')).toArray(Predicate[]::new)));
        }
    }
}
