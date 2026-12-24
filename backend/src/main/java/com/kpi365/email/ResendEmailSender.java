package com.kpi365.email;

import io.quarkus.arc.lookup.LookupIfProperty;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.rest.client.inject.RestClient;

import java.util.List;
import java.util.Optional;

@ApplicationScoped
@LookupIfProperty(name = "kpi365.email.provider", stringValue = "resend")
public class ResendEmailSender implements EmailSender {

    @Inject @RestClient ResendClient client;
    @ConfigProperty(name = "kpi365.email.from") String from;
    @ConfigProperty(name = "kpi365.resend.api-key") Optional<String> apiKey;

    @Override
    public void send(String to, String subject, String bodyText) {
        String key = apiKey.filter(k -> !k.isBlank())
                .orElseThrow(() -> new IllegalStateException("KPI365_RESEND_API_KEY is not set"));
        client.send("Bearer " + key, new ResendClient.SendRequest(from, List.of(to), subject, bodyText));
    }
}
