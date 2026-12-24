package com.kpi365.common;

import jakarta.persistence.OptimisticLockException;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ApiExceptionMapperTest {

    // Final review I-3: a lost optimistic-lock race at flush must be 409 STALE_VERSION, not 500
    @Test
    void optimisticLock_is409StaleVersion() {
        Response r = new ApiExceptionMapper().optimisticLock(new OptimisticLockException("race"));
        assertEquals(409, r.getStatus());
        assertEquals("STALE_VERSION", ((ApiExceptionMapper.ErrorBody) r.getEntity()).code());
    }
}
