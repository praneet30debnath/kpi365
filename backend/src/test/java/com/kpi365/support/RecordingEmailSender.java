package com.kpi365.support;

import com.kpi365.email.EmailSender;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/** Replaces the real sender in tests: records successful sends, fails on demand. */
@Alternative
@Priority(1)
@ApplicationScoped
public class RecordingEmailSender implements EmailSender {

    public record Sent(String to, String subject, String body) {}

    private final List<Sent> sent = new CopyOnWriteArrayList<>();
    private final Set<String> failing = new HashSet<>();

    @Override
    public void send(String to, String subject, String bodyText) throws Exception {
        if (failing.contains(to)) throw new IllegalStateException("simulated failure for " + to);
        sent.add(new Sent(to, subject, bodyText));
    }

    public List<Sent> sentTo(String email) {
        return sent.stream().filter(s -> s.to().equals(email)).toList();
    }

    public List<Sent> all() {
        return List.copyOf(sent);
    }

    public void failFor(String email) {
        failing.add(email);
    }

    public void clear() {
        sent.clear();
        failing.clear();
    }
}
