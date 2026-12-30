package com.crm.korean_pathway_crm.customer.mapper;

import com.crm.korean_pathway_crm.customer.dto.response.CustomerResponse;
import com.crm.korean_pathway_crm.customer.entity.Customer;
import com.crm.korean_pathway_crm.person.entity.Person;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.ReportingPolicy;

@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface CustomerMapper {
    // Hai entity cùng có id và audit, nên chỉ rõ nguồn để không map nhầm của Person.
    @Mapping(target = "version", source = "customer.version")
    @Mapping(target = "personVersion", source = "person.version")
    @Mapping(target = "id", source = "customer.id")
    @Mapping(target = "personId", source = "customer.personId")
    @Mapping(target = "fullName", source = "person.fullName")
    @Mapping(target = "phone", source = "phone")
    @Mapping(target = "email", source = "email")
    @Mapping(target = "createdBy", source = "customer.createdBy")
    @Mapping(target = "createdAt", source = "customer.createdAt")
    @Mapping(target = "updatedBy", source = "customer.updatedBy")
    @Mapping(target = "updatedAt", source = "customer.updatedAt")
    CustomerResponse toCustomerResponse(Customer customer, Person person, String phone, String email);
}
