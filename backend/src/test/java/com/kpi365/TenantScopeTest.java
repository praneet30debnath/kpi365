package com.kpi365;

import com.kpi365.common.ApiException;
import com.kpi365.common.Emails;
import com.kpi365.support.TestData;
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

    @Inject TestData data;
    @Inject TenantProbe probe;

    @BeforeEach
    void seed() {
        data.deleteAll();
        UUID a = data.companyWithId(UUID.fromString(COMPANY_A), "Acme");
        UUID b = data.companyWithId(UUID.fromString(COMPANY_B), "Beta");
        data.user(a, "a1@acme.com", null, false, null);
        data.user(a, "a2@acme.com", null, false, null);
        data.user(b, "b1@beta.com", null, false, null);
    }

    @Test
    @TestSecurity(user = "a1@acme.com", roles = "employee")
    @JwtSecurity(claims = @Claim(key = "cid", value = COMPANY_A))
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

    @Test
    void emails_normalize() {
        assertEquals("asha@acme.com", Emails.normalize("  Asha@Acme.COM "));
        assertNull(Emails.normalize(null));
    }

    @ApplicationScoped
    public static class TenantProbe {
        @Transactional
        @TenantScoped
        public long visibleUsers() {
            return AppUser.count();
        }
    }
}
