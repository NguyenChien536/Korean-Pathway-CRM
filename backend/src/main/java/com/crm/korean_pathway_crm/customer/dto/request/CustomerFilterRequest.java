package com.crm.korean_pathway_crm.customer.dto.request;

import com.crm.korean_pathway_crm.common.dto.BaseFilterRequest;
import com.crm.korean_pathway_crm.customer.enums.CustomerStatus;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

@Getter
@Setter
public class CustomerFilterRequest extends BaseFilterRequest {
    private CustomerStatus status;
    private UUID assignedTo;
}
