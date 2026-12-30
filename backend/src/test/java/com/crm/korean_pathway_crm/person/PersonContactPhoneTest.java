package com.crm.korean_pathway_crm.person;

import com.crm.korean_pathway_crm.person.entity.Person;
import com.crm.korean_pathway_crm.person.entity.PersonContact;
import com.crm.korean_pathway_crm.person.enums.PersonContactType;
import com.crm.korean_pathway_crm.person.repository.PersonContactRepository;
import com.crm.korean_pathway_crm.person.service.PersonContactService;
import com.crm.korean_pathway_crm.person.service.PhoneNormalizer;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PersonContactPhoneTest {
    private final PersonContactRepository repository = mock(PersonContactRepository.class);
    private final EntityManager entityManager = mock(EntityManager.class);
    private final PersonContactService service = new PersonContactService(repository, new PhoneNormalizer(), entityManager,
            mock(JdbcTemplate.class));

    @Test
    void firstContactUsesCanonicalPhoneAndKeepsDisplayEmail() {
        UUID personId = UUID.randomUUID();
        when(repository.findAllByPersonIdAndContactTypeOrderByPrimaryDescCreatedAtAscIdAsc(personId, PersonContactType.PHONE))
                .thenReturn(List.of(PersonContact.builder().value("0912345678").normalizedValue("+84912345678").build()));
        when(repository.findAllByPersonIdAndContactTypeOrderByPrimaryDescCreatedAtAscIdAsc(personId, PersonContactType.EMAIL))
                .thenReturn(List.of(PersonContact.builder().value("An@example.com").normalizedValue("an@example.com").build()));
        assertThat(service.findFirstValue(personId, PersonContactType.PHONE)).isEqualTo("+84912345678");
        assertThat(service.findFirstValue(personId, PersonContactType.EMAIL)).isEqualTo("An@example.com");
        assertThat(service.findFirstValue(UUID.randomUUID(), PersonContactType.PHONE)).isNull();
    }

    @Test
    void searchAndSaveUseTheSameCanonicalPhone() {
        Person person = Person.builder().id(UUID.randomUUID()).fullName("Nguyen Van A").build();
        when(entityManager.find(Person.class, person.getId(), LockModeType.PESSIMISTIC_WRITE)).thenReturn(person);
        when(repository.save(any(PersonContact.class))).thenAnswer(call -> call.getArgument(0));

        PersonContact saved = service.createPhone(person, "0912345678");
        assertThat(saved.getValue()).isEqualTo("0912345678");
        assertThat(saved.getNormalizedValue()).isEqualTo("+84912345678");

        when(repository.findAllByContactTypeAndNormalizedValue(
                PersonContactType.PHONE, "+84912345678")).thenReturn(List.of(saved));
        assertThat(service.findByPhone("+84912345678")).containsExactly(saved);
        verify(repository).findAllByContactTypeAndNormalizedValue(
                PersonContactType.PHONE, saved.getNormalizedValue());
    }
}
