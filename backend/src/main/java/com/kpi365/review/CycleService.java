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
    static final int RATING_GRACE_DAYS = 60;

    @Inject CurrentPrincipal principal;
    @Inject AuditService audit;
    @Inject TemplateResolver resolver;
    @Inject ReviewReader reader;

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
        Set<UUID> inactive = inactiveUsers(c.companyId);
        for (Review r : reviews) {
            counts.merge(r.state, 1L, Long::sum);
            if (r.state == ReviewState.CANCELLED) continue;
            if (needsRater(r, inactive)) needsRater++;
            if (r.templateId == null) needsTemplate++;
            if (pastDeadline && r.state == ReviewState.DRAFT) overdue++;
        }
        return new CycleOverview(counts, needsRater, needsTemplate, overdue);
    }

    /** No rater, or a rater who has left. Only matters until the review is submitted. */
    static boolean needsRater(Review r, Set<UUID> inactiveUsers) {
        return r.state == ReviewState.DRAFT && (r.raterId == null || inactiveUsers.contains(r.raterId));
    }

    static Set<UUID> inactiveUsers(UUID companyId) {
        return new HashSet<>(Review.getEntityManager().createQuery(
                        "select u.id from AppUser u where u.companyId = :c and u.status = :s", UUID.class)
                .setParameter("c", companyId).setParameter("s", UserStatus.DEACTIVATED).getResultList());
    }

    // --- fixing individual reviews while the cycle is open (spec §6.3) ---

    @Transactional
    @TenantScoped
    public ReviewDtos.ReviewView assignRater(UUID reviewId, Map<String, Object> body) {
        Review r = requireFixable(reviewId, body, true);
        UUID raterId = uuid(body, "raterId");
        AppUser rater = raterId == null ? null
                : AppUser.find("id = ?1 and companyId = ?2", raterId, r.companyId).firstResult();
        if (rater == null || rater.status == UserStatus.DEACTIVATED || rater.id.equals(r.employeeId)) {
            throw ApiException.badRequest("INVALID_RATER", "The rater must be an active colleague other than the employee");
        }
        UUID before = r.raterId;
        r.raterId = rater.id;
        recordReview(r, "RATER_ASSIGNED", mapOf("raterId", before), mapOf("raterId", r.raterId));
        Review.flush();
        return reader.viewFor(r);
    }

    @Transactional
    @TenantScoped
    public ReviewDtos.ReviewView assignTemplate(UUID reviewId, Map<String, Object> body) {
        Review r = requireFixable(reviewId, body, true);
        UUID templateId = uuid(body, "templateId");
        KpiTemplate t = templateId == null ? null
                : KpiTemplate.find("id = ?1 and companyId = ?2", templateId, r.companyId).firstResult();
        if (t == null || t.status != com.kpi365.kpi.TemplateStatus.PUBLISHED) {
            throw ApiException.badRequest("TEMPLATE_NOT_PUBLISHED", "Pick a published template");
        }
        List<ReviewItem> items = ReviewItem.list("reviewId", r.id);
        if (items.stream().anyMatch(ReviewItem::hasMark)) {
            throw ApiException.conflict("MARKS_ENTERED", "Marks were already entered for this review; clear them first");
        }
        UUID before = r.templateId;
        ReviewItem.delete("reviewId", r.id);
        r.templateId = t.id;
        newFactory().addItems(r, t.id);
        recordReview(r, "TEMPLATE_ASSIGNED", mapOf("templateId", before), mapOf("templateId", r.templateId));
        Review.flush();
        return reader.viewFor(r);
    }

    /** A review for someone who joined after the cycle opened, built exactly as at open. */
    @Transactional
    @TenantScoped
    public ReviewDtos.ReviewView addReview(UUID cycleId, Map<String, Object> body) {
        ReviewCycle c = requireForUpdate(cycleId);
        requireOpen(c);
        UUID employeeId = uuid(body, "employeeId");
        AppUser employee = employeeId == null ? null
                : AppUser.find("id = ?1 and companyId = ?2", employeeId, c.companyId).firstResult();
        if (employee == null || employee.status == UserStatus.DEACTIVATED) {
            throw ApiException.badRequest("INVALID_EMPLOYEE", "No such active employee in this company");
        }
        if (employee.id.equals(principal.requireUserId())) {
            throw ApiException.forbidden("OWN_REVIEW", "You cannot manage your own review");
        }
        if (Review.count("cycleId = ?1 and employeeId = ?2", c.id, employee.id) > 0) {
            throw ApiException.conflict("REVIEW_EXISTS", "This employee already has a review in this cycle");
        }
        Review r = newFactory().create(c, employee);
        recordReview(r, "REVIEW_ADDED", null, mapOf("employeeId", employee.id));
        Review.flush();
        return reader.viewFor(r);
    }

    /** Takes the employee out of the cycle; the review stays, CANCELLED, for the record. */
    @Transactional
    @TenantScoped
    public ReviewDtos.ReviewView exclude(UUID reviewId, Map<String, Object> body) {
        Review r = requireFixable(reviewId, body, false);
        String reason = ReviewSupport.requiredText(body, "reason", 2000);
        ReviewState before = r.state;
        r.state = Workflow.next(r.state, Workflow.Action.CANCEL);
        recordReview(r, "REVIEW_EXCLUDED", mapOf("state", before), Map.of("state", r.state, "reason", reason));
        Review.flush();
        return reader.viewFor(r);
    }

    /** Locked review of an open cycle that is not the caller's own; DRAFT when {@code draftOnly}. */
    private Review requireFixable(UUID reviewId, Map<String, Object> body, boolean draftOnly) {
        Review r = ReviewSupport.lockReview(reviewId, principal.requireCompanyId());
        if (r.employeeId.equals(principal.requireUserId())) {
            throw ApiException.forbidden("OWN_REVIEW", "You cannot manage your own review");
        }
        checkRowVersion(r.rowVersion, body);
        requireOpen(ReviewSupport.cycleOf(r));
        if (draftOnly && r.state != ReviewState.DRAFT) {
            throw ApiException.conflict("INVALID_TRANSITION", "This can only be changed before the review is submitted");
        }
        return r;
    }

    private static UUID uuid(Map<String, Object> body, String key) {
        try {
            return body != null && body.get(key) instanceof String s ? UUID.fromString(s) : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Map<String, Object> mapOf(String k, Object v) {
        Map<String, Object> m = new HashMap<>();
        m.put(k, v);
        return m;
    }

    private void recordReview(Review r, String action, Object before, Object after) {
        audit.record(r.companyId, AuditService.ACTOR_USER, principal.requireUserId(), "REVIEW", r.id, action, before, after);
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
        if (outside(c, c.targetLockDate)) problems.add("Targets must lock within the review period");
        // the period is rated after it ends, so the deadline may run past the end, within a limit
        if (c.ratingDeadline.isBefore(c.startDate)) problems.add("Ratings can't be due before the period starts");
        if (c.ratingDeadline.isAfter(c.endDate.plusDays(RATING_GRACE_DAYS))) {
            problems.add("Ratings must be due within " + RATING_GRACE_DAYS + " days after the period ends");
        }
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
