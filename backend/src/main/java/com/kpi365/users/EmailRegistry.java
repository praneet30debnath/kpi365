package com.kpi365.users;

import com.kpi365.auth.PlatformOwner;
import com.kpi365.tenancy.SystemScoped;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

/**
 * Emails are unique across all companies (and platform owners), so this check must see every tenant.
 * Callers only learn "in use", never where.
 */
@ApplicationScoped
public class EmailRegistry {

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    @SystemScoped
    public boolean inUseAnywhere(String normalizedEmail) {
        return AppUser.count("email", normalizedEmail) > 0 || PlatformOwner.count("email", normalizedEmail) > 0;
    }
}
