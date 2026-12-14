package com.crm.korean_pathway_crm.common.persistence;

import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.exception.ErrorCode;

/** Các phép kiểm tra thuần túy dùng chung; không giữ state hay tài nguyên nên không cần Spring bean. */
public final class VersionChecks {
    private VersionChecks() {}

    public static void requireValid(Long expectedVersion) {
        if (expectedVersion == null || expectedVersion < 0) {
            throw new AppException(ErrorCode.INVALID_REQUEST);
        }
    }

    public static void requireCurrent(Long currentVersion, Long expectedVersion) {
        requireValid(expectedVersion);
        if (!expectedVersion.equals(currentVersion)) {
            throw new AppException(ErrorCode.CONCURRENT_MODIFICATION);
        }
    }

    public static boolean isImmediateRetry(Long currentVersion, Long expectedVersion) {
        requireValid(expectedVersion);
        return currentVersion != null && currentVersion > 0 && expectedVersion.equals(currentVersion - 1);
    }

    public static void requireCurrentOrImmediateRetry(Long currentVersion, Long expectedVersion) {
        requireValid(expectedVersion);
        if (!expectedVersion.equals(currentVersion) && !isImmediateRetry(currentVersion, expectedVersion)) {
            throw new AppException(ErrorCode.CONCURRENT_MODIFICATION);
        }
    }
}
