package com.crm.korean_pathway_crm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.fail;

class CiFailureProbeTest {

    @Test
    void intentionallyFailsToVerifyCiReporting() {
        // Test tạm để kiểm chứng Issue #4, cần xóa trước khi merge.
        fail("Intentional failure to verify CI reporting for issue #4");
    }
}