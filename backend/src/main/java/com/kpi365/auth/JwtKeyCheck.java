package com.kpi365.auth;

import io.quarkus.arc.profile.IfBuildProfile;
import io.quarkus.runtime.StartupEvent;
import io.smallrye.jwt.auth.principal.JWTParser;
import io.smallrye.jwt.build.Jwt;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

/**
 * In production, refuses to start unless the signing keys work together, so a mis-pasted key is caught at deploy
 * time with the variable's name instead of as a failure on every sign-in.
 */
@ApplicationScoped
@IfBuildProfile("prod")
public class JwtKeyCheck {

    static final String HOW = "Generate a pair with: openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 "
            + "-out private.pem && openssl pkey -in private.pem -pubout -out public.pem";

    @Inject JWTParser parser;

    void onStart(@Observes StartupEvent event) {
        String token;
        try {
            token = Jwt.issuer("kpi365").subject("startup-check").expiresIn(60).sign();
        } catch (RuntimeException e) {
            throw new IllegalStateException("KPI365_JWT_PRIVATE_KEY is missing or is not a PKCS#8 PEM RSA private key "
                    + "(it must start with -----BEGIN PRIVATE KEY-----). " + HOW, e);
        }
        try {
            parser.parse(token);
        } catch (Exception e) {
            throw new IllegalStateException("KPI365_JWT_PUBLIC_KEY is missing, unreadable, or does not belong to "
                    + "KPI365_JWT_PRIVATE_KEY. " + HOW, e);
        }
    }
}
