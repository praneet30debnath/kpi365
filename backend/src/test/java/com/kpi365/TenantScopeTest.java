package com.kpi365;

import com.kpi365.common.ApiException;
import com.kpi365.common.Emails;
import com.kpi365.support.TestData;
import com.kpi365.tenancy.SystemScoped;
import com.kpi365.tenancy.TenantScoped;
import com.kpi365.users.AppUser;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.jwt.Claim;
import io.quarkus.test.security.jwt.JwtSecurity;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class TenantScopeTest {

    static final String COMPANY_A = "0b1c5e2a-0000-4000-8000-00000000000a";
    static final String COMPANY_B = "0b1c5e2a-0000-4000-8000-00000000000b";
    static final String USER_A1 = "0b1c5e2a-0000-4000-8000-0000000000a1";

    @Inject TestData data;
    @Inject TenantProbe probe;
    @Inject SystemProbe systemProbe;

    @BeforeEach
    void seed() {
        data.deleteAll();
        UUID a = data.companyWithId(UUID.fromString(COMPANY_A), "Acme");
        UUID b = data.companyWithId(UUID.fromString(COMPANY_B), "Beta");
        data.userWithId(UUID.fromString(USER_A1), a, "a1@acme.com", "password-123", false);
        data.user(a, "a2@acme.com", null, false, null);
        data.user(b, "b1@beta.com", null, false, null);
    }

    @Test
    @TestSecurity(user = "a1@acme.com", roles = "employee")
    @JwtSecurity(claims = {@Claim(key = "cid", value = COMPANY_A), @Claim(key = "sub", value = USER_A1)})
    void tenantScoped_countsOnlyOwnCompany() {
        assertEquals(2, probe.visibleUsers());
    }

    @Test
    @TestSecurity(user = "p@x.com", roles = "platform")
    void tenantScoped_withoutCompanyClaim_throwsNoTenant() {
        ApiException e = assertThrows(ApiException.class, () -> probe.visibleUsers());
        assertEquals("NO_TENANT", e.code());
        assertEquals(403, e.status());
    }

    // Final review I-8: joining scopes must fail loudly, never silently widen a tenant transaction
    @Test
    @TestSecurity(user = "a1@acme.com", roles = "employee")
    @JwtSecurity(claims = {@Claim(key = "cid", value = COMPANY_A), @Claim(key = "sub", value = USER_A1)})
    void systemScopeJoiningTenantTransaction_throws() {
        assertThrows(IllegalStateException.class, () -> probe.nestedSystemCount());
    }

    @Test
    @TestSecurity(user = "a1@acme.com", roles = "employee")
    @JwtSecurity(claims = {@Claim(key = "cid", value = COMPANY_A), @Claim(key = "sub", value = USER_A1)})
    void tenantScopeJoiningSystemTransaction_throws() {
        assertThrows(IllegalStateException.class, () -> systemProbe.nestedTenantCount());
    }

    @Test
    void emails_normalize() {
        assertEquals("asha@acme.com", Emails.normalize("  Asha@Acme.COM "));
        assertNull(Emails.normalize(null));
    }

    @ApplicationScoped
    public static class TenantProbe {
        @Inject SystemProbe system;

        @Transactional
        @TenantScoped
        public long visibleUsers() {
            return AppUser.count();
        }

        @Transactional
        @TenantScoped
        public long nestedSystemCount() {
            return system.allUsers();
        }
    }

    @ApplicationScoped
    public static class SystemProbe {
        @Inject TenantProbe tenant;

        @Transactional
        @SystemScoped
        public long allUsers() {
            return AppUser.count();
        }

        @Transactional
        @SystemScoped
        public long nestedTenantCount() {
            return tenant.visibleUsers();
        }
    }
}
