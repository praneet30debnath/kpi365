package com.kpi365.users;

import com.kpi365.audit.AuditService;
import com.kpi365.auth.InviteService;
import com.kpi365.common.ApiException;
import com.kpi365.common.Emails;
import com.kpi365.security.CurrentPrincipal;
import com.kpi365.tenancy.TenantScoped;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * All-or-nothing employee import. Every row is validated first; if any row has an error, nothing is written
 * and every error is reported with its row number (header = row 1).
 */
@ApplicationScoped
public class UserCsvImporter {

    public static final int MAX_ROWS = 2000;
    static final List<String> REQUIRED = List.of("name", "email");

    @Inject CurrentPrincipal principal;
    @Inject EmailRegistry emails;
    @Inject InviteService invites;
    @Inject AuditService audit;

    record Row(int number, String name, String email, String roleTitle, String department,
               String managerEmail, boolean isAdmin) {}

    @Transactional
    @TenantScoped
    public int importCsv(byte[] body) {
        List<CSVRecord> records = parse(body);
        List<Map<String, Object>> errors = new ArrayList<>();
        List<Row> rows = validateRows(records, errors);
        if (rows.size() > MAX_ROWS) {
            throw new ApiException(422, "CSV_TOO_LARGE", "A file can have at most " + MAX_ROWS + " people");
        }
        Map<String, AppUser> existingManagers = checkEmailsAndManagers(rows, errors);
        checkCycles(rows, errors);
        if (!errors.isEmpty()) {
            errors.sort(Comparator.comparingInt(e -> (Integer) e.get("row")));
            throw new ApiException(422, "CSV_INVALID", "The file has " + errors.size() + " problem(s); nothing was imported",
                    new ArrayList<>(errors));
        }
        return write(rows, existingManagers);
    }

    private static List<CSVRecord> parse(byte[] body) {
        String text = body == null ? "" : new String(body, StandardCharsets.UTF_8);
        if (text.startsWith("﻿")) text = text.substring(1);
        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setHeader().setSkipHeaderRecord(true)
                .setIgnoreHeaderCase(true).setIgnoreEmptyLines(true).setTrim(true)
                .setAllowMissingColumnNames(true)
                .build();
        try (CSVParser parser = CSVParser.parse(new StringReader(text), format)) {
            Set<String> header = new HashSet<>();
            parser.getHeaderNames().forEach(h -> header.add(h.trim().toLowerCase(Locale.ROOT)));
            List<String> missing = REQUIRED.stream().filter(c -> !header.contains(c)).toList();
            if (!missing.isEmpty()) {
                throw new ApiException(422, "CSV_HEADER", "Missing required column(s): " + String.join(", ", missing)
                        + ". Expected: name, email, role_title, department, manager_email, is_admin");
            }
            return parser.getRecords();
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            throw new ApiException(422, "CSV_HEADER", "Could not read the file as CSV: " + e.getMessage());
        }
    }

    private static List<Row> validateRows(List<CSVRecord> records, List<Map<String, Object>> errors) {
        List<Row> rows = new ArrayList<>();
        for (CSVRecord r : records) {
            if (allBlank(r)) continue;
            int number = (int) r.getRecordNumber() + 1;
            String name = get(r, "name");
            String email = Emails.normalize(get(r, "email"));
            if (name == null) errors.add(error(number, "name", "name is required"));
            if (email == null || !Emails.looksValid(email)) errors.add(error(number, "email", "email is missing or not valid"));
            Boolean admin = parseBool(get(r, "is_admin"));
            if (admin == null) errors.add(error(number, "is_admin", "is_admin must be yes/no, true/false or 1/0"));
            rows.add(new Row(number, name, email, get(r, "role_title"), get(r, "department"),
                    Emails.normalize(get(r, "manager_email")), Boolean.TRUE.equals(admin)));
        }
        return rows;
    }

    /** Duplicate/used emails and unknown managers. Returns existing managers by email for the write step. */
    private Map<String, AppUser> checkEmailsAndManagers(List<Row> rows, List<Map<String, Object>> errors) {
        Map<String, Row> byEmail = new HashMap<>();
        for (Row row : rows) {
            if (row.email() == null || !Emails.looksValid(row.email())) continue;
            if (byEmail.putIfAbsent(row.email(), row) != null) {
                errors.add(error(row.number(), "email", "duplicate email (also on row " + byEmail.get(row.email()).number() + ")"));
            }
        }
        Set<String> taken = emails.inUse(byEmail.keySet());
        for (Row row : rows) {
            if (row.email() != null && taken.contains(row.email()) && byEmail.get(row.email()) == row) {
                errors.add(error(row.number(), "email", "this email is already in use"));
            }
        }

        Map<String, AppUser> existing = new HashMap<>();
        for (Row row : rows) {
            String m = row.managerEmail();
            if (m == null) continue;
            if (m.equals(row.email())) {
                errors.add(error(row.number(), "manager_email", "a person cannot be their own manager"));
            } else if (!byEmail.containsKey(m) && !existing.containsKey(m)) {
                AppUser manager = AppUser.find("email = ?1 and companyId = ?2", m, principal.requireCompanyId())
                        .firstResult(); // and RLS
                if (manager == null || manager.status == UserStatus.DEACTIVATED) {
                    errors.add(error(row.number(), "manager_email", "manager " + m + " is not in this company or the file"));
                } else {
                    existing.put(m, manager);
                }
            }
        }
        return existing;
    }

    /** Existing users never report to new rows, so a loop can only form among the file's rows. */
    private static void checkCycles(List<Row> rows, List<Map<String, Object>> errors) {
        Map<String, String> managerOf = new HashMap<>();
        for (Row row : rows) {
            if (row.email() != null && row.managerEmail() != null && !row.managerEmail().equals(row.email())) {
                managerOf.putIfAbsent(row.email(), row.managerEmail());
            }
        }
        for (Row row : rows) {
            if (row.email() == null) continue;
            Set<String> seen = new HashSet<>();
            String cursor = managerOf.get(row.email());
            while (cursor != null && seen.add(cursor)) {
                if (cursor.equals(row.email())) {
                    errors.add(error(row.number(), "manager_email", "reporting line loops back to this person"));
                    break;
                }
                cursor = managerOf.get(cursor);
            }
        }
    }

    private int write(List<Row> rows, Map<String, AppUser> existingManagers) {
        UUID companyId = principal.requireCompanyId();
        Map<String, AppUser> created = new LinkedHashMap<>();
        for (Row row : rows) {
            AppUser u = new AppUser();
            u.companyId = companyId;
            u.email = row.email();
            u.name = row.name();
            u.roleTitle = row.roleTitle();
            u.department = row.department();
            u.isAdmin = row.isAdmin();
            u.status = UserStatus.INVITED;
            u.persist();
            created.put(u.email, u);
        }
        AppUser.flush(); // surface a unique-index collision here, as 409, not at commit
        for (Row row : rows) {
            if (row.managerEmail() == null) continue;
            AppUser manager = created.containsKey(row.managerEmail())
                    ? created.get(row.managerEmail()) : existingManagers.get(row.managerEmail());
            created.get(row.email()).managerId = manager.id;
        }
        created.values().forEach(invites::sendInvite);
        audit.record(companyId, AuditService.ACTOR_USER, principal.requireUserId(), "COMPANY", companyId,
                "USERS_IMPORTED", null, Map.of("count", created.size(), "emails", List.copyOf(created.keySet())));
        return created.size();
    }

    private static String get(CSVRecord r, String column) {
        if (!r.isMapped(column) || !r.isSet(column)) return null;
        String v = r.get(column);
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static boolean allBlank(CSVRecord r) {
        for (String v : r) if (v != null && !v.isBlank()) return false;
        return true;
    }

    /** null means "not a recognised value". */
    static Boolean parseBool(String v) {
        if (v == null) return false;
        return switch (v.toLowerCase(Locale.ROOT)) {
            case "true", "yes", "y", "1" -> true;
            case "false", "no", "n", "0" -> false;
            default -> null;
        };
    }

    private static Map<String, Object> error(int row, String column, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("row", row);
        m.put("column", column);
        m.put("message", message);
        return m;
    }
}
