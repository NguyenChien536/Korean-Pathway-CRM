package com.crm.korean_pathway_crm.lead.service;

import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.exception.ErrorCode;

import java.util.Locale;

public final class LeadNames {
    private LeadNames() {
    }

    public static String normalizeRequiredName(String value) {
        if (value == null) {
            throw new AppException(ErrorCode.INVALID_REQUEST);
        }
        String normalized = value.replaceAll("(?U)\\s+", " ").strip();
        if (normalized.length() < 2 || normalized.length() > 200) {
            throw new AppException(ErrorCode.INVALID_REQUEST);
        }
        return normalized;
    }

    public static String normalizeNameForMatch(String value) {
        return normalizeRequiredName(value).toLowerCase(Locale.ROOT);
    }
}
