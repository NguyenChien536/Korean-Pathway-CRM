package com.crm.korean_pathway_crm.studentprofile.controller;

import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileStatusCancelRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileStatusCompleteRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileStatusUpdateRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.response.StudentProfileResponse;
import com.crm.korean_pathway_crm.studentprofile.service.StudentProfileStatusService;
import com.crm.korean_pathway_crm.user.dto.response.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/student-profiles/{profileId}")
@RequiredArgsConstructor
public class StudentProfileStatusController {
    private final StudentProfileStatusService service;

    @PatchMapping("/status")
    public ApiResponse<StudentProfileResponse> updateStatus(
            @PathVariable UUID profileId, @Valid @RequestBody StudentProfileStatusUpdateRequest request) {
        return ApiResponse.<StudentProfileResponse>builder()
                .result(service.updateStatus(profileId, request)).build();
    }
    @PatchMapping("/cancel")
    public ApiResponse<StudentProfileResponse> cancel(
            @PathVariable UUID profileId, @Valid @RequestBody StudentProfileStatusCancelRequest request) {
        return ApiResponse.<StudentProfileResponse>builder()
                .result(service.cancel(profileId, request)).build();
    }

    @PatchMapping("/complete")
    public ApiResponse<StudentProfileResponse> complete(
            @PathVariable UUID profileId, @Valid @RequestBody StudentProfileStatusCompleteRequest request) {
        return ApiResponse.<StudentProfileResponse>builder()
                .result(service.complete(profileId, request)).build();
    }
}
