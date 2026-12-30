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
import java.time.LocalDateTime;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class StudentProfileStatusControllerTest {
    @Test
    void bindsCompletionAndReturnsServerClosingTime() throws Exception {
        var service = mock(StudentProfileStatusService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new StudentProfileStatusController(service)).build();
        UUID id = UUID.randomUUID();
        UUID stage = UUID.randomUUID();
        var result = new StudentProfileResponse();
        result.setId(id);
        result.setStatus(StudentProfileStatus.COMPLETED);
        result.setClosedAt(LocalDateTime.of(2026, 12, 13, 10, 0));
        when(service.complete(eq(id), any())).thenReturn(result);

        mvc.perform(patch("/api/v1/student-profiles/{id}/complete", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expectedVersion":0,"expectedStatus":"OPEN","expectedStageId":"%s","reason":"Đã xác nhận bay"}
                                """.formatted(stage)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.status").value("COMPLETED"))
                .andExpect(jsonPath("$.result.closedAt").value("2026-12-13T10:00:00"));
        verify(service).complete(eq(id), argThat(request ->
                request.getExpectedStatus() == StudentProfileStatus.OPEN
                        && stage.equals(request.getExpectedStageId())
                        && "Đã xác nhận bay".equals(request.getReason())));
    }

    @Test
    void completionAllowsOmittedReasonAndRejectsMalformedInputBeforeService() throws Exception {
        var service = mock(StudentProfileStatusService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new StudentProfileStatusController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        UUID id = UUID.randomUUID();
        UUID stage = UUID.randomUUID();
        String valid = "{\"expectedVersion\":0,\"expectedStatus\":\"OPEN\",\"expectedStageId\":\"" + stage + "\"}";
        mvc.perform(patch("/api/v1/student-profiles/{id}/complete", id)
                        .contentType(MediaType.APPLICATION_JSON).content(valid))
                .andExpect(status().isOk());
        verify(service).complete(eq(id), argThat(request -> request.getReason() == null));
        clearInvocations(service);
        for (String invalid : new String[] {"{}", "{\"expectedVersion\":0,\"expectedStatus\":\"OPEN\"}",
                valid.replace("\"expectedVersion\":0,", ""),
                valid.replace("\"expectedVersion\":0", "\"expectedVersion\":-1"),
                valid.replace("OPEN", "UNKNOWN"), valid.replace(stage.toString(), "bad-uuid"),
                "{\"expectedVersion\":0,\"expectedStageId\":\"" + stage + "\"}",
                valid.substring(0, valid.length() - 1) + ",\"reason\":\"" + "x".repeat(1001) + "\"}"}) {
            mvc.perform(patch("/api/v1/student-profiles/{id}/complete", id)
                            .contentType(MediaType.APPLICATION_JSON).content(invalid))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(service);
    }

    @Test
    void completionErrorsKeepHttpAndApplicationErrorContract() throws Exception {
        var service = mock(StudentProfileStatusService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new StudentProfileStatusController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        for (ErrorCode error : new ErrorCode[] {ErrorCode.PROFILE_COMPLETE_NOT_ALLOWED,
                ErrorCode.PROFILE_COMPLETE_STAGE_UNAVAILABLE, ErrorCode.CONCURRENT_MODIFICATION,
                ErrorCode.PROFILE_NOT_FOUND}) {
            doThrow(new AppException(error)).when(service).complete(any(), any());
            mvc.perform(patch("/api/v1/student-profiles/{id}/complete", UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"expectedVersion\":0,\"expectedStatus\":\"OPEN\",\"expectedStageId\":\"" + UUID.randomUUID() + "\"}"))
                    .andExpect(status().is(error.getHttpStatus().value()))
                    .andExpect(jsonPath("$.code").value(error.getCode()));
        }
    }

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
                                {"expectedVersion":0,"expectedStatus":"OPEN","targetStatus":"ON_HOLD","reason":"Chờ giấy tờ"}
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
        for (String body : new String[] {"{}", "{\"expectedVersion\":0,\"expectedStatus\":\"OPEN\"}", "{\"targetStatus\":\"ON_HOLD\"}",
                "{\"expectedVersion\":0,\"expectedStatus\":\"OPEN\",\"targetStatus\":\"UNKNOWN\"}",
                "{\"expectedVersion\":0,\"expectedStatus\":\"OPEN\",\"targetStatus\":\"ON_HOLD\",\"reason\":\"" + "x".repeat(1001) + "\"}"}) {
            mvc.perform(patch("/api/v1/student-profiles/{id}/status", UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(service);
    }

    @Test
    void bindsCancelRequestAndWrapsCancelledProfile() throws Exception {
        var service = mock(StudentProfileStatusService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new StudentProfileStatusController(service)).build();
        UUID id = UUID.randomUUID();
        UUID stageId = UUID.randomUUID();
        var result = new StudentProfileResponse();
        result.setId(id);
        result.setStatus(StudentProfileStatus.CANCELLED);
        when(service.cancel(eq(id), any())).thenReturn(result);

        mvc.perform(patch("/api/v1/student-profiles/{id}/cancel", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expectedVersion":0,"expectedStatus":"OPEN","expectedStageId":"%s","reason":"Gia đình xin hủy"}
                                """.formatted(stageId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.id").value(id.toString()))
                .andExpect(jsonPath("$.result.status").value("CANCELLED"));
        verify(service).cancel(eq(id), argThat(request ->
                request.getExpectedStatus() == StudentProfileStatus.OPEN
                        && stageId.equals(request.getExpectedStageId())
                        && "Gia đình xin hủy".equals(request.getReason())));
    }

    @Test
    void invalidCancelRequestReturns400BeforeService() throws Exception {
        var service = mock(StudentProfileStatusService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new StudentProfileStatusController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        String valid = """
                {"expectedVersion":0,"expectedStatus":"OPEN","expectedStageId":"%s","reason":"Gia đình xin hủy"}
                """.formatted(UUID.randomUUID());
        for (String body : new String[] {
                "{}",
                valid.replace("\"OPEN\"", "null"),
                valid.replace("\"OPEN\"", "\"UNKNOWN\""),
                "{\"expectedVersion\":0,\"expectedStatus\":\"OPEN\",\"reason\":\"Gia đình xin hủy\"}",
                valid.replace("Gia đình xin hủy", "   "),
                valid.replace("\"Gia đình xin hủy\"", "null"),
                valid.replace("Gia đình xin hủy", "x".repeat(1001))}) {
            mvc.perform(patch("/api/v1/student-profiles/{id}/cancel", UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(service);
    }

    @Test
    void cancellationConflictUses409AndApplicationErrorCode() throws Exception {
        var service = mock(StudentProfileStatusService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new StudentProfileStatusController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        when(service.cancel(any(), any())).thenThrow(new AppException(ErrorCode.CONCURRENT_MODIFICATION));
        mvc.perform(patch("/api/v1/student-profiles/{id}/cancel", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expectedVersion":0,"expectedStatus":"OPEN","expectedStageId":"%s","reason":"Gia đình xin hủy"}
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(ErrorCode.CONCURRENT_MODIFICATION.getCode()));
    }

    @Test
    void businessErrorsUseExistingErrorContract() throws Exception {
        var service = mock(StudentProfileStatusService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new StudentProfileStatusController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        when(service.updateStatus(any(), any())).thenThrow(new AppException(ErrorCode.PROFILE_HOLD_REASON_REQUIRED));
        mvc.perform(patch("/api/v1/student-profiles/{id}/status", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":0,\"expectedStatus\":\"OPEN\",\"targetStatus\":\"ON_HOLD\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(7009));
    }
}
