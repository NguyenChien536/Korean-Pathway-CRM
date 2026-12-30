package com.crm.korean_pathway_crm.studentprofile.service;

import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.exception.ErrorCode;
import com.crm.korean_pathway_crm.studentprofile.entity.StudentProfile;
import org.springframework.stereotype.Component;

@Component
public class StudentProfileVersionPolicy {
    public void requireCurrent(StudentProfile profile, Long expectedVersion) {
        if (!profile.getVersion().equals(expectedVersion)) {
            throw new AppException(ErrorCode.CONCURRENT_MODIFICATION);
        }
    }

    public boolean isImmediateRetry(StudentProfile profile, Long expectedVersion) {
        // Chỉ chấp nhận lần chuyển ngay sau version client đã đọc, không nhận request từ vòng cũ.
        return profile.getVersion() > 0 && expectedVersion != null
                && expectedVersion.equals(profile.getVersion() - 1);
    }

    public void requireCurrentOrImmediateRetry(StudentProfile profile, Long expectedVersion) {
        if (!profile.getVersion().equals(expectedVersion) && !isImmediateRetry(profile, expectedVersion)) {
            throw new AppException(ErrorCode.CONCURRENT_MODIFICATION);
        }
    }
}
