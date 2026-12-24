package com.kpi365.email;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

/** Queues an email in the caller's transaction, so it only goes out if the business change commits. */
@ApplicationScoped
public class EmailOutbox {

    @Transactional(Transactional.TxType.MANDATORY)
    public void enqueue(String to, String subject, String bodyText) {
        OutboxEmail e = new OutboxEmail();
        e.toAddress = to;
        e.subject = subject;
        e.bodyText = bodyText;
        e.persist();
    }
}
