package com.crm.korean_pathway_crm.studentprofile.mapper;

import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileCreationRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.response.StudentProfileResponse;
import com.crm.korean_pathway_crm.studentprofile.entity.StudentProfile;
import org.mapstruct.BeanMapping;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.ReportingPolicy;

@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface StudentProfileMapper {
    // Chỉ copy các trường nghiệp vụ được phép nhập. ID, counselor, stage và audit do service quyết định.
    @BeanMapping(ignoreByDefault = true)
    @Mapping(target = "targetDegree", source = "targetDegree")
    @Mapping(target = "targetMajor", source = "targetMajor")
    @Mapping(target = "targetIntake", source = "targetIntake")
    StudentProfile toEntity(StudentProfileCreationRequest request);

    // Các field trùng tên và kiểu được MapStruct tự ánh xạ.
    StudentProfileResponse toResponse(StudentProfile profile);
}
