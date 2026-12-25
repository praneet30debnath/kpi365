package com.kpi365.review;

import com.kpi365.audit.AuditService;
import com.kpi365.security.CurrentPrincipal;
import com.kpi365.users.AppUser;
import com.kpi365.users.UserStatus;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.util.*;

/** What happens to reviews when someone leaves (spec §6.3). Runs in the deactivation's transaction. */
@ApplicationScoped
public class ReviewLifecycle {

    private static final List<ReviewState> IN_PROGRESS =
            List.of(ReviewState.DRAFT, ReviewState.IN_APPROVAL, ReviewState.RATED, ReviewState.DISPUTED);

    @Inject CurrentPrincipal principal;
    @Inject AuditService audit;
    @Inject ApprovalService approvals;
    @Inject ReviewNotifier notifier;

    @Transactional(Transactional.TxType.MANDATORY)
    public void onDeactivated(UUID userId) {
        AppUser user = AppUser.findById(userId);
        if (user == null) return;
        cancelOwnReviews(user);
        moveApprovalSteps(user);
        // Reviews they rate keep them as rater and show up as "needs a rater" until an Admin reassigns them.
    }

    private void cancelOwnReviews(AppUser user) {
        List<Review> own = Review.getEntityManager().createQuery("""
                        select r from Review r, ReviewCycle c where r.cycleId = c.id and r.employeeId = :u
                          and r.companyId = :co and c.status = com.kpi365.review.CycleStatus.OPEN and r.state in :states
                        """, Review.class)
                .setParameter("u", user.id).setParameter("co", user.companyId).setParameter("states", IN_PROGRESS)
                .getResultList();
        for (Review found : own) {
            Review r = ReviewSupport.lockReview(found.id, user.companyId);
            if (!IN_PROGRESS.contains(r.state)) continue;
            ReviewState before = r.state;
            r.state = Workflow.next(r.state, Workflow.Action.CANCEL);
            record(r, "REVIEW_CANCELLED", Map.of("state", before), Map.of("state", r.state, "reason", "employee deactivated"));
        }
    }

    /** Their pending steps go to the next active person above them, or are skipped when there is no one. */
    private void moveApprovalSteps(AppUser user) {
        // Only ids here: the steps themselves are read after the review is locked, so a concurrent approve that
        // committed first is seen, never overwritten.
        List<UUID> reviewIds = ApprovalStep.getEntityManager().createQuery(
                        "select distinct s.reviewId from ApprovalStep s where s.approverId = :u and s.companyId = :c "
                                + "and s.decision = :d", UUID.class)
                .setParameter("u", user.id).setParameter("c", user.companyId).setParameter("d", Decision.PENDING)
                .getResultList();
        for (UUID reviewId : reviewIds) {
            Review r = ReviewSupport.lockReview(reviewId, user.companyId);
            if (r.state != ReviewState.IN_APPROVAL) continue;
            ApprovalStep step = ApprovalStep.find("reviewId = ?1 and round = ?2 and approverId = ?3 and decision = ?4",
                    r.id, r.round, user.id, Decision.PENDING).firstResult();
            if (step == null) continue;
            ApprovalStep current = ApprovalService.nextPending(r);
            Set<UUID> inChain = new HashSet<>();
            ApprovalStep.<ApprovalStep>list("reviewId = ?1 and round = ?2", r.id, r.round)
                    .forEach(s -> inChain.add(s.approverId));
            UUID replacement = nextUp(user, r.employeeId, inChain);
            Map<String, Object> before = Map.of("seq", step.seq, "approverId", user.id);
            if (replacement != null) {
                step.approverId = replacement;
                record(r, "APPROVAL_STEP_MOVED", before, Map.of("seq", step.seq, "approverId", replacement));
                if (current != null && current.id.equals(step.id)) notifier.submitted(r, replacement);
            } else {
                step.decision = Decision.SKIPPED;
                step.decidedAt = Instant.now();
                record(r, "APPROVAL_STEP_SKIPPED", before, Map.of("seq", step.seq, "decision", Decision.SKIPPED));
                ApprovalStep next = ApprovalService.nextPending(r);
                if (next == null) {
                    approvals.markRated(r, ReviewSupport.cycleOf(r));
                } else if (current != null && current.id.equals(step.id)) {
                    notifier.submitted(r, next.approverId);
                }
            }
            ReviewSupport.touch(r);
        }
    }

    private static UUID nextUp(AppUser from, UUID employee, Set<UUID> inChain) {
        Set<UUID> seen = new HashSet<>();
        UUID cursor = from.managerId;
        while (cursor != null && seen.add(cursor)) {
            AppUser u = AppUser.find("id = ?1 and companyId = ?2", cursor, from.companyId).firstResult();
            if (u == null) return null;
            if (u.status != UserStatus.DEACTIVATED && !u.id.equals(employee) && !inChain.contains(u.id)) return u.id;
            cursor = u.managerId;
        }
        return null;
    }

    private void record(Review r, String action, Object before, Object after) {
        audit.record(r.companyId, AuditService.ACTOR_USER, principal.requireUserId(), "REVIEW", r.id, action, before, after);
    }
}
