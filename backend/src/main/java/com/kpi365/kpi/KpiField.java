package com.kpi365.kpi;

import com.kpi365.kpi.scoring.Bands;
import com.kpi365.kpi.scoring.FieldDef;
import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "kpi_field")
public class KpiField extends PanacheEntityBase {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    public UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    public UUID companyId;

    @Column(name = "template_id", nullable = false, updatable = false)
    public UUID templateId;

    @Column(nullable = false)
    public int position;

    @Column(nullable = false)
    public String name;

    public String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    public FieldType type;

    @Enumerated(EnumType.STRING)
    public Unit unit;

    @Column(name = "unit_label")
    public String unitLabel;

    @Column(nullable = false)
    public int weight;

    @Enumerated(EnumType.STRING)
    public Direction direction;

    public BigDecimal band5;
    public BigDecimal band4;
    public BigDecimal band3;
    public BigDecimal band2;

    /** What the scoring engine needs; Plan 3 uses this to score real reviews. */
    public FieldDef toDef() {
        return new FieldDef(id, type, weight, direction, bands());
    }

    public Bands bands() {
        return band5 == null ? null : new Bands(band5, band4, band3, band2);
    }

    public void setBands(Bands b) {
        band5 = b == null ? null : b.min5();
        band4 = b == null ? null : b.min4();
        band3 = b == null ? null : b.min3();
        band2 = b == null ? null : b.min2();
    }
}
