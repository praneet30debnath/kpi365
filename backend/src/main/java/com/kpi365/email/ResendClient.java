package com.kpi365.email;

import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;

import java.util.List;

@RegisterRestClient(configKey = "resend")
@Path("/emails")
public interface ResendClient {

    record SendRequest(String from, List<String> to, String subject, String text) {}

    @POST
    void send(@HeaderParam("Authorization") String authorization, SendRequest request);
}
