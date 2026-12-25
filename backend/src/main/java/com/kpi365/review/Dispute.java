package com.kpi365.review;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** An employee's challenge of a rating, and how it was resolved. One per review round. */
@Entity
@Table(name = "dispute")
public class Dispute extends PanacheEntityBase {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    public UUID companyId;

    @Column(name = "review_id", nullable = false, updatable = false)
    public UUID reviewId;

    @Column(nullable = false, updatable = false)
    public int round;

    @Column(nullable = false)
    public String reason;

    @Column(name = "skip_level_id")
    public UUID skipLevelId;

    @Column(name = "skip_level_comment")
    public String skipLevelComment;

    @Column(name = "decided_by")
    public UUID decidedBy;

    @Enumerated(EnumType.STRING)
    public DisputeOutcome outcome;

    @Column(name = "resolution_comment")
    public String resolutionComment;

    @Column(name = "created_at", nullable = false, updatable = false)
    public Instant createdAt = Instant.now();

    @Column(name = "decided_at")
    public Instant decidedAt;
}
