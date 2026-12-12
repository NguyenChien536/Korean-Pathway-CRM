package com.crm.korean_pathway_crm.lead.mapper;

import com.crm.korean_pathway_crm.contract.entity.Contract;
import com.crm.korean_pathway_crm.customer.entity.Customer;
import com.crm.korean_pathway_crm.lead.dto.response.LeadConversionResponse;
import com.crm.korean_pathway_crm.lead.entity.LeadConversion;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(componentModel = "spring")
public interface LeadConversionMapper {
    @Mapping(target = "conversionId", source = "conversion.id")
    @Mapping(target = "leadId", source = "conversion.leadId")
    @Mapping(target = "personId", source = "customer.personId")
    @Mapping(target = "customerId", source = "conversion.customerId")
    @Mapping(target = "customerNumber", source = "customer.customerNumber")
    @Mapping(target = "contractId", source = "conversion.contractId")
    @Mapping(target = "contractNumber", source = "contract.contractNumber")
    @Mapping(target = "contractSignedAt", source = "contract.signedAt")
    @Mapping(target = "convertedBy", source = "conversion.convertedBy")
    @Mapping(target = "convertedAt", source = "conversion.convertedAt")
    LeadConversionResponse toResponse(LeadConversion conversion, Customer customer, Contract contract);
}
