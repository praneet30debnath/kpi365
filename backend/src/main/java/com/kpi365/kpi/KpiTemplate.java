package com.kpi365.kpi;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

@Entity
@Table(name = "kpi_template")
public class KpiTemplate extends PanacheEntityBase {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    public UUID companyId;

    /** All versions of one template share a family id. */
    @Column(name = "family_id", nullable = false, updatable = false)
    public UUID familyId;

    @Column(name = "version_no", nullable = false, updatable = false)
    public int versionNo = 1;

    @Column(nullable = false)
    public String name;

    @Column(name = "role_title")
    public String roleTitle;

    public String department;

    @Column(name = "match_key", nullable = false)
    public String matchKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    public TemplateStatus status = TemplateStatus.DRAFT;

    @Column(name = "published_at")
    public Instant publishedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    public Instant createdAt;

    @Version
    @Column(name = "row_version")
    public int rowVersion;

    @PrePersist
    void onCreate() {
        if (createdAt == null) createdAt = Instant.now();
        refreshMatchKey();
    }

    @PreUpdate
    void onUpdate() {
        refreshMatchKey();
    }

    public void refreshMatchKey() {
        matchKey = matchKey(roleTitle, department);
    }

    /** Case- and space-insensitive key used to match employees and to stop two published templates clashing. */
    public static String matchKey(String roleTitle, String department) {
        return norm(roleTitle) + "|" + norm(department);
    }

    private static String norm(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }
}
