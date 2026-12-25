package com.kpi365.review;

import com.kpi365.audit.AuditService;
import com.kpi365.common.ApiException;
import com.kpi365.kpi.KpiField;
import com.kpi365.review.ReviewDtos.ReviewSummary;
import com.kpi365.review.ReviewDtos.ReviewView;
import com.kpi365.security.CurrentPrincipal;
import com.kpi365.tenancy.TenantScoped;
import com.kpi365.users.AppUser;
import com.kpi365.users.UserStatus;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static com.kpi365.review.ReviewSupport.checkRowVersion;

/** Submitting a rating and the sequential approval chain (spec §6, IN_APPROVAL). */
@ApplicationScoped
public class ApprovalService {

    @Inject CurrentPrincipal principal;
    @Inject AuditService audit;
    @Inject ReviewReader reader;
    @Inject ReviewNotifier notifier;

    @Transactional
    @TenantScoped
    public ReviewView submit(UUID reviewId, Map<String, Object> body) {
        Review r = ReviewSupport.lockReview(reviewId, principal.requireCompanyId());
        if (!principal.requireUserId().equals(r.raterId)) {
            throw ApiException.forbidden("NOT_YOUR_REVIEW", "Only the rater can submit this review");
        }
        checkRowVersion(r.rowVersion, body);
        ReviewCycle c = ReviewSupport.cycleOf(r);
        CycleService.requireOpen(c);
        ReviewState next = Workflow.next(r.state, Workflow.Action.SUBMIT);

        List<ReviewItem> items = ReviewItem.list("reviewId", r.id);
        Map<UUID, KpiField> fields = TargetService.fieldsOf(r);
        List<Object> missing = items.stream().filter(i -> i.score == null)
                .<Object>map(i -> Map.of("fieldId", i.fieldId.toString())).toList();
        if (items.isEmpty() || !missing.isEmpty()) {
            throw new ApiException(400, "MARKS_INCOMPLETE", items.isEmpty()
                    ? "This review has no KPI fields yet" : "Every KPI needs a mark before submitting", missing);
        }
        r.finalScore = ReviewScoring.finalScore(items, fields);
        r.state = next;

        List<UUID> chain = buildChain(r, c.approvalLevels == null ? 0 : c.approvalLevels);
        for (int seq = 0; seq < chain.size(); seq++) {
            ApprovalStep s = new ApprovalStep();
            s.companyId = r.companyId;
            s.reviewId = r.id;
            s.round = r.round;
            s.seq = seq + 1;
            s.approverId = chain.get(seq);
            s.persist();
        }
        record(r, "REVIEW_SUBMITTED", Map.of("state", ReviewState.DRAFT),
                Map.of("state", r.state, "finalScore", r.finalScore, "approvers", chain));
        if (chain.isEmpty()) {
            markRated(r, c);
        } else {
            notifier.submitted(r, chain.get(0));
        }
        Review.flush();
        return reader.viewFor(r);
    }

    @Transactional
    @TenantScoped
    public ReviewView approve(UUID reviewId, Map<String, Object> body) {
        Review r = ReviewSupport.lockReview(reviewId, principal.requireCompanyId());
        checkRowVersion(r.rowVersion, body); // first, so a double-click reads as STALE_VERSION
        ApprovalStep step = currentStepFor(r);
        step.decision = Decision.APPROVED;
        step.comment = optionalComment(body);
        step.decidedAt = Instant.now();
        record(r, "REVIEW_APPROVED", null, Map.of("seq", step.seq, "round", step.round));
        ApprovalStep next = nextPending(r);
        if (next == null) {
            r.state = Workflow.next(r.state, Workflow.Action.APPROVE_LAST);
            markRated(r, ReviewSupport.cycleOf(r));
        } else {
            notifier.submitted(r, next.approverId);
        }
        ReviewSupport.touch(r);
        Review.flush();
        return reader.viewFor(r);
    }

    /** Back to DRAFT with a comment; the rater fixes and resubmits, which starts a fresh round of approvals. */
    @Transactional
    @TenantScoped
    public ReviewView sendBack(UUID reviewId, Map<String, Object> body) {
        Review r = ReviewSupport.lockReview(reviewId, principal.requireCompanyId());
        checkRowVersion(r.rowVersion, body); // first, so a double-click reads as STALE_VERSION
        ApprovalStep step = currentStepFor(r);
        String comment = optionalComment(body);
        if (comment == null) throw ApiException.badRequest("COMMENT_REQUIRED", "Say what needs to change");
        r.state = Workflow.next(r.state, Workflow.Action.SEND_BACK);
        step.decision = Decision.SENT_BACK;
        step.comment = comment;
        step.decidedAt = Instant.now();
        ApprovalStep.update("decision = ?1 where reviewId = ?2 and round = ?3 and decision = ?4",
                Decision.SKIPPED, r.id, r.round, Decision.PENDING);
        record(r, "REVIEW_SENT_BACK", Map.of("state", ReviewState.IN_APPROVAL, "round", r.round),
                Map.of("state", r.state, "round", r.round + 1, "comment", comment));
        r.round++;
        notifier.sentBack(r);
        Review.flush();
        return reader.viewFor(r);
    }

    /** Reviews where I hold the step that is up next. */
    @Transactional
    @TenantScoped
    public List<ReviewSummary> inbox() {
        UUID me = principal.requireUserId();
        List<Review> mine = Review.getEntityManager().createQuery("""
                        select r from Review r, ApprovalStep s
                        where s.reviewId = r.id and s.round = r.round and s.approverId = :me
                          and s.decision = com.kpi365.review.Decision.PENDING
                          and r.state = com.kpi365.review.ReviewState.IN_APPROVAL and r.companyId = :c
                          and not exists (select 1 from ApprovalStep p where p.reviewId = r.id and p.round = r.round
                                          and p.decision = com.kpi365.review.Decision.PENDING and p.seq < s.seq)
                        """, Review.class)
                .setParameter("me", me).setParameter("c", principal.requireCompanyId()).getResultList();
        return reader.summaries(mine);
    }

    // --- chain ---

    /**
     * The rater's manager, then theirs, up to {@code levels} people (spec §6), from the hierarchy as it is now.
     * Deactivated people and the employee themself are passed over.
     */
    List<UUID> buildChain(Review r, int levels) {
        List<UUID> chain = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        AppUser rater = AppUser.findById(r.raterId);
        UUID cursor = rater == null ? null : rater.managerId;
        while (cursor != null && chain.size() < levels && seen.add(cursor)) {
            AppUser u = AppUser.find("id = ?1 and companyId = ?2", cursor, r.companyId).firstResult();
            if (u == null) break;
            if (u.status != UserStatus.DEACTIVATED && !u.id.equals(r.employeeId)) chain.add(u.id);
            cursor = u.managerId;
        }
        return chain;
    }

    /** The lowest pending step of the current round, which must be the caller's. */
    private ApprovalStep currentStepFor(Review r) {
        if (r.state != ReviewState.IN_APPROVAL) {
            throw ApiException.conflict("INVALID_TRANSITION", "This review is not waiting for approval");
        }
        ApprovalStep step = nextPending(r);
        if (step == null || !step.approverId.equals(principal.requireUserId())) {
            throw ApiException.forbidden("NOT_YOUR_STEP", "It's not your turn to approve this review");
        }
        return step;
    }

    static ApprovalStep nextPending(Review r) {
        return ApprovalStep.find("reviewId = ?1 and round = ?2 and decision = ?3 order by seq",
                r.id, r.round, Decision.PENDING).firstResult();
    }

    /** RATED: the employee can now see the rating and has the cycle's challenge window to respond. */
    void markRated(Review r, ReviewCycle c) {
        if (r.state != ReviewState.RATED) r.state = Workflow.next(r.state, Workflow.Action.APPROVE_LAST);
        r.ratedAt = Instant.now();
        r.challengeDeadline = r.ratedAt.plus(Duration.ofDays(c.challengeWindowDays == null ? 7 : c.challengeWindowDays));
        record(r, "REVIEW_RATED", Map.of("state", ReviewState.IN_APPROVAL),
                Map.of("state", r.state, "finalScore", r.finalScore, "challengeDeadline", r.challengeDeadline.toString()));
        notifier.rated(r);
    }

    private static String optionalComment(Map<String, Object> body) {
        Object v = body == null ? null : body.get("comment");
        String s = v instanceof String str ? str.trim() : "";
        if (s.length() > MarkService.MAX_COMMENT) {
            throw ReviewSupport.invalid("comment", "can be at most " + MarkService.MAX_COMMENT + " characters");
        }
        return s.isEmpty() ? null : s;
    }

    private void record(Review r, String action, Object before, Object after) {
        audit.record(r.companyId, AuditService.ACTOR_USER, principal.requireUserId(), "REVIEW", r.id, action, before, after);
    }
}
