package com.kpi365.audit;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

@ApplicationScoped
public class AuditService {

    public static final String ACTOR_USER = "USER";
    public static final String ACTOR_PLATFORM = "PLATFORM";
    public static final String ACTOR_SYSTEM = "SYSTEM";

    @Inject EntityManager em;
    @Inject ObjectMapper json;

    /** Appends one audit row in the caller's transaction. before/after are serialized to jsonb. */
    @Transactional(Transactional.TxType.MANDATORY)
    public void record(UUID companyIdOrNull, String actorType, UUID actorId, String entityType, UUID entityId,
                       String action, Object before, Object after) {
        em.createNativeQuery("""
                        insert into audit_event(company_id, actor_type, actor_id, entity_type, entity_id, action, before_json, after_json)
                        values (:company, :actorType, :actorId, :entityType, :entityId, :action, cast(:before as jsonb), cast(:after as jsonb))
                        """)
                .setParameter("company", companyIdOrNull)
                .setParameter("actorType", actorType)
                .setParameter("actorId", actorId)
                .setParameter("entityType", entityType)
                .setParameter("entityId", entityId)
                .setParameter("action", action)
                .setParameter("before", toJson(before))
                .setParameter("after", toJson(after))
                .executeUpdate();
    }

    private String toJson(Object o) {
        if (o == null) return null;
        return json.writeValueAsString(o);
    }
}
