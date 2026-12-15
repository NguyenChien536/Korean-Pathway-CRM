package com.crm.korean_pathway_crm.studentprofile.dto.response;

import com.crm.korean_pathway_crm.studentprofile.enums.StudentProfileStatus;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.UUID;

@Getter
@Setter
public class StudentProfileResponse {
    private UUID id;
    private Long version;
    private UUID customerId;
    private String profileNumber;
    private UUID pipelineId;
    private UUID stageId;
    private UUID counselorId;
    private String targetDegree;
    private String targetMajor;
    private String targetIntake;
    private String visaTypeCode;
    private StudentProfileStatus status;
    private LocalDateTime openedAt;
    private LocalDateTime closedAt;
    private UUID createdBy;
    private LocalDateTime createdAt;
}
