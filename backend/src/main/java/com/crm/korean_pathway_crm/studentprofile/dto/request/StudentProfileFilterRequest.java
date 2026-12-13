package com.crm.korean_pathway_crm.studentprofile.dto.request;

import com.crm.korean_pathway_crm.common.dto.BaseFilterRequest;
import com.crm.korean_pathway_crm.studentprofile.enums.StudentProfileStatus;
import lombok.Getter;
import lombok.Setter;
import java.util.UUID;

@Getter
@Setter
public class StudentProfileFilterRequest extends BaseFilterRequest {
    private UUID customerId;
    private UUID counselorId;
    private UUID stageId;
    private StudentProfileStatus status;
}
