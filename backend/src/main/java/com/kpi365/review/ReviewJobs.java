package com.kpi365.review;

import com.kpi365.audit.AuditService;
import com.kpi365.tenancy.SystemScoped;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Background work across all companies. Each review is handled in its own transaction with a row lock and a fresh
 * state check, so running twice, or alongside a user's accept or challenge, changes nothing twice.
 */
@ApplicationScoped
public class ReviewJobs {

    static final int REMIND_DAYS_BEFORE = 2;
    private static final org.jboss.logging.Logger LOG = org.jboss.logging.Logger.getLogger(ReviewJobs.class);

    @Inject EntityManager em;
    @Inject AuditService audit;
    @Inject ReviewNotifier notifier;
    @Inject ReviewJobs self;

    @Scheduled(every = "10m", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void scheduledFinalize() {
        autoFinalize();
    }

    @Scheduled(every = "1h", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void scheduledReminders() {
        sendReminders();
    }

    /** RATED reviews whose challenge window has closed become FINAL. Returns how many. */
    public int autoFinalize() {
        int n = 0;
        for (UUID id : self.expiredIds()) {
            try {
                if (self.finalizeOne(id)) n++;
            } catch (RuntimeException e) {
                LOG.errorf(e, "Could not auto-finalize review %s; will retry next run", id);
            }
        }
        return n;
    }

    /** One email per DRAFT review per UTC day, from two days before the rating deadline. Returns how many. */
    public int sendReminders() {
        int n = 0;
        for (UUID id : self.dueIds()) {
            try {
                if (self.remindOne(id)) n++;
            } catch (RuntimeException e) {
                LOG.errorf(e, "Could not send a reminder for review %s", id);
            }
        }
        return n;
    }

    @Transactional
    @SystemScoped
    public List<UUID> expiredIds() {
        return em.createQuery("select r.id from Review r where r.state = :s and r.challengeDeadline <= :now", UUID.class)
                .setParameter("s", ReviewState.RATED).setParameter("now", Instant.now()).getResultList();
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    @SystemScoped
    public boolean finalizeOne(UUID id) {
        Review r = em.find(Review.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (r == null || r.state != ReviewState.RATED || r.challengeDeadline == null
                || r.challengeDeadline.isAfter(Instant.now())) {
            return false;
        }
        r.state = Workflow.next(r.state, Workflow.Action.EXPIRE);
        r.finalizedAt = Instant.now();
        audit.record(r.companyId, AuditService.ACTOR_SYSTEM, null, "REVIEW", r.id, "REVIEW_AUTO_FINALIZED",
                Map.of("state", ReviewState.RATED), Map.of("state", r.state));
        notifier.finalized(r);
        return true;
    }

    @Transactional
    @SystemScoped
    public List<UUID> dueIds() {
        LocalDate today = ReviewSupport.today();
        return em.createQuery("""
                        select r.id from Review r, ReviewCycle c
                        where r.cycleId = c.id and c.status = :open and r.state = :draft and r.raterId is not null
                          and c.ratingDeadline <= :remindFrom
                          and (r.lastReminderOn is null or r.lastReminderOn < :today)
                        """, UUID.class)
                .setParameter("open", CycleStatus.OPEN).setParameter("draft", ReviewState.DRAFT)
                .setParameter("remindFrom", today.plusDays(REMIND_DAYS_BEFORE)).setParameter("today", today)
                .getResultList();
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    @SystemScoped
    public boolean remindOne(UUID id) {
        LocalDate today = ReviewSupport.today();
        Review r = em.find(Review.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (r == null || r.state != ReviewState.DRAFT || r.raterId == null
                || (r.lastReminderOn != null && !r.lastReminderOn.isBefore(today))) {
            return false;
        }
        ReviewCycle c = em.find(ReviewCycle.class, r.cycleId);
        if (c.status != CycleStatus.OPEN) return false;
        // bookkeeping only: a plain update, so the review's rowVersion (and a rater's open form) stays valid
        em.createNativeQuery("update review set last_reminder_on = :d where id = :id")
                .setParameter("d", today).setParameter("id", r.id).executeUpdate();
        notifier.ratingDue(r, c.ratingDeadline, today.isAfter(c.ratingDeadline));
        return true;
    }
}
