package com.crm.korean_pathway_crm.customer.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import com.crm.korean_pathway_crm.customer.enums.CustomerStatus;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class CustomerUpdateRequest {
    // Phiên bản nhận từ màn hình đọc dữ liệu, không tự tăng ở client.
    @NotNull
    @PositiveOrZero
    private Long expectedVersion;

    // Tên và contact thuộc Person dùng chung, có version độc lập với Customer.
    @NotNull
    @PositiveOrZero
    private Long expectedPersonVersion;

    @Size(max = 200)
    private String fullName;
    @Size(max = 30)
    private String phone;
    @Email
    @Size(max = 255)
    private String email;
    private CustomerStatus status;
}
