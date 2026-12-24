package com.kpi365.tenancy;

import com.kpi365.security.CurrentPrincipal;
import jakarta.annotation.Priority;
import jakarta.inject.Inject;
import jakarta.interceptor.AroundInvoke;
import jakarta.interceptor.Interceptor;
import jakarta.interceptor.InvocationContext;

/** Runs inside @Transactional (higher priority = inner) and scopes the transaction to the caller's company. */
@TenantScoped
@Interceptor
@Priority(Interceptor.Priority.PLATFORM_BEFORE + 300)
public class TenantScopeInterceptor {

    @Inject CurrentPrincipal principal;
    @Inject TenantSql sql;

    @AroundInvoke
    Object scope(InvocationContext ctx) throws Exception {
        sql.applyTenant(principal.requireCompanyId(), principal.userId().orElse(null), principal.isAdmin());
        return ctx.proceed();
    }
}
