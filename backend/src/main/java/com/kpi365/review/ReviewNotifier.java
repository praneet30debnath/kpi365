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

    @Transactional(Transactional.TxType.MANDATORY)
    public void challenged(Review r, UUID skipLevel, java.util.Collection<UUID> admins) {
        send(skipLevel, "A KPI rating in your team was challenged",
                "An employee challenged their rating. You can add your input for HR here:", r);
        for (UUID a : admins) {
            send(a, "A KPI rating was challenged", "An employee challenged their rating. It needs your decision:", r);
        }
    }

    @Transactional(Transactional.TxType.MANDATORY)
    public void decided(Review r) {
        send(r.employeeId, "Your KPI challenge was decided", "HR has decided your challenge. See the outcome here:", r);
        send(r.raterId, "A challenged KPI rating was decided", "HR has decided a challenge on a rating you gave:", r);
    }

    @Transactional(Transactional.TxType.MANDATORY)
    public void reopened(Review r) {
        send(r.raterId, "A KPI review was reopened",
                "HR reopened a review you rate. Update the marks and submit it again:", r);
    }

    @Transactional(Transactional.TxType.MANDATORY)
    public void finalized(Review r) {
        send(r.employeeId, "Your KPI rating is final", "The challenge window has closed and your rating is now final:", r);
    }

    @Transactional(Transactional.TxType.MANDATORY)
    public void ratingDue(Review r, java.time.LocalDate deadline, boolean overdue) {
        send(r.raterId, overdue ? "A KPI rating is overdue" : "A KPI rating is due soon",
                (overdue ? "This rating was due on " : "This rating is due on ") + deadline + ". Rate it here:", r);
    }
}
