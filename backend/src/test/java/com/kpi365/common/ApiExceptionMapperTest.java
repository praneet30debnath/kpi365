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

    // Plan 2 Task 5: a concurrent publish for the same role/department loses at the unique index
    @Test
    void publishedKeyIndex_is409TemplateKeyConflict() {
        var cve = new org.hibernate.exception.ConstraintViolationException("dup", new java.sql.SQLException("dup"),
                "kpi_template_published_key_uq");
        Response r = new ApiExceptionMapper().persistence(new jakarta.persistence.PersistenceException(cve));
        assertEquals(409, r.getStatus());
        assertEquals("TEMPLATE_KEY_CONFLICT", ((ApiExceptionMapper.ErrorBody) r.getEntity()).code());
    }

    // Final review I2: a double-clicked "new version" loses at a draft/version unique index
    @Test
    void draftIndexes_are409DraftExists() {
        for (String idx : new String[]{"kpi_template_one_draft_uq", "kpi_template_family_version_uq"}) {
            var cve = new org.hibernate.exception.ConstraintViolationException("dup", new java.sql.SQLException("dup"), idx);
            Response r = new ApiExceptionMapper().persistence(new jakarta.persistence.PersistenceException(cve));
            assertEquals(409, r.getStatus(), idx);
            assertEquals("DRAFT_EXISTS", ((ApiExceptionMapper.ErrorBody) r.getEntity()).code());
        }
    }
}
