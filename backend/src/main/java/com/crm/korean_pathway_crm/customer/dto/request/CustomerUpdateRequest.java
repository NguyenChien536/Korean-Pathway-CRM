package com.crm.korean_pathway_crm.customer.dto.request;

import com.crm.korean_pathway_crm.customer.enums.CustomerStatus;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class CustomerUpdateRequest {
    @Size(max = 200)
    private String fullName;
    @Size(max = 30)
    private String phone;
    @Email
    @Size(max = 255)
    private String email;
    private CustomerStatus status;
}
