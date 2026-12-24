package com.kpi365.auth;

import com.kpi365.auth.AuthDtos.Session;
import com.kpi365.auth.AuthDtos.SessionView;
import com.kpi365.auth.AuthDtos.UserView;
import com.kpi365.common.ApiException;
import com.kpi365.common.Emails;
import com.kpi365.company.Company;
import com.kpi365.company.CompanyStatus;
import com.kpi365.security.CurrentPrincipal;
import com.kpi365.tenancy.SystemScoped;
import com.kpi365.tenancy.TenantScoped;
import com.kpi365.users.AppUser;
import com.kpi365.users.UserStatus;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

@ApplicationScoped
public class AuthService {

    static final String BAD_CREDENTIALS = "Email or password is incorrect";

    /** Compared against when the email is unknown, so response time does not reveal which emails exist. */
    private String dummyHash;

    @Inject PasswordHasher hasher;
    @Inject TokenService tokens;
    @Inject CurrentPrincipal principal;

    @PostConstruct
    void init() {
        dummyHash = hasher.hash("kpi365-timing-equalizer");
    }

    @Transactional
    @SystemScoped
    public Session login(String email, String password) {
        String normalized = Emails.normalize(email);
        if (normalized == null || normalized.isEmpty() || password == null) {
            throw invalidCredentials();
        }

        PlatformOwner owner = PlatformOwner.findByEmail(normalized);
        if (owner != null) {
            if (!hasher.matches(password, owner.passwordHash)) throw invalidCredentials();
            return platformSession(owner);
        }

        AppUser user = AppUser.findByEmail(normalized);
        if (user == null) {
            hasher.matches(password, dummyHash);
            throw invalidCredentials();
        }
        if (user.status != UserStatus.ACTIVE || !hasher.matches(password, user.passwordHash)) {
            throw invalidCredentials();
        }
        requireActiveCompany(user);
        return userSession(user);
    }

    @Transactional
    @SystemScoped
    public Session refresh(String rawRefresh) {
        RefreshToken t = tokens.consumeRefresh(rawRefresh).orElseThrow(AuthService::invalidRefresh);
        if (RefreshToken.PLATFORM.equals(t.subjectType)) {
            PlatformOwner owner = PlatformOwner.findById(t.subjectId);
            if (owner == null) throw invalidRefresh();
            return platformSession(owner);
        }
        AppUser user = AppUser.findById(t.subjectId);
        if (user == null || user.status != UserStatus.ACTIVE) throw invalidRefresh();
        requireActiveCompany(user);
        return userSession(user);
    }

    @Transactional
    @SystemScoped
    public void logout(String rawRefresh) {
        tokens.consumeRefresh(rawRefresh);
    }

    @Transactional
    @TenantScoped
    public UserView me() {
        AppUser user = AppUser.findById(principal.requireUserId());
        if (user == null) throw new ApiException(401, "UNAUTHENTICATED", "Not signed in");
        return UserView.of(user);
    }

    @Transactional
    @SystemScoped
    public UserView mePlatform() {
        PlatformOwner owner = PlatformOwner.findById(principal.requireUserId());
        if (owner == null) throw new ApiException(401, "UNAUTHENTICATED", "Not signed in");
        return UserView.of(owner);
    }

    private Session userSession(AppUser user) {
        String refresh = tokens.newRefreshToken(RefreshToken.USER, user.id);
        return new Session(new SessionView(tokens.accessToken(user), UserView.of(user)), refresh);
    }

    private Session platformSession(PlatformOwner owner) {
        String refresh = tokens.newRefreshToken(RefreshToken.PLATFORM, owner.id);
        return new Session(new SessionView(tokens.platformAccessToken(owner), UserView.of(owner)), refresh);
    }

    private static void requireActiveCompany(AppUser user) {
        Company company = Company.findById(user.companyId);
        if (company == null || company.status != CompanyStatus.ACTIVE) {
            throw ApiException.forbidden("COMPANY_SUSPENDED", "Your company's account is suspended");
        }
    }

    private static ApiException invalidCredentials() {
        return new ApiException(401, "INVALID_CREDENTIALS", BAD_CREDENTIALS);
    }

    private static ApiException invalidRefresh() {
        return new ApiException(401, "INVALID_REFRESH", "Session expired, please sign in again");
    }
}
