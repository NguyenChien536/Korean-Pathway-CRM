package com.crm.korean_pathway_crm.customer;

import com.crm.korean_pathway_crm.customer.controller.CustomerController;
import com.crm.korean_pathway_crm.customer.dto.response.CustomerResponse;
import com.crm.korean_pathway_crm.customer.service.CustomerService;
import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.exception.ErrorCode;
import com.crm.korean_pathway_crm.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.UUID;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CustomerControllerTest {
    private CustomerService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(CustomerService.class);
        mvc = MockMvcBuilders.standaloneSetup(new CustomerController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void detailUsesCustomerIdAndReturnsApiResponseWithoutSensitivePersonFields() throws Exception {
        UUID customerId = UUID.randomUUID();
        CustomerResponse response = new CustomerResponse();
        response.setId(customerId);
        response.setFullName("Nguyễn Văn An");
        when(service.getCustomerById(customerId)).thenReturn(response);
        mvc.perform(get("/api/v1/customers/{customerId}", customerId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1000))
                .andExpect(jsonPath("$.result.id").value(customerId.toString()))
                .andExpect(jsonPath("$.result.fullName").value("Nguyễn Văn An"))
                .andExpect(jsonPath("$.result.identityNumberEncrypted").doesNotExist())
                .andExpect(jsonPath("$.result.person").doesNotExist());
        verify(service).getCustomerById(customerId);
    }

    @Test
    void invalidUuidIsRejectedBeforeCallingService() throws Exception {
        mvc.perform(get("/api/v1/customers/not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCode.INVALID_PARAMETER.getCode()));
        verifyNoInteractions(service);
    }

    @Test
    void inaccessibleCustomerReturnsNotFoundEnvelope() throws Exception {
        UUID customerId = UUID.randomUUID();
        when(service.getCustomerById(customerId)).thenThrow(new AppException(ErrorCode.CUSTOMER_NOT_FOUND));
        mvc.perform(get("/api/v1/customers/{customerId}", customerId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(ErrorCode.CUSTOMER_NOT_FOUND.getCode()))
                .andExpect(jsonPath("$.result").doesNotExist());
    }

    @Test
    void listBindsQueryParametersAndRejectsInvalidSize() throws Exception {
        mvc.perform(get("/api/v1/customers").param("search", "An")
                        .param("status", "ACTIVE").param("page", "1").param("size", "20"))
                .andExpect(status().isOk());
        verify(service).getCustomers(argThat(filter -> "An".equals(filter.getSearch())
                && filter.getStatus() != null && filter.getPage() == 1 && filter.getSize() == 20));
        mvc.perform(get("/api/v1/customers").param("size", "101"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void patchBindsAllowedFields() throws Exception {
        UUID id = UUID.randomUUID();
        mvc.perform(patch("/api/v1/customers/{customerId}", id)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"expectedPersonVersion\":0,\"expectedVersion\":0,\"fullName\":\"Nguyễn Văn An\",\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk());
        verify(service).updateCustomer(eq(id), argThat(request ->
                "Nguyễn Văn An".equals(request.getFullName()) && request.getStatus() != null));
    }
}
