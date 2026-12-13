package com.crm.korean_pathway_crm.studentprofile.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

@Getter
@Setter
public class StudentProfileStageUpdateRequest extends StudentProfileMutationRequest {
    // Stage trên màn hình lúc gửi yêu cầu, giúp phát hiện thẻ đã bị người khác chuyển.
    @NotNull
    private UUID expectedStageId;

    @NotNull
    private UUID targetStageId;

    @Size(max = 1000)
    private String reason;
}
