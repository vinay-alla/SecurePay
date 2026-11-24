package com.securepay.service;

import com.securepay.config.SecurePayProperties;
import com.securepay.exception.ApiException;
import com.securepay.model.Account;
import com.securepay.model.Alert;
import com.securepay.model.Card;
import com.securepay.model.User;
import com.securepay.repository.AccountRepository;
import com.securepay.repository.CardRepository;
import com.securepay.repository.UserRepository;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Simulated virtual debit cards. Only the last four digits are kept; the card is a payment handle for an account. */
@Service
public class CardService {

    public static final BigDecimal MAX_CARD_LIMIT = new BigDecimal("200000.00");
    private static final int MAX_ACTIVE_CARDS = 3;

    public record CreateCardRequest(@NotNull Long accountId, @Pattern(regexp = "VISA|RUPAY|MASTERCARD") String network) {
    }

    public record UpdateCardRequest(Boolean onlineEnabled, Boolean internationalEnabled,
                                    @DecimalMin("1.00") @Digits(integer = 15, fraction = 2) BigDecimal perTxnLimit,
                                    @Pattern(regexp = "ACTIVE|FROZEN|CANCELLED") String status) {
    }

    public record CardDto(Long id, Long accountId, String accountNumber, String maskedNumber, String last4, String network,
                          String holderName, String expiry, String status, boolean onlineEnabled,
                          boolean internationalEnabled, BigDecimal perTxnLimit, Instant createdAt) {
        static CardDto of(Card c) {
            return new CardDto(c.getId(), c.getAccount().getId(), c.getAccount().getAccountNumber(),
                    "•••• •••• •••• " + c.getLast4(), c.getLast4(),
                    c.getNetwork(), c.getHolderName(), String.format("%02d/%02d", c.getExpiryMonth(), c.getExpiryYear() % 100),
                    c.getStatus().name(), c.isOnlineEnabled(), c.isInternationalEnabled(), c.getPerTxnLimit(), c.getCreatedAt());
        }
    }

    private final CardRepository cards;
    private final AccountRepository accounts;
    private final UserRepository users;
    private final AlertService alerts;
    private final AuditService audit;
    private final SecureRandom random;
    private final SecurePayProperties props;
    private final Clock clock;

    public CardService(CardRepository cards, AccountRepository accounts, UserRepository users, AlertService alerts,
                       AuditService audit, SecureRandom random, SecurePayProperties props, Clock clock) {
        this.cards = cards;
        this.accounts = accounts;
        this.users = users;
        this.alerts = alerts;
        this.audit = audit;
        this.random = random;
        this.props = props;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<CardDto> list(Long userId) {
        return cards.findByUserIdOrderByIdAsc(userId).stream().map(CardDto::of).toList();
    }

    @Transactional
    public CardDto create(Long userId, CreateCardRequest req) {
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        Account account = accounts.findById(req.accountId()).filter(a -> a.isOwnedBy(userId))
                .orElseThrow(() -> ApiException.notFound("Account not found"));
        if (account.getStatus() != Account.Status.ACTIVE) throw ApiException.badRequest("Cards can only be issued on active accounts");
        if (cards.countByUserIdAndStatusNot(userId, Card.Status.CANCELLED) >= MAX_ACTIVE_CARDS) {
            throw ApiException.badRequest("You can have at most " + MAX_ACTIVE_CARDS + " cards. Cancel one first.");
        }
        LocalDate expiry = LocalDate.now(clock.withZone(props.zone())).plusYears(4);
        String last4 = String.format("%04d", random.nextInt(10_000));
        Card card = cards.save(new Card(user, account, last4, req.network() == null ? "RUPAY" : req.network(),
                user.getFullName().toUpperCase(), expiry.getMonthValue(), expiry.getYear(),
                new BigDecimal("25000.00"), clock.instant()));
        alerts.notify(user, "CARD_ISSUED", Alert.Severity.INFO,
                "Your virtual " + card.getNetwork() + " card ending " + last4 + " is ready. Online payments are on, international is off.", null);
        audit.log(user.getEmail(), "CARD_ISSUED", "card:" + card.getId(), "account=" + account.getAccountNumber());
        return CardDto.of(card);
    }

    @Transactional
    public CardDto update(Long userId, Long cardId, UpdateCardRequest req) {
        Card c = cards.findById(cardId).filter(x -> x.getUser().getId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("Card not found"));
        if (c.getStatus() == Card.Status.CANCELLED) throw ApiException.conflict("This card is cancelled");
        StringBuilder changes = new StringBuilder();
        if (req.onlineEnabled() != null) {
            c.setOnlineEnabled(req.onlineEnabled());
            changes.append("online=").append(req.onlineEnabled()).append(' ');
        }
        if (req.internationalEnabled() != null) {
            c.setInternationalEnabled(req.internationalEnabled());
            changes.append("international=").append(req.internationalEnabled()).append(' ');
        }
        if (req.perTxnLimit() != null) {
            if (req.perTxnLimit().compareTo(MAX_CARD_LIMIT) > 0) {
                throw ApiException.badRequest("The card limit cannot exceed " + MAX_CARD_LIMIT.toPlainString());
            }
            c.setPerTxnLimit(req.perTxnLimit());
            changes.append("limit=").append(req.perTxnLimit()).append(' ');
        }
        if (req.status() != null) {
            Card.Status next = Card.Status.valueOf(req.status());
            if (next != c.getStatus()) {
                c.setStatus(next);
                changes.append("status=").append(next).append(' ');
                alerts.notify(c.getUser(), "CARD_" + next, next == Card.Status.ACTIVE ? Alert.Severity.INFO : Alert.Severity.WARNING,
                        "Card ending " + c.getLast4() + " is now " + next.name().toLowerCase() + ".", null);
            }
        }
        audit.log(c.getUser().getEmail(), "CARD_UPDATED", "card:" + c.getId(), changes.toString().trim());
        return CardDto.of(c);
    }
}
