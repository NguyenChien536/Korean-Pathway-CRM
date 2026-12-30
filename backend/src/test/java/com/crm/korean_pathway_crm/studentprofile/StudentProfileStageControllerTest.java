package com.crm.korean_pathway_crm.studentprofile;

import com.crm.korean_pathway_crm.studentprofile.controller.StudentProfileStageController;
import com.crm.korean_pathway_crm.studentprofile.service.StudentProfileStageService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class StudentProfileStageControllerTest {
    @Test
    void routesStageListAndUpdate() throws Exception {
        var service = mock(StudentProfileStageService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new StudentProfileStageController(service)).build();
        UUID id = UUID.randomUUID();
        UUID expected = UUID.randomUUID();
        UUID target = UUID.randomUUID();
        mvc.perform(get("/api/v1/student-profiles/{id}/stages", id)).andExpect(status().isOk());
        mvc.perform(patch("/api/v1/student-profiles/{id}/stage", id)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"expectedVersion\":0,\"expectedStageId\":\"" + expected + "\",\"targetStageId\":\"" + target + "\"}"))
                .andExpect(status().isOk());
        verify(service).getAvailableStages(id);
        verify(service).updateStage(eq(id), argThat(request ->
                expected.equals(request.getExpectedStageId()) && target.equals(request.getTargetStageId())));
    }

    @Test
    void invalidBodiesAreRejectedBeforeService() throws Exception {
        var service = mock(StudentProfileStageService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new StudentProfileStageController(service)).build();
        UUID id = UUID.randomUUID();
        String validIds = "\"expectedStageId\":\"" + id + "\",\"targetStageId\":\"" + id + "\"";
        for (String body : new String[] {"{}", "{\"expectedVersion\":0,\"expectedStageId\":\"" + id + "\"}",
                "{\"targetStageId\":\"" + id + "\"}", "{\"expectedVersion\":0,\"expectedStageId\":\"bad\",\"targetStageId\":\"" + id + "\"}",
                "{" + validIds + ",\"reason\":\"" + "x".repeat(1001) + "\"}"}) {
            mvc.perform(patch("/api/v1/student-profiles/{id}/stage", id)
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(service);
    }
}
