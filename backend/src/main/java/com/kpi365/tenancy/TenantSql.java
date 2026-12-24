package com.kpi365.tenancy;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Status;
import jakarta.transaction.SystemException;
import jakarta.transaction.TransactionManager;

import java.util.UUID;

/** Sets the transaction-local Postgres settings that the RLS policies read. */
@ApplicationScoped
public class TenantSql {

    @Inject EntityManager em;
    @Inject TransactionManager tm;

    public void applyTenant(UUID companyId) {
        requireTransaction();
        em.createNativeQuery("select set_config('app.company_id', :cid, true)")
                .setParameter("cid", companyId.toString())
                .getSingleResult();
    }

    public void applyBypass() {
        requireTransaction();
        em.createNativeQuery("select set_config('app.bypass_rls', 'on', true)").getSingleResult();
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
