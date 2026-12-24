package com.kpi365.tenancy;

import jakarta.annotation.Priority;
import jakarta.inject.Inject;
import jakarta.interceptor.AroundInvoke;
import jakarta.interceptor.Interceptor;
import jakarta.interceptor.InvocationContext;

@SystemScoped
@Interceptor
@Priority(Interceptor.Priority.PLATFORM_BEFORE + 300)
public class SystemScopeInterceptor {

    @Inject TenantSql sql;

    @AroundInvoke
    Object scope(InvocationContext ctx) throws Exception {
        sql.applyBypass();
        return ctx.proceed();
    }
}
