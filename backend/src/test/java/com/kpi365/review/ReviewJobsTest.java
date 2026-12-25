package com.kpi365.review;

import com.kpi365.support.ReviewFixture;
import io.quarkus.test.junit.QuarkusMock;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class ReviewJobsTest {

    @Inject ReviewFixture f;
    @Inject ReviewJobs jobs;

    String cycle;
    UUID expired, notYet;

    @BeforeEach
    void seed() {
        f.build();
        cycle = f.openCycle();
        expired = f.reviewOf(cycle, f.emp1);
        notYet = f.reviewOf(cycle, f.emp2);
        f.exec("update review set state = 'RATED', rated_at = now() - interval '8 days', "
                + "challenge_deadline = now() - interval '1 day' where id = ?", expired);
        f.exec("update review set state = 'RATED', rated_at = now(), "
                + "challenge_deadline = now() + interval '7 days' where id = ?", notYet);
        f.exec("delete from email_outbox");
    }

    @Test
    void autoFinalize_finalizesOnlyExpired() {
        assertEquals(1, jobs.autoFinalize());
        assertEquals("FINAL", f.scalar("select state from review where id = ?", expired));
        assertNotNull(f.scalar("select finalized_at from review where id = ?", expired));
        assertEquals("RATED", f.scalar("select state from review where id = ?", notYet));
        assertEquals(1, f.count("select count(*) from email_outbox where to_address = 'emp1@acme.com'"));
        assertEquals(1, f.count("select count(*) from audit_event where action = 'REVIEW_AUTO_FINALIZED' "
                + "and actor_type = 'SYSTEM' and entity_id = ?", expired));
    }

    @Test
    void autoFinalize_isIdempotent() {
        assertEquals(1, jobs.autoFinalize());
        assertEquals(0, jobs.autoFinalize());
        assertEquals(1, f.count("select count(*) from audit_event where action = 'REVIEW_AUTO_FINALIZED'"));
        assertEquals(1, f.count("select count(*) from email_outbox"));
    }

    @Test
    void reminders_onlyNearOrPastDeadline() {
        assertEquals(0, jobs.sendReminders()); // deadline is 60 days away
        f.exec("update review_cycle set rating_deadline = current_date + 2 where id = ?::uuid", cycle);
        // DRAFT reviews with a rater: boss (rater ceo), mgr (rater boss); emp1/emp2 are RATED; hr and ceo have no rater
        assertEquals(2, jobs.sendReminders());
        assertEquals(1, f.count("select count(*) from email_outbox where to_address = 'ceo@acme.com'"));
        assertEquals(1, f.count("select count(*) from email_outbox where to_address = 'boss@acme.com'"));
        // reminding is bookkeeping: the rater's open form must not go stale
        assertEquals(0, f.count("select row_version from review where employee_id = ?", f.boss));
    }

    @Test
    void reminders_oncePerDay() {
        f.exec("update review_cycle set rating_deadline = current_date where id = ?::uuid", cycle);
        assertEquals(2, jobs.sendReminders());
        assertEquals(0, jobs.sendReminders());
        f.exec("update review set last_reminder_on = current_date - 1");
        f.exec("update review_cycle set rating_deadline = current_date - 1, start_date = current_date - 30 "
                + "where id = ?::uuid", cycle);
        assertEquals(2, jobs.sendReminders()); // overdue keeps reminding, once a day
    }

    /** Fails to notify one employee, as if that review's processing broke. */
    static class FailingNotifier extends ReviewNotifier {
        final UUID failFor;

        FailingNotifier(UUID failFor) {
            this.failFor = failFor;
        }

        @Override
        public void finalized(Review r) {
            if (r.employeeId.equals(failFor)) throw new IllegalStateException("mail down");
        }
    }

    // Final review: one review that fails must not stop the others (in any company) from being finalized
    @Test
    void autoFinalize_oneFailure_othersStillFinalized() {
        f.exec("update review set challenge_deadline = now() - interval '1 day' where id = ?", notYet);
        QuarkusMock.installMockForType(new FailingNotifier(f.emp1), ReviewNotifier.class);
        assertEquals(1, jobs.autoFinalize());
        assertEquals("RATED", f.scalar("select state from review where id = ?", expired));
        assertEquals("FINAL", f.scalar("select state from review where id = ?", notYet));
    }
}
