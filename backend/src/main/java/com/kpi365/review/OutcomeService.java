package com.kpi365.review;

import com.kpi365.audit.AuditService;
import com.kpi365.common.ApiException;
import com.kpi365.review.ReviewDtos.DisputeRow;
import com.kpi365.review.ReviewDtos.PersonRef;
import com.kpi365.review.ReviewDtos.ReviewView;
import com.kpi365.security.CurrentPrincipal;
import com.kpi365.tenancy.TenantScoped;
import com.kpi365.users.AppUser;
import com.kpi365.users.UserStatus;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.util.*;

import static com.kpi365.review.ReviewSupport.checkRowVersion;

/** What happens after a rating is approved: accept, challenge, dispute resolution, reopen (spec §6, §6.1). */
@ApplicationScoped
public class OutcomeService {

    static final int MAX_TEXT = 2000;

    @Inject CurrentPrincipal principal;
    @Inject AuditService audit;
    @Inject ReviewReader reader;
    @Inject ReviewNotifier notifier;
    @Inject MarkService marks;

    @Transactional
    @TenantScoped
    public ReviewView accept(UUID reviewId, Map<String, Object> body) {
        Review r = lockAsEmployee(reviewId, body);
        r.state = Workflow.next(r.state, Workflow.Action.ACCEPT);
        r.finalizedAt = Instant.now();
        record(r, "REVIEW_ACCEPTED", Map.of("state", ReviewState.RATED), Map.of("state", r.state));
        Review.flush();
        return reader.viewFor(r);
    }

    @Transactional
    @TenantScoped
    public ReviewView challenge(UUID reviewId, Map<String, Object> body) {
        Review r = lockAsEmployee(reviewId, body);
        ReviewState next = Workflow.next(r.state, Workflow.Action.CHALLENGE);
        if (r.challengeDeadline != null && Instant.now().isAfter(r.challengeDeadline)) {
            throw ApiException.conflict("CHALLENGE_WINDOW_CLOSED", "The time to challenge this rating has passed");
        }
        if (r.challengeUsed) throw ApiException.conflict("ALREADY_CHALLENGED", "This rating was already challenged");
        String reason = ReviewSupport.requiredText(body, "reason", MAX_TEXT);

        Dispute d = new Dispute();
        d.companyId = r.companyId;
        d.reviewId = r.id;
        d.round = r.round;
        d.reason = reason;
        AppUser rater = r.raterId == null ? null : AppUser.findById(r.raterId);
        d.skipLevelId = rater == null || r.employeeId.equals(rater.managerId) ? null : rater.managerId;
        d.persist();
        r.state = next;
        r.challengeUsed = true;
        record(r, "REVIEW_CHALLENGED", Map.of("state", ReviewState.RATED), Map.of("state", r.state, "reason", reason));
        notifier.challenged(r, d.skipLevelId, eligibleAdmins(r));
        Review.flush();
        return reader.viewFor(r);
    }

    /** The skip-level's optional comment for HR; can be updated while the dispute is open. */
    @Transactional
    @TenantScoped
    public ReviewView skipLevelInput(UUID reviewId, Map<String, Object> body) {
        Review r = ReviewSupport.lockReview(reviewId, principal.requireCompanyId());
        Dispute d = openDispute(r);
        if (!principal.requireUserId().equals(d.skipLevelId)) {
            throw ApiException.forbidden("NOT_SKIP_LEVEL", "Only the rater's manager can add input to this dispute");
        }
        String comment = ReviewSupport.requiredText(body, "comment", MAX_TEXT);
        String before = d.skipLevelComment;
        d.skipLevelComment = comment;
        record(r, "DISPUTE_INPUT", mapOf("comment", before), Map.of("comment", comment));
        ReviewSupport.touch(r);
        Review.flush();
        return reader.viewFor(r);
    }

    /** UPHELD keeps the marks; REVISED applies the Admin's corrected marks and recomputes the score. Then FINAL. */
    @Transactional
    @TenantScoped
    public ReviewView decide(UUID reviewId, Map<String, Object> body) {
        UUID me = principal.requireUserId();
        Review r = ReviewSupport.lockReview(reviewId, principal.requireCompanyId());
        if (me.equals(r.employeeId)) throw ApiException.forbidden("OWN_REVIEW", "You cannot decide your own dispute");
        checkRowVersion(r.rowVersion, body);
        Dispute d = openDispute(r);
        if (!eligibleAdmins(r).contains(me)) {
            throw ApiException.forbidden("CONFLICT_OF_INTEREST",
                    "You rated or approved this review, so another Admin has to decide it");
        }
        DisputeOutcome outcome;
        try {
            outcome = DisputeOutcome.valueOf(String.valueOf(body.get("outcome")));
        } catch (IllegalArgumentException e) {
            throw ReviewSupport.invalid("outcome", "must be UPHELD or REVISED");
        }
        String comment = ReviewSupport.requiredText(body, "comment", MAX_TEXT);
        if (outcome == DisputeOutcome.REVISED) {
            if (!(body.get("items") instanceof List<?> items) || items.isEmpty()) {
                throw ReviewSupport.invalid("items", "are required to revise the rating");
            }
            marks.applyMarks(r, items, "MARKS_REVISED");
            List<Object> missing = ReviewItem.<ReviewItem>list("reviewId", r.id).stream().filter(i -> i.score == null)
                    .<Object>map(i -> Map.of("fieldId", i.fieldId.toString())).toList();
            if (!missing.isEmpty()) throw new ApiException(400, "MARKS_INCOMPLETE", "Every KPI needs a mark", missing);
        }
        d.outcome = outcome;
        d.resolutionComment = comment;
        d.decidedBy = me;
        d.decidedAt = Instant.now();
        r.state = Workflow.next(r.state, Workflow.Action.DECIDE);
        r.finalizedAt = d.decidedAt;
        record(r, "DISPUTE_DECIDED", Map.of("state", ReviewState.DISPUTED),
                Map.of("state", r.state, "outcome", outcome, "comment", comment, "finalScore", r.finalScore));
        notifier.decided(r);
        Review.flush();
        return reader.viewFor(r);
    }

    /** Admin only, with a reason, while the cycle is open. The whole flow runs again; marks stay for the rater. */
    @Transactional
    @TenantScoped
    public ReviewView reopen(UUID reviewId, Map<String, Object> body) {
        Review r = ReviewSupport.lockReview(reviewId, principal.requireCompanyId());
        if (principal.requireUserId().equals(r.employeeId)) {
            throw ApiException.forbidden("OWN_REVIEW", "You cannot reopen your own review");
        }
        checkRowVersion(r.rowVersion, body);
        // share-lock the cycle: a close in progress finishes first, and none can start until this commits
        CycleService.requireOpen(ReviewCycle.findById(r.cycleId, jakarta.persistence.LockModeType.PESSIMISTIC_READ));
        ReviewState next = Workflow.next(r.state, Workflow.Action.REOPEN);
        Object reasonValue = body.get("reason");
        String reason = reasonValue instanceof String s ? s.trim() : "";
        if (reason.isEmpty() || reason.length() > MAX_TEXT) {
            throw ApiException.badRequest("REASON_REQUIRED", "Give a reason for reopening this review");
        }
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("state", r.state);
        before.put("round", r.round);
        before.put("finalScore", r.finalScore);
        r.state = next;
        r.round++;
        r.challengeUsed = false;
        r.ratedAt = null;
        r.challengeDeadline = null;
        r.finalizedAt = null;
        record(r, "REVIEW_REOPENED", before, Map.of("state", r.state, "round", r.round, "reason", reason));
        notifier.reopened(r);
        Review.flush();
        return reader.viewFor(r);
    }

    /** Open disputes for the Admin queue, without the viewer's own review. */
    @Transactional
    @TenantScoped
    public List<DisputeRow> openDisputes() {
        UUID cid = principal.requireCompanyId();
        UUID me = principal.requireUserId();
        List<Review> disputed = Review.list("companyId = ?1 and state = ?2 and employeeId <> ?3",
                cid, ReviewState.DISPUTED, me);
        List<DisputeRow> out = new ArrayList<>();
        for (Review r : disputed) {
            Dispute d = Dispute.find("reviewId = ?1 and round = ?2", r.id, r.round).firstResult();
            if (d == null) continue;
            out.add(new DisputeRow(r.id, r.cycleId, ref(r.employeeId), ref(r.raterId), d.reason, d.createdAt,
                    ref(d.skipLevelId), d.skipLevelComment, eligibleAdmins(r).isEmpty(), r.rowVersion));
        }
        out.sort(Comparator.comparing(DisputeRow::createdAt));
        return out;
    }

    // --- helpers ---

    /** Active Admins who are not the employee, the rater, or an approver in this round (spec §6.1). */
    Set<UUID> eligibleAdmins(Review r) {
        Set<UUID> conflicted = new HashSet<>();
        conflicted.add(r.employeeId);
        if (r.raterId != null) conflicted.add(r.raterId);
        ApprovalStep.<ApprovalStep>list("reviewId = ?1 and round = ?2", r.id, r.round)
                .forEach(s -> conflicted.add(s.approverId));
        Set<UUID> out = new HashSet<>();
        AppUser.<AppUser>list("companyId = ?1 and isAdmin = true and status = ?2", r.companyId, UserStatus.ACTIVE)
                .forEach(u -> { if (!conflicted.contains(u.id)) out.add(u.id); });
        return out;
    }

    private Review lockAsEmployee(UUID reviewId, Map<String, Object> body) {
        Review r = ReviewSupport.lockReview(reviewId, principal.requireCompanyId());
        if (!principal.requireUserId().equals(r.employeeId)) {
            throw ApiException.forbidden("NOT_YOUR_REVIEW", "Only the employee can respond to their rating");
        }
        checkRowVersion(r.rowVersion, body);
        return r;
    }

    private static Dispute openDispute(Review r) {
        Dispute d = r.state != ReviewState.DISPUTED ? null
                : Dispute.find("reviewId = ?1 and round = ?2", r.id, r.round).firstResult();
        if (d == null) throw ApiException.conflict("INVALID_TRANSITION", "This review has no open dispute");
        return d;
    }

    private static PersonRef ref(UUID id) {
        if (id == null) return null;
        AppUser u = AppUser.findById(id);
        return new PersonRef(id, u == null ? null : u.name);
    }

    private static Map<String, Object> mapOf(String k, Object v) {
        Map<String, Object> m = new HashMap<>();
        m.put(k, v);
        return m;
    }

    private void record(Review r, String action, Object before, Object after) {
        audit.record(r.companyId, AuditService.ACTOR_USER, principal.requireUserId(), "REVIEW", r.id, action, before, after);
    }
}
