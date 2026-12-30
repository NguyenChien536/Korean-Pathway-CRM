package com.crm.korean_pathway_crm.person.service;

import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.exception.ErrorCode;
import com.crm.korean_pathway_crm.person.entity.Person;
import com.crm.korean_pathway_crm.person.entity.PersonContact;
import com.crm.korean_pathway_crm.person.enums.PersonContactType;
import com.crm.korean_pathway_crm.person.repository.PersonContactRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class PersonContactService {
    private final PersonContactRepository personContactRepository;
    private final PhoneNormalizer phoneNormalizer;
    private final EntityManager entityManager;
    private final JdbcTemplate jdbc;

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockPhoneForLeadIntake(String phone) {
        String normalized = phoneNormalizer.normalize(phone);
        // Hai luồng tạo Lead cùng số phải chờ nhau trước khi tìm Person.
        // Khóa theo transaction nên PostgreSQL tự nhả khi commit hoặc rollback.
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
                result -> { }, "lead-intake:" + normalized);
    }

    @Transactional(readOnly = true)
    public List<PersonContact> findByPhone(String phone) {
        String normalizedPhone = phoneNormalizer.normalize(phone);
        return personContactRepository.findAllByContactTypeAndNormalizedValue(
                PersonContactType.PHONE, normalizedPhone);
    }

    @Transactional(readOnly = true)
    public List<PersonContact> findByPersonAndType(UUID personId, PersonContactType type) {
        return personContactRepository.findAllByPersonIdAndContactTypeOrderByPrimaryDescCreatedAtAscIdAsc(personId, type);
    }

    @Transactional(readOnly = true)
    public String findFirstValue(UUID personId, PersonContactType type) {
        // Repository ưu tiên contact chính, rồi đến thời gian tạo và ID để thứ tự ổn định.
        // Dùng chung cho các response; service gọi hàm này phải kiểm tra phạm vi dữ liệu trước.
        return findByPersonAndType(personId, type).stream().findFirst()
                .map(contact -> type == PersonContactType.PHONE
                        ? contact.getNormalizedValue() : contact.getValue())
                .orElse(null);
    }

    @Transactional
    public void updatePreferredContact(Person person, PersonContactType type, String rawValue) {
        if (person == null || type == null || rawValue == null || rawValue.isBlank()
                || (type != PersonContactType.PHONE && type != PersonContactType.EMAIL)) {
            throw new AppException(ErrorCode.INVALID_REQUEST);
        }
        String value = rawValue.strip();
        // Khóa Person trước khi chọn/sửa contact để mọi luồng ghi cùng dùng một thứ tự khóa.
        person = lockPerson(person);
        String normalized = type == PersonContactType.PHONE
                ? phoneNormalizer.normalize(value) : value.toLowerCase(Locale.ROOT);
        // Chỉ sửa contact đang được hiển thị; các contact khác của Person vẫn được giữ.
        List<PersonContact> existing = findByPersonAndType(person.getId(), type);
        if (existing.isEmpty()) {
            create(person, type, value, normalized);
        } else {
            PersonContact preferred = existing.get(0);
            boolean changed = !normalized.equals(preferred.getNormalizedValue());
            boolean valueChanged = changed || !value.equals(preferred.getValue());
            preferred.setValue(value);
            preferred.setNormalizedValue(normalized);
            // Chỉ bỏ xác minh khi chính số/email được thay bằng giá trị khác.
            if (changed) {
                preferred.setVerified(false);
                preferred.setVerifiedAt(null);
            }
            personContactRepository.save(preferred);
            if (valueChanged) touchPerson(person);
        }
    }

    @Transactional(readOnly = true)
    public List<PersonContact> findPhonesAndEmailsForPersons(Collection<UUID> personIds) {
        return personContactRepository
                .findAllByPersonIdInAndContactTypeInOrderByPersonIdAscContactTypeAscPrimaryDescCreatedAtAscIdAsc(
                        personIds, List.of(PersonContactType.PHONE, PersonContactType.EMAIL));
    }

    // PHONE accepts raw input and applies the shared normalizer before lookup.
    @Transactional(readOnly = true)
    public List<PersonContact> findByTypeAndNormalizedValue(
            PersonContactType contactType, String normalizedValue) {
        if (contactType == null || !StringUtils.hasText(normalizedValue)) {
            throw new AppException(ErrorCode.INVALID_REQUEST);
        }
        String lookupValue = contactType == PersonContactType.PHONE
                ? phoneNormalizer.normalize(normalizedValue)
                : normalizedValue.trim();
        return personContactRepository.findAllByContactTypeAndNormalizedValue(contactType, lookupValue);
    }

    @Transactional
    public PersonContact createPhone(Person person, String phone) {
        phoneNormalizer.normalize(phone);
        return create(person, PersonContactType.PHONE, phone, null);
    }

    @Transactional
    public PersonContact create(
            Person person,
            PersonContactType contactType,
            String value,
            String normalizedValue
    ) {
        if (person == null || contactType == null || !StringUtils.hasText(value)
                || (contactType != PersonContactType.PHONE && !StringUtils.hasText(normalizedValue))) {
            throw new AppException(ErrorCode.INVALID_REQUEST);
        }

        String canonicalValue;
        if (contactType == PersonContactType.PHONE) {
            canonicalValue = phoneNormalizer.normalize(value);
            if (normalizedValue != null
                    && !canonicalValue.equals(phoneNormalizer.normalize(normalizedValue))) {
                throw new AppException(ErrorCode.INVALID_REQUEST);
            }
        } else {
            canonicalValue = normalizedValue.trim();
        }

        person = lockPerson(person);
        PersonContact contact = PersonContact.builder()
                .person(person)
                .contactType(contactType)
                .value(value.trim())
                .normalizedValue(canonicalValue)
                .build();
        PersonContact saved = personContactRepository.save(contact);
        touchPerson(person);
        return saved;
    }

    private void touchPerson(Person person) {
        // Contact là dữ liệu con của Person. Đánh dấu root thay đổi để @Version tăng cả khi chỉ sửa phone/email.
        var now = java.time.LocalDateTime.now(java.time.ZoneOffset.UTC);
        person.setUpdatedAt(now.equals(person.getUpdatedAt()) ? now.plusNanos(1) : now);
    }

    private Person lockPerson(Person supplied) {
        if (supplied.getId() == null) throw new AppException(ErrorCode.INVALID_REQUEST);
        // Caller có thể truyền entity detached. Đọc root đang được quản lý thay vì merge dữ liệu cũ.
        // Flush hỗ trợ cả Person vừa được tạo trong transaction hiện tại.
        entityManager.flush();
        Person person = entityManager.find(Person.class, supplied.getId(), LockModeType.PESSIMISTIC_WRITE);
        if (person == null || person.getDeletedAt() != null) {
            throw new AppException(ErrorCode.PERSON_NOT_FOUND);
        }
        return person;
    }
}
