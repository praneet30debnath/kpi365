package com.kpi365.email;

import com.kpi365.tenancy.SystemScoped;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import org.jboss.logging.Logger;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Drains the outbox. Each email is claimed, sent and marked in its own transaction. */
@ApplicationScoped
public class OutboxProcessor {

    static final int MAX_ATTEMPTS = 5;
    private static final Logger LOG = Logger.getLogger(OutboxProcessor.class);

    @Inject EntityManager em;
    @Inject Instance<EmailSender> senders;
    @Inject OutboxProcessor self;

    @Scheduled(every = "30s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void scheduled() {
        processBatch(50);
    }

    /** Returns how many emails were sent. Each pending email is tried at most once per batch. */
    public int processBatch(int max) {
        int sent = 0;
        for (UUID id : self.pendingIds(max)) {
            if (self.processOne(id)) sent++;
        }
        return sent;
    }

    @Transactional
    @SystemScoped
    @SuppressWarnings("unchecked")
    public List<UUID> pendingIds(int max) {
        return em.createNativeQuery(
                        "select id from email_outbox where status = 'PENDING' order by created_at limit :max", UUID.class)
                .setParameter("max", max)
                .getResultList();
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    @SystemScoped
    public boolean processOne(UUID id) {
        List<?> claimed = em.createNativeQuery(
                        "select id from email_outbox where id = :id and status = 'PENDING' for update skip locked")
                .setParameter("id", id)
                .getResultList();
        if (claimed.isEmpty()) return false;

        OutboxEmail e = OutboxEmail.findById(id);
        try {
            senders.get().send(e.toAddress, e.subject, e.bodyText);
            e.status = OutboxEmail.Status.SENT;
            e.sentAt = Instant.now();
            return true;
        } catch (Exception ex) {
            e.attempts++;
            e.lastError = String.valueOf(ex.getMessage());
            if (e.attempts >= MAX_ATTEMPTS) e.status = OutboxEmail.Status.FAILED;
            LOG.warnf("Email %s attempt %d failed: %s", id, e.attempts, ex.getMessage());
            return false;
        }
    }
}
