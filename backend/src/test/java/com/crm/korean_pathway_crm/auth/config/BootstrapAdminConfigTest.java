package com.crm.korean_pathway_crm.auth.config;

import com.crm.korean_pathway_crm.auth.service.BootstrapAdminService;
import com.crm.korean_pathway_crm.role.repository.RoleRepository;
import com.crm.korean_pathway_crm.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class BootstrapAdminConfigTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(ApplicationInitConfig.class)
            .withBean(PasswordEncoder.class, () -> mock(PasswordEncoder.class))
            .withBean(RoleRepository.class, () -> mock(RoleRepository.class))
            .withBean(UserRepository.class, () -> mock(UserRepository.class))
            .withBean(BootstrapAdminService.class, () -> mock(BootstrapAdminService.class));

    @Test
    void defaultProfileHasNoBootstrapRunnerWithoutExplicitOptIn() {
        context.run(application -> {
            assertThat(application).hasNotFailed().doesNotHaveBean(ApplicationRunner.class);
            verifyNoInteractions(application.getBean(BootstrapAdminService.class));
        });
    }

    @Test
    void explicitOptInRegistersRunnerOutsideDev() {
        context.withPropertyValues("app.bootstrap-admin.enabled=true").run(application -> {
            assertThat(application).hasSingleBean(ApplicationRunner.class).hasBean("bootstrapAdminRunner");
            application.getBean(ApplicationRunner.class).run(null);
            verify(application.getBean(BootstrapAdminService.class)).initialize();
        });
    }

    @Test
    void devKeepsItsLocalDemoRunnerByDefault() {
        context.withPropertyValues("spring.profiles.active=dev").run(application ->
                assertThat(application).hasSingleBean(ApplicationRunner.class).hasBean("applicationRunner"));
    }

    @Test
    void explicitBootstrapReplacesDemoRunnerEvenOnDev() {
        context.withPropertyValues("spring.profiles.active=dev", "app.bootstrap-admin.enabled=true")
                .run(application -> assertThat(application).hasSingleBean(ApplicationRunner.class)
                        .hasBean("bootstrapAdminRunner").doesNotHaveBean("applicationRunner"));
    }
}
