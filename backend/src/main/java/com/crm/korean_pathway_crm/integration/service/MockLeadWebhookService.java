package com.crm.korean_pathway_crm.integration.service;

import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.exception.ErrorCode;
import com.crm.korean_pathway_crm.integration.dto.request.MockLeadWebhookRequest;
import com.crm.korean_pathway_crm.integration.dto.response.MockLeadWebhookResponse;
import com.crm.korean_pathway_crm.integration.repository.IntegrationEventRepository;
import com.crm.korean_pathway_crm.person.service.PhoneNormalizer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class MockLeadWebhookService {
    private static final String PROVIDER = "MOCK";

    private final IntegrationEventRepository repository;
    private final PhoneNormalizer phoneNormalizer;
    private final JsonMapper json;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MockLeadWebhookResponse receive(MockLeadWebhookRequest request) {
        String accountId = request.accountId().strip();
        String externalKey = request.externalKey().strip();
        String metadata = json.writeValueAsString(Map.of(
                "fullName", request.fullName().strip(),
                "phone", phoneNormalizer.normalize(request.phone())
        ));

        UUID newId = UUID.randomUUID();
        if (repository.insertIfAbsent(newId, PROVIDER, accountId, externalKey, metadata) == 1) {
            return new MockLeadWebhookResponse(newId, false);
        }

        // Khi hai request đến cùng lúc, câu SELECT mới thấy dòng mà giao dịch kia vừa commit.
        IntegrationEventRepository.ExistingEvent existing = repository
                .findExistingEvent(PROVIDER, accountId, externalKey, metadata)
                .filter(IntegrationEventRepository.ExistingEvent::sameMetadata)
                .orElseThrow(() -> new AppException(ErrorCode.DATA_CONFLICT));
        return new MockLeadWebhookResponse(existing.id(), true);
    }
}
