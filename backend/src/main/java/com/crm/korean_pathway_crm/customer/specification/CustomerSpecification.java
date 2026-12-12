package com.crm.korean_pathway_crm.customer.specification;

import com.crm.korean_pathway_crm.customer.dto.request.CustomerFilterRequest;
import com.crm.korean_pathway_crm.customer.entity.Customer;
import com.crm.korean_pathway_crm.person.entity.Person;
import com.crm.korean_pathway_crm.person.entity.PersonContact;
import com.crm.korean_pathway_crm.person.enums.PersonContactType;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class CustomerSpecification {
    private CustomerSpecification() {}

    public static Specification<Customer> of(CustomerFilterRequest filter, UUID actorId, boolean canReadAll) {
        return (root, query, cb) -> {
            List<Predicate> conditions = new ArrayList<>();
            // Lọc trong DB trước khi tính totalElements để không lộ số lượng Customer ngoài phạm vi.
            if (!canReadAll) conditions.add(cb.equal(root.get("assignedTo"), actorId));
            if (filter.getAssignedTo() != null) conditions.add(cb.equal(root.get("assignedTo"), filter.getAssignedTo()));
            if (filter.getStatus() != null) conditions.add(cb.equal(root.get("status"), filter.getStatus()));

            Subquery<UUID> activePersons = query.subquery(UUID.class);
            Root<Person> activePerson = activePersons.from(Person.class);
            activePersons.select(activePerson.get("id")).where(cb.isNull(activePerson.get("deletedAt")));
            conditions.add(root.get("personId").in(activePersons));

            if (StringUtils.hasText(filter.getSearch())) {
                String term = filter.getSearch().strip().toLowerCase(Locale.ROOT);
                String pattern = "%" + escapeLike(term) + "%";
                Subquery<UUID> personMatches = query.subquery(UUID.class);
                Root<Person> person = personMatches.from(Person.class);
                personMatches.select(person.get("id")).where(cb.isNull(person.get("deletedAt")),
                        cb.like(cb.lower(person.get("fullName")), pattern, '\\'));
                Subquery<UUID> contactMatches = query.subquery(UUID.class);
                Root<PersonContact> contact = contactMatches.from(PersonContact.class);
                Predicate contactValue = cb.or(
                        cb.like(cb.lower(contact.get("value")), pattern, '\\'),
                        cb.like(cb.lower(contact.get("normalizedValue")), pattern, '\\'));
                if (term.matches("0[0-9]+")) {
                    contactValue = cb.or(contactValue, cb.like(cb.lower(contact.get("normalizedValue")),
                            "%" + escapeLike("+84" + term.substring(1)) + "%", '\\'));
                }
                contactMatches.select(contact.get("person").get("id")).where(
                        contact.get("contactType").in(PersonContactType.PHONE, PersonContactType.EMAIL), contactValue);
                conditions.add(cb.or(cb.like(cb.lower(root.get("customerNumber")), pattern, '\\'),
                        root.get("personId").in(personMatches), root.get("personId").in(contactMatches)));
            }
            return cb.and(conditions.toArray(Predicate[]::new));
        };
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
