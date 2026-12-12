package com.crm.korean_pathway_crm.customer.controller;

import com.crm.korean_pathway_crm.customer.dto.response.CustomerResponse;
import com.crm.korean_pathway_crm.customer.dto.request.CustomerFilterRequest;
import com.crm.korean_pathway_crm.customer.dto.request.CustomerUpdateRequest;
import com.crm.korean_pathway_crm.common.dto.PageResponse;
import jakarta.validation.Valid;
import com.crm.korean_pathway_crm.customer.service.CustomerService;
import com.crm.korean_pathway_crm.user.dto.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/customers")
@RequiredArgsConstructor
public class CustomerController {
    private final CustomerService customerService;

    @GetMapping
    public ApiResponse<PageResponse<CustomerResponse>> getCustomers(@Valid @ModelAttribute CustomerFilterRequest request) {
        return ApiResponse.<PageResponse<CustomerResponse>>builder()
                .result(customerService.getCustomers(request)).build();
    }

    @GetMapping("/{customerId}")
    public ApiResponse<CustomerResponse> getCustomerById(@PathVariable UUID customerId) {
        return ApiResponse.<CustomerResponse>builder()
                .result(customerService.getCustomerById(customerId)).build();
    }

    @PatchMapping("/{customerId}")
    public ApiResponse<CustomerResponse> updateCustomer(@PathVariable UUID customerId,
                                                       @Valid @RequestBody CustomerUpdateRequest request) {
        return ApiResponse.<CustomerResponse>builder()
                .result(customerService.updateCustomer(customerId, request)).build();
    }
}
