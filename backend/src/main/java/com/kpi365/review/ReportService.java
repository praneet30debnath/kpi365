package com.kpi365.review;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.kpi365.common.ApiException;
import com.kpi365.kpi.KpiField;
import com.kpi365.review.ReviewDtos.PersonRef;
import com.kpi365.security.CurrentPrincipal;
import com.kpi365.tenancy.TenantScoped;
import com.kpi365.users.AppUser;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;

import java.io.IOException;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.util.*;

/** Per-cycle scores for Admins, and a team export for managers (spec §8 reports). */
@ApplicationScoped
public class ReportService {

    public record EmployeeRef(UUID id, String name, String email) {}

    public record ItemScore(String field, Integer score) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ReportRow(EmployeeRef employee, String roleTitle, String department, PersonRef rater,
                            ReviewState state, BigDecimal finalScore, List<ItemScore> items) {}

    static final List<String> BASE_COLUMNS =
            List.of("employee_name", "employee_email", "role_title", "department", "rater", "state", "final_score");

    @Inject CurrentPrincipal principal;
    @Inject ReviewAccess access;

    /** Every review of the cycle except the viewer's own (spec §6.1). Admins see all scores. */
    @Transactional
    @TenantScoped
    public List<ReportRow> report(UUID cycleId) {
        ReviewCycle c = requireCycle(cycleId);
        List<Review> reviews = Review.list("companyId = ?1 and cycleId = ?2 and employeeId <> ?3",
                c.companyId, c.id, principal.requireUserId());
        return rows(reviews, r -> true);
    }

    @Transactional
    @TenantScoped
    public String reportCsv(UUID cycleId) {
        return toCsv(report(cycleId));
    }

    /** The caller's whole subtree in a cycle (default: the open one), with scores only where they may see them. */
    @Transactional
    @TenantScoped
    public String teamCsv(UUID cycleId) {
        UUID cid = principal.requireCompanyId();
        UUID me = principal.requireUserId();
        UUID cycle = cycleId;
        if (cycle == null) {
            ReviewCycle open = ReviewCycle.find("companyId = ?1 and status = ?2", cid, CycleStatus.OPEN).firstResult();
            cycle = open == null ? null : open.id;
        } else {
            cycle = requireCycle(cycle).id;
        }
        Set<UUID> subtree = access.subtreeOf(me, cid);
        List<Review> reviews = cycle == null || subtree.isEmpty() ? List.of()
                : Review.list("companyId = ?1 and cycleId = ?2 and employeeId in ?3", cid, cycle, subtree);
        boolean admin = principal.isAdmin();
        return toCsv(rows(reviews, r -> ReviewAccess.marksVisible(access.rolesOf(r, me, admin), r.state)));
    }

    // --- building ---

    private List<ReportRow> rows(List<Review> reviews, java.util.function.Predicate<Review> scoresVisible) {
        Set<UUID> ids = new HashSet<>();
        reviews.forEach(r -> { ids.add(r.employeeId); if (r.raterId != null) ids.add(r.raterId); });
        Map<UUID, AppUser> people = new HashMap<>();
        if (!ids.isEmpty()) AppUser.<AppUser>list("id in ?1", ids).forEach(u -> people.put(u.id, u));
        Map<UUID, List<KpiField>> fieldsByTemplate = new HashMap<>();

        List<ReportRow> out = new ArrayList<>();
        for (Review r : reviews) {
            AppUser e = people.get(r.employeeId);
            AppUser rater = r.raterId == null ? null : people.get(r.raterId);
            boolean visible = scoresVisible.test(r);
            List<ItemScore> items = new ArrayList<>();
            if (r.templateId != null) {
                Map<UUID, ReviewItem> byField = TargetService.itemsByField(r);
                for (KpiField f : fieldsByTemplate.computeIfAbsent(r.templateId,
                        t -> KpiField.list("templateId = ?1 order by position", t))) {
                    ReviewItem i = byField.get(f.id);
                    items.add(new ItemScore(f.name, visible && i != null ? i.score : null));
                }
            }
            out.add(new ReportRow(new EmployeeRef(e.id, e.name, e.email), e.roleTitle, e.department,
                    rater == null ? null : new PersonRef(rater.id, rater.name), r.state,
                    visible ? r.finalScore : null, items));
        }
        out.sort(Comparator.comparing((ReportRow row) -> row.employee().name().toLowerCase(Locale.ROOT))
                .thenComparing(row -> row.employee().email()));
        return out;
    }

    static String toCsv(List<ReportRow> rows) {
        LinkedHashSet<String> fieldColumns = new LinkedHashSet<>();
        rows.forEach(r -> r.items().forEach(i -> fieldColumns.add(i.field())));
        List<String> header = new ArrayList<>(BASE_COLUMNS);
        header.addAll(fieldColumns);
        StringWriter out = new StringWriter();
        try (CSVPrinter p = new CSVPrinter(out, CSVFormat.DEFAULT.builder().setRecordSeparator("\n").build())) {
            p.printRecord(header.stream().map(ReportService::cell).toList());
            for (ReportRow r : rows) {
                List<String> line = new ArrayList<>(List.of(
                        cell(r.employee().name()), cell(r.employee().email()), cell(r.roleTitle()), cell(r.department()),
                        cell(r.rater() == null ? null : r.rater().name()), r.state().name(),
                        r.finalScore() == null ? "" : r.finalScore().toPlainString()));
                Map<String, Integer> scores = new HashMap<>();
                r.items().forEach(i -> scores.put(i.field(), i.score()));
                for (String col : fieldColumns) {
                    Integer s = scores.get(col);
                    line.add(s == null ? "" : s.toString());
                }
                p.printRecord(line);
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toString();
    }

    /** Text that a spreadsheet would run as a formula gets a leading apostrophe. */
    static String cell(String v) {
        if (v == null) return "";
        return !v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0 ? "'" + v : v;
    }

    private ReviewCycle requireCycle(UUID id) {
        ReviewCycle c = ReviewCycle.find("id = ?1 and companyId = ?2", id, principal.requireCompanyId()).firstResult();
        if (c == null) throw ApiException.notFound("CYCLE_NOT_FOUND", "No such cycle in this company");
        return c;
    }
}
