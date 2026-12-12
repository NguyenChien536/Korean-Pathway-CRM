package com.crm.korean_pathway_crm.studentprofile.controller;

import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileStageUpdateRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.response.StudentProfileResponse;
import com.crm.korean_pathway_crm.studentprofile.dto.response.StudentProfileStageResponse;
import com.crm.korean_pathway_crm.studentprofile.service.StudentProfileStageService;
import com.crm.korean_pathway_crm.user.dto.response.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/student-profiles/{profileId}")
@RequiredArgsConstructor
public class StudentProfileStageController {
    private final StudentProfileStageService service;

    @GetMapping("/stages")
    public ApiResponse<List<StudentProfileStageResponse>> getStages(@PathVariable UUID profileId) {
        return ApiResponse.<List<StudentProfileStageResponse>>builder()
                .result(service.getAvailableStages(profileId)).build();
    }

    @PatchMapping("/stage")
    public ApiResponse<StudentProfileResponse> updateStage(
            @PathVariable UUID profileId, @Valid @RequestBody StudentProfileStageUpdateRequest request) {
        return ApiResponse.<StudentProfileResponse>builder()
                .result(service.updateStage(profileId, request)).build();
    }
}
