package com.crm.korean_pathway_crm.studentprofile;

import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.exception.ErrorCode;
import com.crm.korean_pathway_crm.exception.GlobalExceptionHandler;
import com.crm.korean_pathway_crm.studentprofile.controller.StudentProfileStatusController;
import com.crm.korean_pathway_crm.studentprofile.dto.response.StudentProfileResponse;
import com.crm.korean_pathway_crm.studentprofile.enums.StudentProfileStatus;
import com.crm.korean_pathway_crm.studentprofile.service.StudentProfileStatusService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class StudentProfileStatusControllerTest {
    @Test
    void bindsStatusRequestAndWrapsResponse() throws Exception {
        var service = mock(StudentProfileStatusService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new StudentProfileStatusController(service)).build();
        UUID id = UUID.randomUUID();
        var result = new StudentProfileResponse();
        result.setId(id);
        result.setStatus(StudentProfileStatus.ON_HOLD);
        when(service.updateStatus(eq(id), any())).thenReturn(result);
        mvc.perform(patch("/api/v1/student-profiles/{id}/status", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expectedStatus":"OPEN","targetStatus":"ON_HOLD","reason":"Chờ giấy tờ"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.id").value(id.toString()))
                .andExpect(jsonPath("$.result.status").value("ON_HOLD"));
        verify(service).updateStatus(eq(id), argThat(request ->
                request.getExpectedStatus() == StudentProfileStatus.OPEN
                        && request.getTargetStatus() == StudentProfileStatus.ON_HOLD
                        && "Chờ giấy tờ".equals(request.getReason())));
    }

    @Test
    void invalidRequestReturns400BeforeService() throws Exception {
        var service = mock(StudentProfileStatusService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new StudentProfileStatusController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        for (String body : new String[] {"{}", "{\"expectedStatus\":\"OPEN\"}", "{\"targetStatus\":\"ON_HOLD\"}",
                "{\"expectedStatus\":\"OPEN\",\"targetStatus\":\"UNKNOWN\"}",
                "{\"expectedStatus\":\"OPEN\",\"targetStatus\":\"ON_HOLD\",\"reason\":\"" + "x".repeat(1001) + "\"}"}) {
            mvc.perform(patch("/api/v1/student-profiles/{id}/status", UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(service);
    }

    @Test
    void businessErrorsUseExistingErrorContract() throws Exception {
        var service = mock(StudentProfileStatusService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new StudentProfileStatusController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        when(service.updateStatus(any(), any())).thenThrow(new AppException(ErrorCode.PROFILE_HOLD_REASON_REQUIRED));
        mvc.perform(patch("/api/v1/student-profiles/{id}/status", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedStatus\":\"OPEN\",\"targetStatus\":\"ON_HOLD\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(7009));
    }
}
