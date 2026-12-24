package com.kpi365.email;

import io.quarkus.arc.lookup.LookupIfProperty;
import jakarta.enterprise.context.ApplicationScoped;
import org.jboss.logging.Logger;

/** Dev/test sender: writes emails to the log instead of sending them. */
@ApplicationScoped
@LookupIfProperty(name = "kpi365.email.provider", stringValue = "log", lookupIfMissing = true)
public class LoggingEmailSender implements EmailSender {

    private static final Logger LOG = Logger.getLogger(LoggingEmailSender.class);

    @Override
    public void send(String to, String subject, String bodyText) {
        LOG.infof("EMAIL to=%s subject=%s%n%s", to, subject, bodyText);
    }
}
