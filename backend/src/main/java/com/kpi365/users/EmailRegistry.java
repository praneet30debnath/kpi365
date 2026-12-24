package com.kpi365.users;

import com.kpi365.auth.PlatformOwner;
import com.kpi365.tenancy.SystemScoped;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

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

    /** Which of these normalized emails are already taken, in one round trip. */
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    @SystemScoped
    public Set<String> inUse(Collection<String> normalizedEmails) {
        if (normalizedEmails.isEmpty()) return Set.of();
        Set<String> taken = new HashSet<>();
        AppUser.<AppUser>list("email in ?1", normalizedEmails).forEach(u -> taken.add(u.email));
        PlatformOwner.<PlatformOwner>list("email in ?1", normalizedEmails).forEach(p -> taken.add(p.email));
        return taken;
    }
}
