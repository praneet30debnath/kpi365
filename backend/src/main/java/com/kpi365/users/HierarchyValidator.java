package com.kpi365.users;

import com.kpi365.common.ApiException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

import java.util.UUID;

/** Keeps the reporting hierarchy a tree inside one company. Runs in the caller's tenant-scoped transaction. */
@ApplicationScoped
public class HierarchyValidator {

    static final int MAX_DEPTH = 1000;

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
        AppUser manager = AppUser.findById(managerId); // RLS: other companies' users are invisible
        if (manager == null || manager.status == UserStatus.DEACTIVATED) {
            throw ApiException.badRequest("MANAGER_NOT_FOUND", "Manager not found in this company");
        }
        if (userId == null) return;

        UUID cursor = manager.managerId;
        for (int depth = 0; cursor != null && depth < MAX_DEPTH; depth++) {
            if (cursor.equals(userId)) {
                throw ApiException.badRequest("MANAGER_CYCLE", "That would make the reporting line loop back on itself");
            }
            AppUser next = AppUser.findById(cursor);
            cursor = next == null ? null : next.managerId;
        }
    }
}
