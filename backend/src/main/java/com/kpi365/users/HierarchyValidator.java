package com.kpi365.users;

import com.kpi365.common.ApiException;
import com.kpi365.security.CurrentPrincipal;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;

import java.util.UUID;

/** Keeps the reporting hierarchy a tree inside one company. Runs in the caller's tenant-scoped transaction. */
@ApplicationScoped
public class HierarchyValidator {

    static final int MAX_DEPTH = 1000;

    @Inject CurrentPrincipal principal;
    @Inject EntityManager em;

    /**
     * @param userId    the user being changed, or null for a new user
     * @param managerId the proposed manager (null means "no manager" and is always valid)
     */
    @Transactional(Transactional.TxType.MANDATORY)
    public void assertValidManager(UUID userId, UUID managerId) {
        if (managerId == null) return;
        if (managerId.equals(userId)) {
            throw ApiException.badRequest("MANAGER_IS_SELF", "A person cannot be their own manager");
        }
        UUID cid = principal.requireCompanyId();
        lockHierarchy(cid);
        AppUser manager = AppUser.find("id = ?1 and companyId = ?2", managerId, cid).firstResult(); // and RLS
        if (manager == null || manager.status == UserStatus.DEACTIVATED) {
            throw ApiException.badRequest("MANAGER_NOT_FOUND", "Manager not found in this company");
        }
        if (userId == null) return;

        UUID cursor = manager.managerId;
        for (int depth = 0; cursor != null && depth < MAX_DEPTH; depth++) {
            if (cursor.equals(userId)) {
                throw ApiException.badRequest("MANAGER_CYCLE", "That would make the reporting line loop back on itself");
            }
            AppUser next = AppUser.find("id = ?1 and companyId = ?2", cursor, cid).firstResult();
            cursor = next == null ? null : next.managerId;
        }
    }

    /**
     * Serializes manager changes within one company until the transaction ends, so the loop check above always
     * sees a concurrent change that committed first.
     */
    private void lockHierarchy(UUID companyId) {
        em.createNativeQuery("select count(*) from (select pg_advisory_xact_lock(hashtext('hierarchy:' || :cid))) l")
                .setParameter("cid", companyId.toString())
                .getSingleResult();
    }
}
