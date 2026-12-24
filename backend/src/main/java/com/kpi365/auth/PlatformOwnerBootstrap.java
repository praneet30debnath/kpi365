package com.kpi365.auth;

import com.kpi365.common.Emails;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.util.Optional;

/** Creates the platform owner account from env on startup, if it does not exist yet. */
@ApplicationScoped
public class PlatformOwnerBootstrap {

    private static final Logger LOG = Logger.getLogger(PlatformOwnerBootstrap.class);

    @ConfigProperty(name = "kpi365.platform-owner.email") Optional<String> email;
    @ConfigProperty(name = "kpi365.platform-owner.password") Optional<String> password;
    @Inject PasswordHasher hasher;

    @Transactional
    void onStart(@Observes StartupEvent ev) {
        String normalized = email.map(Emails::normalize).filter(s -> !s.isEmpty()).orElse(null);
        if (normalized == null) return;
        if (PlatformOwner.findByEmail(normalized) != null) return;
        String pw = password.filter(s -> s.length() >= 8)
                .orElseThrow(() -> new IllegalStateException("KPI365_PLATFORM_OWNER_PASSWORD must be at least 8 characters"));
        PlatformOwner p = new PlatformOwner();
        p.email = normalized;
        p.name = "Platform owner";
        p.passwordHash = hasher.hash(pw);
        p.persist();
        LOG.infof("Created platform owner %s", normalized);
    }
}
