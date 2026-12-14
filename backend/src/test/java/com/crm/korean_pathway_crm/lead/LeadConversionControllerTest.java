package com.crm.korean_pathway_crm.lead;

import com.crm.korean_pathway_crm.lead.controller.LeadConversionController;
import com.crm.korean_pathway_crm.lead.service.LeadConversionService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class LeadConversionControllerTest {
    @Test
    void convertRoutePassesSignedContractToService() throws Exception {
        LeadConversionService service = mock(LeadConversionService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new LeadConversionController(service)).build();
        UUID leadId = UUID.randomUUID();
        mvc.perform(post("/api/v1/leads/{leadId}/convert", leadId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":0,\"contractNumber\":\"HD-001\",\"contractSignedAt\":\"2026-01-15T02:00:00\"}"))
                .andExpect(status().isOk());
        verify(service).convert(eq(leadId), argThat(request -> "HD-001".equals(request.getContractNumber())
                && request.getContractSignedAt() != null));
    }

    @Test
    void missingContractEvidenceIsRejectedBeforeService() throws Exception {
        LeadConversionService service = mock(LeadConversionService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new LeadConversionController(service)).build();
        for (String body : new String[]{"{}", "{\"contractNumber\":\"HD-001\"}",
                "{\"contractNumber\":\"  \",\"contractSignedAt\":\"2026-01-15T02:00:00\"}"}) {
            mvc.perform(post("/api/v1/leads/{leadId}/convert", UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(service);
    }
}
