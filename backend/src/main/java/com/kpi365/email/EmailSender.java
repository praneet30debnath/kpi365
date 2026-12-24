package com.kpi365.email;

public interface EmailSender {
    void send(String to, String subject, String bodyText) throws Exception;
}
