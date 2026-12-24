package com.kpi365.auth;

import com.kpi365.auth.OneTimeToken.Purpose;
import com.kpi365.email.EmailOutbox;
import com.kpi365.users.AppUser;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
public class InviteService {

    @Inject OneTimeTokenService tokens;
    @Inject EmailOutbox outbox;
    @ConfigProperty(name = "kpi365.app-base-url") String baseUrl;

    /** Issues an invite token and queues the invite email. Runs in the caller's transaction. */
    @Transactional(Transactional.TxType.MANDATORY)
    public void sendInvite(AppUser user) {
        String raw = tokens.issue(user.id, Purpose.INVITE);
        String link = baseUrl + "/accept-invite?token=" + raw;
        outbox.enqueue(user.email, "You're invited to KPI365", """
                Hi %s,

                You've been invited to KPI365. Set your password to get started:

                %s

                This link expires in 48 hours.
                """.formatted(user.name, link));
    }

    @Transactional(Transactional.TxType.MANDATORY)
    public void sendPasswordReset(AppUser user) {
        String raw = tokens.issue(user.id, Purpose.PASSWORD_RESET);
        String link = baseUrl + "/reset-password?token=" + raw;
        outbox.enqueue(user.email, "Reset your KPI365 password", """
                Hi %s,

                Someone asked to reset your KPI365 password. If that was you, choose a new one here:

                %s

                This link expires in 48 hours. If you didn't ask for this, you can ignore this email.
                """.formatted(user.name, link));
    }
}
