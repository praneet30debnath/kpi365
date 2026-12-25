package com.kpi365.review;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** One approver's step in one approval round of a review. */
@Entity
@Table(name = "approval_step")
public class ApprovalStep extends PanacheEntityBase {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    public UUID companyId;

    @Column(name = "review_id", nullable = false, updatable = false)
    public UUID reviewId;

    @Column(nullable = false, updatable = false)
    public int round;

    @Column(nullable = false, updatable = false)
    public int seq;

    @Column(name = "approver_id", nullable = false)
    public UUID approverId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    public Decision decision = Decision.PENDING;

    public String comment;

    @Column(name = "decided_at")
    public Instant decidedAt;
}
