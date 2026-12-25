package com.kpi365.review;

import com.kpi365.common.ApiException;
import com.kpi365.kpi.KpiField;
import com.kpi365.review.ReviewAccess.Role;
import com.kpi365.review.ReviewDtos.*;
import com.kpi365.security.CurrentPrincipal;
import com.kpi365.tenancy.TenantScoped;
import com.kpi365.users.AppUser;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.util.*;

/**
 * Builds every review the API returns. Each view goes through {@link ReviewAccess#marksVisible}, so there is no
 * read path that skips the visibility rules.
 */
@ApplicationScoped
public class ReviewReader {

    @Inject CurrentPrincipal principal;
    @Inject ReviewAccess access;

    @Transactional
    @TenantScoped
    public ReviewView get(UUID id) {
        Review r = Review.find("id = ?1 and companyId = ?2", id, principal.requireCompanyId()).firstResult();
        if (r == null) throw notFound();
        return viewFor(r);
    }

    /** The view of {@code r} for the current user, or 404 when they have no relation to it. */
    @Transactional(Transactional.TxType.MANDATORY)
    public ReviewView viewFor(Review r) {
        Set<Role> roles = access.rolesOf(r, principal.requireUserId(), principal.isAdmin());
        if (roles.contains(Role.NONE)) throw notFound();
        return view(r, roles);
    }

    @Transactional
    @TenantScoped
    public List<ReviewSummary> mine() {
        UUID me = principal.requireUserId();
        List<Review> reviews = Review.list("companyId = ?1 and employeeId = ?2", principal.requireCompanyId(), me);
        return summaries(reviews);
    }

    /** My whole subtree in a cycle (default: the open one). */
    @Transactional
    @TenantScoped
    public List<ReviewSummary> team(UUID cycleId) {
        UUID cid = principal.requireCompanyId();
        UUID cycle = cycleId;
        if (cycle == null) {
            ReviewCycle open = ReviewCycle.find("companyId = ?1 and status = ?2", cid, CycleStatus.OPEN).firstResult();
            if (open == null) return List.of();
            cycle = open.id;
        }
        Set<UUID> subtree = access.subtreeOf(principal.requireUserId(), cid);
        if (subtree.isEmpty()) return List.of();
        return summaries(Review.list("companyId = ?1 and cycleId = ?2 and employeeId in ?3", cid, cycle, subtree));
    }

    /** Admin list of a cycle: every review except the viewer's own (spec §6.1). */
    @Transactional
    @TenantScoped
    public List<ReviewSummary> adminList(UUID cycleId, ReviewState state, Boolean needsRater, Boolean needsTemplate) {
        UUID cid = principal.requireCompanyId();
        if (ReviewCycle.count("id = ?1 and companyId = ?2", cycleId, cid) == 0) {
            throw ApiException.notFound("CYCLE_NOT_FOUND", "No such cycle in this company");
        }
        UUID me = principal.requireUserId();
        Set<UUID> inactive = CycleService.inactiveUsers(cid);
        List<Review> reviews = Review.<Review>list("companyId = ?1 and cycleId = ?2 and employeeId <> ?3", cid, cycleId, me)
                .stream()
                .filter(r -> state == null || r.state == state)
                .filter(r -> needsRater == null || needsRater == CycleService.needsRater(r, inactive))
                .filter(r -> needsTemplate == null || needsTemplate == (r.templateId == null && r.state != ReviewState.CANCELLED))
                .toList();
        return summaries(reviews);
    }

    // --- building views ---

    List<ReviewSummary> summaries(List<Review> reviews) {
        UUID me = principal.requireUserId();
        boolean admin = principal.isAdmin();
        Map<UUID, AppUser> people = people(reviews.stream()
                .flatMap(r -> java.util.stream.Stream.of(r.employeeId, r.raterId)).toList());
        Map<UUID, ReviewCycle> cycles = new HashMap<>();
        List<ReviewSummary> out = new ArrayList<>();
        for (Review r : reviews) {
            ReviewCycle c = cycles.computeIfAbsent(r.cycleId, id -> ReviewCycle.findById(id));
            boolean visible = ReviewAccess.marksVisible(access.rolesOf(r, me, admin), r.state);
            out.add(new ReviewSummary(r.id, r.cycleId, c.name, ref(people, r.employeeId), ref(people, r.raterId),
                    r.templateId, r.state, r.round, r.rowVersion, r.targetsAcknowledgedAt,
                    visible ? r.finalScore : null));
        }
        out.sort(Comparator.comparing((ReviewSummary s) -> cycles.get(s.cycleId()).startDate).reversed()
                .thenComparing(s -> s.employee().name().toLowerCase()));
        return out;
    }

    ReviewView view(Review r, Set<Role> roles) {
        boolean visible = ReviewAccess.marksVisible(roles, r.state);
        ReviewCycle c = ReviewCycle.findById(r.cycleId);

        Map<UUID, ReviewItem> byField = new HashMap<>();
        ReviewItem.<ReviewItem>list("reviewId", r.id).forEach(i -> byField.put(i.fieldId, i));
        List<ItemView> items = new ArrayList<>();
        if (r.templateId != null) {
            for (KpiField f : KpiField.<KpiField>list("templateId = ?1 order by position", r.templateId)) {
                ReviewItem i = byField.get(f.id);
                if (i == null) continue;
                items.add(new ItemView(f.id, f.name, f.description, f.type, f.unit, f.unitLabel, f.weight, f.direction,
                        i.target,
                        visible ? i.actual : null, visible ? i.rating : null, visible ? i.yesNo : null,
                        visible ? i.score : null, visible ? i.comment : null));
            }
        }

        List<ApprovalStep> steps = visible
                ? ApprovalStep.list("reviewId = ?1 and round = ?2 order by seq", r.id, r.round) : List.of();
        Dispute d = visible ? Dispute.find("reviewId = ?1 and round = ?2", r.id, r.round).firstResult() : null;

        List<UUID> ids = new ArrayList<>(List.of(r.employeeId));
        if (r.raterId != null) ids.add(r.raterId);
        steps.forEach(s -> ids.add(s.approverId));
        if (d != null) {
            ids.add(d.skipLevelId);
            ids.add(d.decidedBy);
        }
        Map<UUID, AppUser> people = people(ids);

        List<ApprovalView> approvals = visible
                ? steps.stream().map(s -> new ApprovalView(s.seq, ref(people, s.approverId), s.decision, s.comment,
                s.decidedAt)).toList()
                : null;
        DisputeView dispute = d == null ? null : new DisputeView(d.reason, d.createdAt, ref(people, d.skipLevelId),
                d.skipLevelComment, d.outcome, d.resolutionComment, ref(people, d.decidedBy), d.decidedAt);

        return new ReviewView(r.id, r.cycleId, c.name, c.status, ref(people, r.employeeId), ref(people, r.raterId),
                r.templateId, r.state, r.round, r.rowVersion, r.targetsAcknowledgedAt,
                visible ? r.ratedAt : null, visible ? r.challengeDeadline : null, r.challengeUsed,
                visible ? r.finalScore : null, items, approvals, dispute, roles);
    }

    private static Map<UUID, AppUser> people(Collection<UUID> ids) {
        Set<UUID> wanted = new HashSet<>(ids);
        wanted.remove(null);
        Map<UUID, AppUser> out = new HashMap<>();
        if (!wanted.isEmpty()) AppUser.<AppUser>list("id in ?1", wanted).forEach(u -> out.put(u.id, u));
        return out;
    }

    private static PersonRef ref(Map<UUID, AppUser> people, UUID id) {
        if (id == null) return null;
        AppUser u = people.get(id);
        return new PersonRef(id, u == null ? null : u.name);
    }

    static ApiException notFound() {
        return ApiException.notFound("REVIEW_NOT_FOUND", "No such review");
    }
}
