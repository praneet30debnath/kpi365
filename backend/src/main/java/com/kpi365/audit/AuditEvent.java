package com.kpi365.audit;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/** Append-only history of state changes. Written through AuditService; read-only as an entity. */
@Entity
@Immutable
@Table(name = "audit_event")
public class AuditEvent extends PanacheEntityBase {

    @Id
    public UUID id;

    @Column(name = "company_id")
    public UUID companyId;

    @Column(name = "actor_type")
    public String actorType;

    @Column(name = "actor_id")
    public UUID actorId;

    @Column(name = "entity_type")
    public String entityType;

    @Column(name = "entity_id")
    public UUID entityId;

    public String action;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "before_json")
    public String beforeJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "after_json")
    public String afterJson;

    @Column(name = "created_at")
    public Instant createdAt;
}
