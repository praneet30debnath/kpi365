package com.kpi365.review;

import com.kpi365.audit.AuditService;
import com.kpi365.common.ApiException;
import com.kpi365.company.Company;
import com.kpi365.kpi.KpiField;
import com.kpi365.kpi.KpiTemplate;
import com.kpi365.kpi.TemplateResolver;
import com.kpi365.review.ReviewDtos.CreateCycleRequest;
import com.kpi365.review.ReviewDtos.CycleOverview;
import com.kpi365.review.ReviewDtos.CycleView;
import com.kpi365.security.CurrentPrincipal;
import com.kpi365.tenancy.TenantScoped;
import com.kpi365.users.AppUser;
import com.kpi365.users.UserStatus;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

import static com.kpi365.review.ReviewSupport.checkRowVersion;
import static com.kpi365.review.ReviewSupport.invalid;

/** Admin management of review cycles (spec §6, §6.3). */
@ApplicationScoped
public class CycleService {

    static final String ENTITY = "REVIEW_CYCLE";

    @Inject CurrentPrincipal principal;
    @Inject AuditService audit;
    @Inject TemplateResolver resolver;

    @Transactional
    @TenantScoped
    public CycleView create(CreateCycleRequest req) {
        ReviewCycle c = new ReviewCycle();
        c.companyId = principal.requireCompanyId();
        c.name = req.name().trim();
        c.startDate = req.startDate();
        c.endDate = req.endDate();
        c.targetLockDate = req.targetLockDate();
        c.ratingDeadline = req.ratingDeadline();
        checkDates(c);
        c.persist();
        record(c, "CYCLE_CREATED", null, CycleView.of(c));
        return CycleView.of(c);
    }

    @Transactional
    @TenantScoped
    public List<CycleView> list() {
        return ReviewCycle.<ReviewCycle>list("companyId = ?1 order by startDate desc, createdAt desc",
                principal.requireCompanyId()).stream().map(CycleView::of).toList();
    }

    @Transactional
    @TenantScoped
    public CycleView get(UUID id) {
        return CycleView.of(require(id));
    }

    /** Draft only. A key present with a value replaces it; rowVersion is required. */
    @Transactional
    @TenantScoped
    public CycleView update(UUID id, Map<String, Object> patch) {
        ReviewCycle c = requireDraft(id);
        checkRowVersion(c.rowVersion, patch);
        CycleView before = CycleView.of(c);
        if (patch.containsKey("name")) c.name = ReviewSupport.requiredText(patch, "name", 120);
        if (patch.containsKey("startDate")) c.startDate = date(patch, "startDate");
        if (patch.containsKey("endDate")) c.endDate = date(patch, "endDate");
        if (patch.containsKey("targetLockDate")) c.targetLockDate = date(patch, "targetLockDate");
        if (patch.containsKey("ratingDeadline")) c.ratingDeadline = date(patch, "ratingDeadline");
        checkDates(c);
        ReviewCycle.flush();
        record(c, "CYCLE_UPDATED", before, CycleView.of(c));
        return CycleView.of(c);
    }

    @Transactional
    @TenantScoped
    public void delete(UUID id) {
        ReviewCycle c = requireDraft(id);
        record(c, "CYCLE_DELETED", CycleView.of(c), null);
        c.delete();
        ReviewCycle.flush();
    }

    /** Copies the company settings and creates a review for every invited or active employee. */
    @Transactional
    @TenantScoped
    public CycleView open(UUID id, Map<String, Object> body) {
        ReviewCycle c = requireDraft(id);
        checkRowVersion(c.rowVersion, body);
        if (ReviewCycle.count("companyId = ?1 and status = ?2", c.companyId, CycleStatus.OPEN) > 0) {
            throw ApiException.conflict("CYCLE_ALREADY_OPEN", "Another cycle is already open; close it first");
        }
        Company company = Company.findById(c.companyId);
        c.approvalLevels = company.approvalLevels;
        c.challengeWindowDays = company.challengeWindowDays;
        c.status = CycleStatus.OPEN;
        c.openedAt = Instant.now();
        ReviewCycle.flush(); // the one-open-cycle index decides a race here

        ReviewFactory factory = newFactory();
        List<AppUser> people = AppUser.list("companyId = ?1 and status in ?2", c.companyId,
                List.of(UserStatus.INVITED, UserStatus.ACTIVE));
        for (AppUser u : people) factory.create(c, u);
        record(c, "CYCLE_OPENED", Map.of("status", CycleStatus.DRAFT),
                Map.of("status", CycleStatus.OPEN, "reviews", people.size()));
        ReviewCycle.flush();
        return CycleView.of(c);
    }

    @Transactional
    @TenantScoped
    public CycleView close(UUID id, Map<String, Object> body) {
        ReviewCycle c = requireForUpdate(id);
        checkRowVersion(c.rowVersion, body);
        requireOpen(c);
        List<UUID> pending = Review.getEntityManager().createQuery("""
                        select r.id from Review r where r.cycleId = :c and r.companyId = :co
                        and r.state not in (com.kpi365.review.ReviewState.FINAL, com.kpi365.review.ReviewState.CANCELLED)
                        """, UUID.class)
                .setParameter("c", c.id).setParameter("co", c.companyId).getResultList();
        if (!pending.isEmpty()) {
            throw new ApiException(409, "REVIEWS_NOT_FINAL", "Every review must be final before the cycle can close",
                    pending.stream().<Object>map(r -> Map.of("reviewId", r.toString())).toList());
        }
        c.status = CycleStatus.CLOSED;
        c.closedAt = Instant.now();
        ReviewCycle.flush();
        record(c, "CYCLE_CLOSED", Map.of("status", CycleStatus.OPEN), Map.of("status", CycleStatus.CLOSED));
        return CycleView.of(c);
    }

    @Transactional
    @TenantScoped
    public CycleOverview overview(UUID id) {
        ReviewCycle c = require(id);
        List<Review> reviews = Review.list("cycleId = ?1 and companyId = ?2", c.id, c.companyId);
        Map<ReviewState, Long> counts = new EnumMap<>(ReviewState.class);
        long needsRater = 0, needsTemplate = 0, overdue = 0;
        boolean pastDeadline = c.status == CycleStatus.OPEN && ReviewSupport.today().isAfter(c.ratingDeadline);
        for (Review r : reviews) {
            counts.merge(r.state, 1L, Long::sum);
            if (r.state == ReviewState.CANCELLED) continue;
            if (r.raterId == null) needsRater++;
            if (r.templateId == null) needsTemplate++;
            if (pastDeadline && r.state == ReviewState.DRAFT) overdue++;
        }
        return new CycleOverview(counts, needsRater, needsTemplate, overdue);
    }

    // --- building reviews ---

    /** Loads the company's users and published templates once, then builds reviews like the cycle-open does. */
    ReviewFactory newFactory() {
        UUID cid = principal.requireCompanyId();
        Map<UUID, AppUser> users = new HashMap<>();
        AppUser.<AppUser>list("companyId = ?1", cid).forEach(u -> users.put(u.id, u));
        return new ReviewFactory(users, resolver.publishedByKey());
    }

    static final class ReviewFactory {
        private final Map<UUID, AppUser> users;
        private final Map<String, KpiTemplate> templates;
        private final Map<UUID, List<KpiField>> fields = new HashMap<>();

        ReviewFactory(Map<UUID, AppUser> users, Map<String, KpiTemplate> templates) {
            this.users = users;
            this.templates = templates;
        }

        /** Rater = the employee's manager unless deactivated; template = the matching published one; one item per field. */
        Review create(ReviewCycle c, AppUser employee) {
            Review r = new Review();
            r.companyId = c.companyId;
            r.cycleId = c.id;
            r.employeeId = employee.id;
            AppUser manager = employee.managerId == null ? null : users.get(employee.managerId);
            r.raterId = manager == null || manager.status == UserStatus.DEACTIVATED ? null : manager.id;
            r.templateId = TemplateResolver.idOf(TemplateResolver.pick(templates, employee.roleTitle, employee.department));
            r.persist();
            if (r.templateId != null) addItems(r, r.templateId);
            return r;
        }

        void addItems(Review r, UUID templateId) {
            for (KpiField f : fields.computeIfAbsent(templateId,
                    t -> KpiField.list("templateId = ?1 order by position", t))) {
                ReviewItem item = new ReviewItem();
                item.companyId = r.companyId;
                item.reviewId = r.id;
                item.fieldId = f.id;
                item.persist();
            }
        }
    }

    // --- lookups and checks ---

    ReviewCycle require(UUID id) {
        ReviewCycle c = ReviewCycle.find("id = ?1 and companyId = ?2", id, principal.requireCompanyId()).firstResult();
        if (c == null) throw ApiException.notFound("CYCLE_NOT_FOUND", "No such cycle in this company");
        return c;
    }

    ReviewCycle requireForUpdate(UUID id) {
        ReviewCycle c = ReviewCycle.<ReviewCycle>find("id = ?1 and companyId = ?2", id, principal.requireCompanyId())
                .withLock(LockModeType.PESSIMISTIC_WRITE).firstResult();
        if (c == null) throw ApiException.notFound("CYCLE_NOT_FOUND", "No such cycle in this company");
        return c;
    }

    private ReviewCycle requireDraft(UUID id) {
        ReviewCycle c = requireForUpdate(id);
        if (c.status != CycleStatus.DRAFT) {
            throw ApiException.conflict("CYCLE_NOT_DRAFT", "Only a draft cycle can be changed");
        }
        return c;
    }

    static void requireOpen(ReviewCycle c) {
        if (c.status != CycleStatus.OPEN) throw ApiException.conflict("CYCLE_NOT_OPEN", "This cycle is not open");
    }

    private static void checkDates(ReviewCycle c) {
        List<Object> problems = new ArrayList<>();
        if (c.startDate.isAfter(c.endDate)) problems.add("startDate must be on or before endDate");
        if (outside(c, c.targetLockDate)) problems.add("targetLockDate must be within the cycle");
        if (outside(c, c.ratingDeadline)) problems.add("ratingDeadline must be within the cycle");
        if (!problems.isEmpty()) throw new ApiException(400, "INVALID_DATES", "The cycle dates don't fit together", problems);
    }

    private static boolean outside(ReviewCycle c, LocalDate d) {
        return d.isBefore(c.startDate) || d.isAfter(c.endDate);
    }

    private static LocalDate date(Map<String, Object> body, String key) {
        try {
            return LocalDate.parse((String) body.get(key));
        } catch (RuntimeException e) {
            throw invalid(key, "must be a date like 2027-03-31");
        }
    }

    private void record(ReviewCycle c, String action, Object before, Object after) {
        audit.record(c.companyId, AuditService.ACTOR_USER, principal.requireUserId(), ENTITY, c.id, action, before, after);
    }
}
