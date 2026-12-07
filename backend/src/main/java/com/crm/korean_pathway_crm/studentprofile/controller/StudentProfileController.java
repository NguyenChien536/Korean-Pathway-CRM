package com.crm.korean_pathway_crm.studentprofile.controller;

import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileCreationRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileFilterRequest;
import com.crm.korean_pathway_crm.common.dto.PageResponse;
import com.crm.korean_pathway_crm.studentprofile.dto.response.StudentProfileResponse;
import com.crm.korean_pathway_crm.studentprofile.service.StudentProfileService;
import com.crm.korean_pathway_crm.user.dto.response.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/student-profiles")
@RequiredArgsConstructor
public class StudentProfileController {
    private final StudentProfileService service;

    @GetMapping
    public ApiResponse<PageResponse<StudentProfileResponse>> getAll(@Valid @ModelAttribute StudentProfileFilterRequest request) {
        return ApiResponse.<PageResponse<StudentProfileResponse>>builder().result(service.getAll(request)).build();
    }

    @GetMapping("/{profileId}")
    public ApiResponse<StudentProfileResponse> getById(@PathVariable UUID profileId) {
        return ApiResponse.<StudentProfileResponse>builder().result(service.getById(profileId)).build();
    }

    @PostMapping
    public ApiResponse<StudentProfileResponse> create(@Valid @RequestBody StudentProfileCreationRequest request) {
        return ApiResponse.<StudentProfileResponse>builder().result(service.create(request)).build();
    }
}
