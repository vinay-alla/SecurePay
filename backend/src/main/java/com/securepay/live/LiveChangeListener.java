package com.securepay.live;

import com.securepay.dto.AlertDto;
import com.securepay.live.LiveUpdates.Message;
import com.securepay.model.*;
import jakarta.persistence.PostPersist;
import jakarta.persistence.PostUpdate;
import org.hibernate.Hibernate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Turns saved entities into live updates. Listening to the entities (see {@code @EntityListeners} on each one)
 * rather than calling this from every service means no payment path can forget to announce itself.
 * Nothing is sent until the database transaction commits: a payment that rolls back is never announced, and a
 * browser that re-reads the data straight away always sees the new state.
 */
@Component
public class LiveChangeListener {

    /** recipient null = all admins; message null = re-check that user's session. A set of these removes repeats. */
    private record Delivery(Long userId, Message message) {
    }

    private final LiveUpdates live;

    public LiveChangeListener(LiveUpdates live) {
        this.live = live;
    }

    @PostPersist
    public void created(Object entity) {
        if (entity instanceof Alert a) {
            send(a.getUser(), new Message("alerts", AlertDto.of(a)));
            admins("alerts");
        } else {
            changed(entity);
        }
    }

    @PostUpdate
    public void updated(Object entity) {
        // Marked as read: the customer's other tabs update their badge, with no second toast.
        if (entity instanceof Alert a) send(a.getUser(), new Message("alerts", null));
        else changed(entity);
    }

    private void changed(Object entity) {
        // Analysts only: a reported scammer must not learn that a case about them was opened.
        if (entity instanceof FraudCase) {
            admins("cases");
            return;
        }
        switch (entity) {
            case BankTransaction t -> {
                send(t.getInitiatedBy(), new Message("transactions", null));
                owner(t.getFromAccount());
                owner(t.getToAccount());
                admins("transactions");
            }
            case Account a -> send(a.getUser(), new Message("accounts", null));
            case PaymentRequest r -> {
                send(r.getRequester(), new Message("requests", null));
                send(r.getPayer(), new Message("requests", null));
            }
            case SupportTicket t -> {
                send(t.getUser(), new Message("tickets", null));
                admins("tickets");
            }
            case User u -> queue(new Delivery(u.getId(), null));
            case UserSession s when s.getRevokedAt() != null -> queue(new Delivery(s.getUserId(), null));
            default -> { }
        }
    }

    private void owner(Account account) {
        // Never trigger a lazy load in the middle of a flush. When money moves both accounts are already loaded.
        if (account != null && Hibernate.isInitialized(account)) send(account.getUser(), new Message("transactions", null));
    }

    private void send(User user, Message message) {
        if (user != null) queue(new Delivery(user.getId(), message));
    }

    private void admins(String topic) {
        queue(new Delivery(null, new Message(topic, null)));
    }

    private void queue(Delivery d) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            deliver(d);
            return;
        }
        AfterCommit pending = TransactionSynchronizationManager.getSynchronizations().stream()
                .filter(AfterCommit.class::isInstance).map(AfterCommit.class::cast).findFirst().orElse(null);
        if (pending == null) {
            pending = new AfterCommit();
            TransactionSynchronizationManager.registerSynchronization(pending);
        }
        pending.deliveries.add(d);
    }

    private void deliver(Delivery d) {
        if (d.message() == null) live.recheck(d.userId());
        else if (d.userId() == null) live.toAdmins(d.message());
        else live.toUser(d.userId(), d.message());
    }

    private final class AfterCommit implements TransactionSynchronization {
        private final Set<Delivery> deliveries = new LinkedHashSet<>();

        @Override
        public void afterCommit() {
            deliveries.forEach(LiveChangeListener.this::deliver);
        }
    }
}
