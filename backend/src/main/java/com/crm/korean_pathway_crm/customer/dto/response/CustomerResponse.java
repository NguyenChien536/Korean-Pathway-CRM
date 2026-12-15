package com.crm.korean_pathway_crm.customer.dto.response;

import com.crm.korean_pathway_crm.customer.enums.CustomerStatus;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.UUID;

@Getter
@Setter
public class CustomerResponse {
    private UUID id;
    private Long version;
    private Long personVersion;
    private UUID personId;
    private String customerNumber;
    private String fullName;
    private String phone;
    private String email;
    private CustomerStatus status;
    private UUID assignedTo;
    private LocalDateTime becameCustomerAt;
    private UUID createdBy;
    private LocalDateTime createdAt;
    private UUID updatedBy;
    private LocalDateTime updatedAt;
}
