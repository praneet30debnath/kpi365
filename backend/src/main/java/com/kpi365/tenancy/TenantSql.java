package com.kpi365.tenancy;

import com.kpi365.common.ApiException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Status;
import jakarta.transaction.SystemException;
import jakarta.transaction.TransactionManager;

import java.util.List;
import java.util.UUID;

/**
 * Sets the transaction-local Postgres settings that the RLS policies read, and refuses to mix scopes:
 * a tenant transaction can never be widened to system scope (or the reverse) by a nested call.
 */
@ApplicationScoped
public class TenantSql {

    @Inject EntityManager em;
    @Inject TransactionManager tm;

    /**
     * Scopes the transaction to {@code companyId} and re-checks the caller against the database, so a still-valid
     * access token stops working as soon as the company is suspended, the user deactivated, or admin removed.
     */
    public void applyTenant(UUID companyId, UUID userId, boolean tokenSaysAdmin) {
        requireTransaction();
        if (isBypassOn()) {
            throw new IllegalStateException("A tenant-scoped call joined a system-scoped transaction");
        }
        String current = currentCompany();
        if (current != null && !current.equals(companyId.toString())) {
            throw new IllegalStateException("Transaction is already scoped to a different company");
        }
        if (current == null) {
            em.createNativeQuery("select set_config('app.company_id', :cid, true)")
                    .setParameter("cid", companyId.toString())
                    .getSingleResult();
        }
        verifyCaller(companyId, userId, tokenSaysAdmin);
    }

    public void applyBypass() {
        requireTransaction();
        if (currentCompany() != null) {
            throw new IllegalStateException("A system-scoped call joined a tenant-scoped transaction");
        }
        em.createNativeQuery("select set_config('app.bypass_rls', 'on', true)").getSingleResult();
    }

    private void verifyCaller(UUID companyId, UUID userId, boolean tokenSaysAdmin) {
        if (userId == null) throw new ApiException(401, "UNAUTHENTICATED", "Not signed in");
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("""
                        select c.status, u.status, u.is_admin
                        from app_user u join company c on c.id = u.company_id
                        where u.id = :uid and u.company_id = :cid
                        """)
                .setParameter("uid", userId)
                .setParameter("cid", companyId)
                .getResultList();
        if (rows.isEmpty()) throw new ApiException(401, "UNAUTHENTICATED", "Not signed in");
        Object[] r = rows.get(0);
        if (!"ACTIVE".equals(r[0])) {
            throw ApiException.forbidden("COMPANY_SUSPENDED", "Your company's account is suspended");
        }
        if (!"ACTIVE".equals(r[1])) throw new ApiException(401, "UNAUTHENTICATED", "Not signed in");
        if (tokenSaysAdmin && !Boolean.TRUE.equals(r[2])) {
            throw new ApiException(401, "SESSION_STALE", "Your access changed; please refresh your session");
        }
    }

    private boolean isBypassOn() {
        Object v = em.createNativeQuery("select current_setting('app.bypass_rls', true)").getSingleResult();
        return "on".equals(v);
    }

    private String currentCompany() {
        Object v = em.createNativeQuery("select current_setting('app.company_id', true)").getSingleResult();
        return v == null || v.toString().isEmpty() ? null : v.toString();
    }

    private void requireTransaction() {
        try {
            if (tm.getStatus() != Status.STATUS_ACTIVE) {
                throw new IllegalStateException("Tenant/system scoping requires an active @Transactional transaction");
            }
        } catch (SystemException e) {
            throw new IllegalStateException(e);
        }
    }
}
