package com.crm.korean_pathway_crm.auth.service;

import com.crm.korean_pathway_crm.auth.config.BootstrapAdminProperties;
import com.crm.korean_pathway_crm.role.entity.Role;
import com.crm.korean_pathway_crm.role.enums.RoleStatus;
import com.crm.korean_pathway_crm.role.repository.RoleRepository;
import com.crm.korean_pathway_crm.user.entity.User;
import com.crm.korean_pathway_crm.user.repository.UserRepository;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class BootstrapAdminServiceTest {
    private final UserRepository users = mock(UserRepository.class);
    private final RoleRepository roles = mock(RoleRepository.class);
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final BootstrapAdminProperties properties = new BootstrapAdminProperties();
    private ValidatorFactory factory;
    private BootstrapAdminService service;
    private Role role;

    @BeforeEach
    void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        properties.setUsername("render_admin");
        properties.setEmail("admin@example.test");
        properties.setFullName("Render Administrator");
        properties.setPassword("TestOnlyPassword123!");
        role = Role.builder().id(UUID.randomUUID()).code("SYSTEM_ADMIN").isSystem(true).build();
        service = new BootstrapAdminService(properties, users, roles, encoder, factory.getValidator());
    }

    @AfterEach
    void closeValidator() { factory.close(); }

    @Test
    void createsFirstAdministratorWithBcryptAndServerAuditFields() {
        when(roles.findByCodeForUpdate("SYSTEM_ADMIN")).thenReturn(Optional.of(role));
        properties.setUsername(" render_admin ");
        properties.setEmail("ADMIN@EXAMPLE.TEST");
        properties.setFullName(" Render Administrator ");
        service.initialize();

        var captured = ArgumentCaptor.forClass(User.class);
        verify(users).saveAndFlush(captured.capture());
        User saved = captured.getValue();
        assertThat(saved.getUsername()).isEqualTo("render_admin");
        assertThat(saved.getEmail()).isEqualTo("admin@example.test");
        assertThat(saved.getFullName()).isEqualTo("Render Administrator");
        assertThat(encoder.matches(properties.getPassword(), saved.getPasswordHash())).isTrue();
        assertThat(saved.getPasswordHash()).isNotEqualTo(properties.getPassword());
        assertThat(saved.getRole()).isSameAs(role);
        assertThat(saved.isActive()).isTrue();
        assertThat(saved.getPasswordChangedAt()).isEqualTo(saved.getCreatedAt()).isEqualTo(saved.getUpdatedAt());
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(saved.getCreatedBy()).isNull();
        assertThat(saved.getUpdatedBy()).isNull();
    }

    @Test
    void existingActiveAdminPreventsAnyIdentityOrPasswordChange() {
        when(roles.findByCodeForUpdate("SYSTEM_ADMIN")).thenReturn(Optional.of(role));
        when(users.countActiveByRoleCode("SYSTEM_ADMIN")).thenReturn(1L);
        service.initialize();
        verify(users, only()).countActiveByRoleCode("SYSTEM_ADMIN");
    }

    @Test
    void neverPromotesAnExistingUserWithTheRequestedUsername() {
        when(roles.findByCodeForUpdate("SYSTEM_ADMIN")).thenReturn(Optional.of(role));
        when(users.existsByUsernameIgnoreCase("render_admin")).thenReturn(true);
        assertThatThrownBy(service::initialize).isInstanceOf(IllegalStateException.class);
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void refusesEmailCollisionInsteadOfModifyingTheExistingAccount() {
        when(roles.findByCodeForUpdate("SYSTEM_ADMIN")).thenReturn(Optional.of(role));
        when(users.existsByEmailIgnoreCase("admin@example.test")).thenReturn(true);
        assertThatThrownBy(service::initialize).isInstanceOf(IllegalStateException.class);
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void refusesMissingInactiveOrNonSystemAdminRole() {
        when(roles.findByCodeForUpdate("SYSTEM_ADMIN")).thenReturn(Optional.empty());
        assertThatThrownBy(service::initialize).isInstanceOf(IllegalStateException.class);
        role.setStatus(RoleStatus.INACTIVE);
        when(roles.findByCodeForUpdate("SYSTEM_ADMIN")).thenReturn(Optional.of(role));
        assertThatThrownBy(service::initialize).isInstanceOf(IllegalStateException.class);
        role.setStatus(RoleStatus.ACTIVE);
        role.setSystem(false);
        assertThatThrownBy(service::initialize).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(users);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "short", "password123!", "PASSWORD123!", "PasswordOnly!", "Password123"})
    void rejectsInvalidPasswordWithoutLeakingItInTheException(String password) {
        properties.setPassword(password);
        assertThatThrownBy(service::initialize).isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("Invalid bootstrap admin configuration.");
        verifyNoInteractions(users, roles);
    }

    @Test
    void rejectsPasswordOverBcryptByteLimitEvenWhenCharacterLengthIsValid() {
        properties.setPassword("Aa1!" + "é".repeat(35));
        assertThatThrownBy(service::initialize).isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining(properties.getPassword());
        verifyNoInteractions(users, roles);
    }

    @Test
    void rejectsMissingIdentityAndInvalidEmail() {
        properties.setUsername(null);
        assertThatThrownBy(service::initialize).isInstanceOf(IllegalStateException.class);
        properties.setUsername("render_admin");
        properties.setEmail("invalid-email");
        assertThatThrownBy(service::initialize).isInstanceOf(IllegalStateException.class);
        properties.setEmail("admin@example.test");
        properties.setFullName(" a ");
        assertThatThrownBy(service::initialize).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(users, roles);
    }
}
