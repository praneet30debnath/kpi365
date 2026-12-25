package com.kpi365.review;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.util.UUID;

/** The mark for one KPI field of one review. */
@Entity
@Table(name = "review_item")
public class ReviewItem extends PanacheEntityBase {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    public UUID companyId;

    @Column(name = "review_id", nullable = false, updatable = false)
    public UUID reviewId;

    @Column(name = "field_id", nullable = false, updatable = false)
    public UUID fieldId;

    public BigDecimal target;
    public BigDecimal actual;
    public Integer rating;

    @Column(name = "yes_no")
    public Boolean yesNo;

    /** 1–5, computed on the server once the mark is complete. */
    public Integer score;

    public String comment;

    public boolean hasMark() {
        return actual != null || rating != null || yesNo != null;
    }
}
