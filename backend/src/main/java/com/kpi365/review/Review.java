package com.kpi365.review;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One employee's review in one cycle. */
@Entity
@Table(name = "review")
public class Review extends PanacheEntityBase {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    public UUID companyId;

    @Column(name = "cycle_id", nullable = false, updatable = false)
    public UUID cycleId;

    @Column(name = "employee_id", nullable = false, updatable = false)
    public UUID employeeId;

    @Column(name = "rater_id")
    public UUID raterId;

    /** A published (immutable) template version: the review's snapshot of its fields. */
    @Column(name = "template_id")
    public UUID templateId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    public ReviewState state = ReviewState.DRAFT;

    /** Approval/challenge round; goes up on send back and reopen. */
    @Column(nullable = false)
    public int round = 1;

    @Column(name = "targets_acknowledged_at")
    public Instant targetsAcknowledgedAt;

    @Column(name = "rated_at")
    public Instant ratedAt;

    @Column(name = "challenge_deadline")
    public Instant challengeDeadline;

    @Column(name = "finalized_at")
    public Instant finalizedAt;

    @Column(name = "challenge_used", nullable = false)
    public boolean challengeUsed;

    @Column(name = "final_score")
    public BigDecimal finalScore;

    @Column(name = "last_reminder_on")
    public LocalDate lastReminderOn;

    @Version
    @Column(name = "row_version", nullable = false)
    public int rowVersion;
}
