package com.kpi365.review;

import com.kpi365.email.EmailOutbox;
import com.kpi365.users.AppUser;
import com.kpi365.users.UserStatus;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.UUID;

/** Emails the next person who has to act on a review. Queued in the caller's transaction. */
@ApplicationScoped
public class ReviewNotifier {

    @Inject EmailOutbox outbox;
    @ConfigProperty(name = "kpi365.app-base-url") String baseUrl;

    @Transactional(Transactional.TxType.MANDATORY)
    public void targetsSet(Review r) {
        send(r.employeeId, "Your KPI targets were updated",
                "Your targets for this review cycle were set or changed. You can see and acknowledge them here:", r);
    }

    void send(UUID to, String subject, String intro, Review r) {
        if (to == null) return;
        AppUser u = AppUser.findById(to);
        if (u == null || u.status == UserStatus.DEACTIVATED) return;
        outbox.enqueue(u.email, subject, "Hi " + u.name + ",\n\n" + intro + "\n" + link(r) + "\n\nKPI365");
    }

    String link(Review r) {
        return baseUrl + "/reviews/" + r.id;
    }

    @Transactional(Transactional.TxType.MANDATORY)
    public void submitted(Review r, UUID approver) {
        send(approver, "A KPI rating is waiting for your approval",
                "A rating was submitted and you are the next approver. Review it here:", r);
    }

    @Transactional(Transactional.TxType.MANDATORY)
    public void rated(Review r) {
        send(r.employeeId, "Your KPI rating is ready",
                "Your rating has been approved. You can accept it or raise a challenge before the deadline:", r);
    }

    @Transactional(Transactional.TxType.MANDATORY)
    public void sentBack(Review r) {
        send(r.raterId, "A KPI rating was sent back to you",
                "An approver sent your rating back with a comment. Update it and submit again:", r);
    }
}
