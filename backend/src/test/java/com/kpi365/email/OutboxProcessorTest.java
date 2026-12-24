package com.kpi365.email;

import com.kpi365.support.RecordingEmailSender;
import com.kpi365.support.TestData;
import io.agroal.api.AgroalDataSource;
import io.quarkus.agroal.DataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.transaction.TransactionalException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class OutboxProcessorTest {

    @Inject TestData data;
    @Inject EmailOutbox outbox;
    @Inject OutboxProcessor processor;
    @Inject RecordingEmailSender recorder;
    @Inject Enqueuer enqueuer;
    @Inject @DataSource("migration") AgroalDataSource admin;

    @BeforeEach
    void reset() {
        data.deleteAll();
        recorder.clear();
    }

    @Test
    void enqueue_outsideTransaction_throws() {
        assertThrows(TransactionalException.class, () -> outbox.enqueue("a@x.com", "s", "b"));
    }

    @Test
    void processBatch_sendsPendingAndMarksSent() throws Exception {
        enqueuer.enqueue("a@x.com", "b@x.com");
        assertEquals(2, processor.processBatch(10));
        assertEquals(1, recorder.sentTo("a@x.com").size());
        assertEquals(1, recorder.sentTo("b@x.com").size());
        assertEquals(List.of("SENT|true", "SENT|true"), rows("status || '|' || (sent_at is not null)"));
    }

    @Test
    void processBatch_failure_incrementsAttempts() throws Exception {
        recorder.failFor("a@x.com");
        enqueuer.enqueue("a@x.com");
        assertEquals(0, processor.processBatch(10));
        assertEquals(List.of("PENDING|1|true"), rows("status || '|' || attempts || '|' || (last_error is not null)"));
    }

    @Test
    void processBatch_fifthFailure_marksFailed() throws Exception {
        recorder.failFor("a@x.com");
        enqueuer.enqueue("a@x.com");
        for (int i = 0; i < 5; i++) processor.processBatch(10);
        assertEquals(List.of("FAILED|5"), rows("status || '|' || attempts"));
        assertEquals(0, processor.processBatch(10));
        assertEquals(List.of("FAILED|5"), rows("status || '|' || attempts"));
    }

    @Test
    void rolledBackTransaction_queuesNothing() throws Exception {
        assertThrows(IllegalStateException.class, () -> enqueuer.enqueueThenFail("a@x.com"));
        assertEquals(List.of(), rows("status"));
    }

    private List<String> rows(String expr) throws Exception {
        try (Connection c = admin.getConnection();
             ResultSet rs = c.createStatement().executeQuery("select " + expr + " from email_outbox order by to_address")) {
            List<String> out = new ArrayList<>();
            while (rs.next()) out.add(rs.getString(1));
            return out;
        }
    }

    @ApplicationScoped
    public static class Enqueuer {
        @Inject EmailOutbox outbox;

        @Transactional
        public void enqueue(String... to) {
            for (String t : to) outbox.enqueue(t, "Hello", "Body for " + t);
        }

        @Transactional
        public void enqueueThenFail(String to) {
            outbox.enqueue(to, "Hello", "Body");
            throw new IllegalStateException("business change failed");
        }
    }
}
