package com.crm.korean_pathway_crm.integration.dto.response;

import java.util.UUID;

public record MockLeadWebhookResponse(UUID eventId, boolean duplicate) {
}
