package com.kpi365.review;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "review_cycle")
public class ReviewCycle extends PanacheEntityBase {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    public UUID companyId;

    @Column(nullable = false)
    public String name;

    @Column(name = "start_date", nullable = false)
    public LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    public LocalDate endDate;

    @Column(name = "target_lock_date", nullable = false)
    public LocalDate targetLockDate;

    @Column(name = "rating_deadline", nullable = false)
    public LocalDate ratingDeadline;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    public CycleStatus status = CycleStatus.DRAFT;

    /** Copied from the company when the cycle opens. */
    @Column(name = "approval_levels")
    public Integer approvalLevels;

    @Column(name = "challenge_window_days")
    public Integer challengeWindowDays;

    @Column(name = "opened_at")
    public Instant openedAt;

    @Column(name = "closed_at")
    public Instant closedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    public Instant createdAt = Instant.now();

    @Version
    @Column(name = "row_version", nullable = false)
    public int rowVersion;
}
