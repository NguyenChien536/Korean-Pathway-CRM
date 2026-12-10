package com.crm.korean_pathway_crm.studentprofile.mapper;

import com.crm.korean_pathway_crm.pipeline.entity.PipelineStage;
import com.crm.korean_pathway_crm.studentprofile.dto.response.StudentProfileStageResponse;
import org.mapstruct.Mapper;

@Mapper(componentModel = "spring")
public interface StudentProfileStageMapper {
    StudentProfileStageResponse toResponse(PipelineStage stage);
}
