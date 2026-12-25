package com.kpi365.auth;

import com.kpi365.common.ApiException;
import com.kpi365.common.Emails;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Slows down password guessing and reset-email floods within a sliding {@code window}:
 * <ul>
 *   <li>per email, {@code max-attempts}: the main protection, since the email is what an attacker targets;</li>
 *   <li>per client address, {@code max-attempts-per-address}: looser, because an office shares one address and the
 *       address can be forged by calling the API host directly.</li>
 * </ul>
 * Checking and counting happen in one step, so parallel guesses cannot all slip through. In memory, which is enough
 * for the single API instance the MVP runs (no Redis, spec §2); at most {@code max-tracked-keys} keys are held, and
 * a restart forgets the counters.
 */
@ApplicationScoped
public class LoginRateLimiter {

    private static final Logger LOG = Logger.getLogger(LoginRateLimiter.class);
    static final int MAX_EMAIL_LENGTH = 254;
    static final int MAX_ADDRESS_LENGTH = 64;

    @ConfigProperty(name = "kpi365.auth.max-attempts", defaultValue = "10") int maxPerEmail;
    @ConfigProperty(name = "kpi365.auth.max-attempts-per-address", defaultValue = "50") int maxPerAddress;
    @ConfigProperty(name = "kpi365.auth.window", defaultValue = "PT15M") Duration window;
    @ConfigProperty(name = "kpi365.auth.max-tracked-keys", defaultValue = "100000") int maxTrackedKeys;

    private final Map<String, Deque<Instant>> events = new HashMap<>();
    private boolean warnedFull;

    /** What one attempt counted, so a successful sign-in can take it back. */
    public record Attempt(List<String> keys, Instant at) {}

    /**
     * Refuses with 429 when the address or the email is at its limit; otherwise counts this attempt against both.
     * An email that isn't a plausible address is not tracked (nobody can sign in with it anyway).
     */
    public synchronized Attempt attempt(String address, String normalizedEmail, String purpose) {
        Instant now = Instant.now();
        Map<String, Integer> limits = new HashMap<>();
        limits.put("ip:" + purpose + ":" + clip(address), maxPerAddress);
        if (normalizedEmail != null && normalizedEmail.length() <= MAX_EMAIL_LENGTH && Emails.looksValid(normalizedEmail)) {
            limits.put("email:" + purpose + ":" + normalizedEmail, maxPerEmail);
        }
        for (Map.Entry<String, Integer> l : limits.entrySet()) {
            Deque<Instant> q = events.get(l.getKey());
            if (q != null && prune(q, now).size() >= l.getValue()) {
                throw new ApiException(429, "TOO_MANY_ATTEMPTS", "Too many attempts. Try again in a few minutes.");
            }
        }
        List<String> counted = new ArrayList<>();
        for (String key : limits.keySet()) {
            Deque<Instant> q = events.get(key);
            if (q == null) {
                if (events.size() >= maxTrackedKeys) {
                    if (!warnedFull) LOG.warn("Sign-in limiter is full; new addresses and emails are not tracked until it empties");
                    warnedFull = true;
                    continue;
                }
                q = new ArrayDeque<>();
                events.put(key, q);
            }
            q.addLast(now);
            counted.add(key);
        }
        return new Attempt(counted, now);
    }

    /** A successful sign-in: it doesn't count, and that email's failures are forgiven. */
    public synchronized void succeeded(Attempt a) {
        for (String key : a.keys()) {
            if (key.startsWith("email:")) {
                events.remove(key);
            } else {
                Deque<Instant> q = events.get(key);
                if (q != null) q.removeLastOccurrence(a.at());
            }
        }
    }

    public synchronized int trackedKeys() {
        return events.size();
    }

    /** For tests. */
    public synchronized void reset() {
        events.clear();
        warnedFull = false;
    }

    @Scheduled(every = "10m", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    synchronized void sweep() {
        Instant now = Instant.now();
        events.values().removeIf(q -> prune(q, now).isEmpty());
        if (events.size() < maxTrackedKeys) warnedFull = false;
    }

    private Deque<Instant> prune(Deque<Instant> q, Instant now) {
        Instant cutoff = now.minus(window);
        while (!q.isEmpty() && q.peekFirst().isBefore(cutoff)) q.pollFirst();
        return q;
    }

    private static String clip(String address) {
        String a = address == null ? "unknown" : address;
        return a.length() <= MAX_ADDRESS_LENGTH ? a : a.substring(0, MAX_ADDRESS_LENGTH);
    }
}
