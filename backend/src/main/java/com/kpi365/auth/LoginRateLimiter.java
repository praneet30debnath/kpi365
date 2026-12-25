package com.kpi365.auth;

import com.kpi365.common.ApiException;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Slows down password guessing and reset-email floods: at most {@code max-attempts} counted events per client
 * address and per email within a sliding {@code window}. In memory, which is enough for the single API instance
 * the MVP runs (no Redis, spec §2); a restart forgets the counters.
 */
@ApplicationScoped
public class LoginRateLimiter {

    @ConfigProperty(name = "kpi365.auth.max-attempts", defaultValue = "10") int maxAttempts;
    @ConfigProperty(name = "kpi365.auth.window", defaultValue = "PT15M") Duration window;

    private final ConcurrentHashMap<String, Deque<Instant>> events = new ConcurrentHashMap<>();

    /** Refuses with 429 when any of the keys is already at its limit. Counts nothing. */
    public void check(String... keys) {
        Instant now = Instant.now();
        for (String key : keys) {
            Deque<Instant> q = events.get(key);
            if (q == null) continue;
            synchronized (q) {
                prune(q, now);
                if (q.size() >= maxAttempts) {
                    throw new ApiException(429, "TOO_MANY_ATTEMPTS", "Too many attempts. Try again in a few minutes.");
                }
            }
        }
    }

    /** Counts one event against every key. */
    public void record(String... keys) {
        Instant now = Instant.now();
        for (String key : keys) {
            Deque<Instant> q = events.computeIfAbsent(key, k -> new ArrayDeque<>());
            synchronized (q) {
                prune(q, now);
                q.addLast(now);
            }
        }
    }

    public void clear(String key) {
        events.remove(key);
    }

    /** For tests. */
    public void reset() {
        events.clear();
    }

    @Scheduled(every = "10m", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void sweep() {
        Instant now = Instant.now();
        events.entrySet().removeIf(e -> {
            synchronized (e.getValue()) {
                prune(e.getValue(), now);
                return e.getValue().isEmpty();
            }
        });
    }

    private void prune(Deque<Instant> q, Instant now) {
        Instant cutoff = now.minus(window);
        while (!q.isEmpty() && q.peekFirst().isBefore(cutoff)) q.pollFirst();
    }

    static String ipKey(String ip) {
        return "ip:" + ip;
    }

    static String emailKey(String normalizedEmail) {
        return "email:" + normalizedEmail;
    }
}
