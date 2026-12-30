package com.crm.korean_pathway_crm.studentprofile;

import com.crm.korean_pathway_crm.customer.entity.Customer;
import com.crm.korean_pathway_crm.customer.repository.CustomerRepository;
import com.crm.korean_pathway_crm.person.entity.Person;
import com.crm.korean_pathway_crm.person.repository.PersonRepository;
import com.crm.korean_pathway_crm.role.repository.RoleRepository;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileCreationRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileStatusCancelRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileStatusCompleteRequest;
import com.crm.korean_pathway_crm.studentprofile.enums.StudentProfileStatus;
import com.crm.korean_pathway_crm.studentprofile.service.StudentProfileService;
import com.crm.korean_pathway_crm.studentprofile.service.StudentProfileStageService;
import com.crm.korean_pathway_crm.studentprofile.service.StudentProfileStatusService;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileStatusUpdateRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileStageUpdateRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.response.StudentProfileResponse;
import com.crm.korean_pathway_crm.studentprofile.entity.StudentProfile;
import com.crm.korean_pathway_crm.studentprofile.mapper.StudentProfileMapper;
import com.crm.korean_pathway_crm.studentprofile.repository.StudentProfileRepository;
import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.exception.ErrorCode;
import com.crm.korean_pathway_crm.user.entity.User;
import com.crm.korean_pathway_crm.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

// Chỉ chạy với database PostgreSQL riêng cho test; Flyway tạo catalog và các FK/trigger thật.
@SpringBootTest(properties = {
        "spring.datasource.url=${MIGRATION_TEST_DB_URL}",
        "spring.datasource.username=${MIGRATION_TEST_DB_USERNAME}",
        "spring.datasource.password=${MIGRATION_TEST_DB_PASSWORD}",
        "spring.datasource.driver-class-name=org.postgresql.Driver",
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate"
})
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "MIGRATION_TEST_DB_URL", matches = ".+")
class StudentProfilePostgresIntegrationTest {
    @Autowired StudentProfileService service;
    @Autowired StudentProfileStageService stageService;
    @Autowired StudentProfileStatusService statusService;
    @Autowired StudentProfileRepository profiles;
    @MockitoSpyBean StudentProfileMapper mapper;
    @Autowired CustomerRepository customers;
    @Autowired PersonRepository persons;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void createsProfileAndBothHistoriesOnMigratedPostgresSchema() {
        var response = createProfile();
        assertThat(response.getStatus()).isEqualTo(StudentProfileStatus.OPEN);
        assertThat(response.getVisaTypeCode()).isEqualTo("D-4-1");
        assertThat(countHistory(response.getId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from student_profile_status_history where student_profile_id = ?",
                Integer.class, response.getId())).isEqualTo(1);
    }

    private StudentProfileResponse createProfile() {
        String username = "profile_pg_" + UUID.randomUUID();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        User counselor = users.saveAndFlush(User.builder().username(username).email(username + "@test.local")
                .fullName("Counselor test").passwordHash("test-only")
                .role(roles.findByCodeIgnoreCase("COUNSELOR").orElseThrow())
                .createdAt(now).updatedAt(now).build());
        Person person = persons.saveAndFlush(Person.builder().fullName("Nguyễn Văn An").build());
        Customer customer = customers.saveAndFlush(Customer.builder().personId(person.getId())
                .customerNumber("CUS-" + UUID.randomUUID()).assignedTo(counselor.getId()).build());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                counselor.getId().toString(), null, List.of(new SimpleGrantedAuthority("PROFILES.CREATE"))));

        StudentProfileCreationRequest request = new StudentProfileCreationRequest();
        request.setCustomerId(customer.getId());
        request.setVisaTypeCode("D-4-1");
        request.setTargetIntake("2027 Spring");
        return service.create(request);
    }

    @Test
    @Timeout(30)
    void simultaneousMovesFromSameStageHaveOneWinnerAndOneConflict() throws Exception {
        var profile = createProfile();
        UUID translation = targetStage(profile.getPipelineId(), "TRANSLATION");
        UUID submission = targetStage(profile.getPipelineId(), "SCHOOL_SUBMISSION");
        var ready = new CountDownLatch(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> moveAfterBothReady(profile, translation, ready));
            var second = executor.submit(() -> moveAfterBothReady(profile, submission, ready));
            assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("OK", "CONFLICT");
            UUID actual = profiles.findById(profile.getId()).orElseThrow().getStageId();
            assertThat(actual).isIn(translation, submission);
            assertThat(countHistory(profile.getId())).isEqualTo(2);
            assertThat(jdbc.queryForObject(
                    "select to_stage_id from stage_history where student_profile_id = ? and from_stage_id = ?",
                    UUID.class, profile.getId(), profile.getStageId())).isEqualTo(actual);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void failureAfterFlushRollsBackStageAndHistoryTogether() {
        var profile = createProfile();
        loginForUpdate(profile.getCounselorId());
        // Mapper lỗi sau saveAndFlush, kiểm tra bằng transaction mới phải thấy dữ liệu ban đầu.
        doThrow(new IllegalStateException("Simulated response failure")).when(mapper).toResponse(any(StudentProfile.class));
        assertThatThrownBy(() -> stageService.updateStage(profile.getId(),
                change(profile.getStageId(), targetStage(profile.getPipelineId(), "TRANSLATION"))))
                .isInstanceOf(IllegalStateException.class);
        assertThat(profiles.findById(profile.getId()).orElseThrow().getStageId()).isEqualTo(profile.getStageId());
        assertThat(countHistory(profile.getId())).isEqualTo(1);
    }

    @Test
    @Timeout(30)
    void simultaneousHoldRetriesWriteOnlyOneStatusChange() throws Exception {
        var profile = createProfile();
        var ready = new CountDownLatch(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> updateAfterBothReady(profile, ready,
                    () -> statusService.updateStatus(profile.getId(), holdRequest())));
            var second = executor.submit(() -> updateAfterBothReady(profile, ready,
                    () -> statusService.updateStatus(profile.getId(), holdRequest())));
            assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                    .containsExactly("OK", "OK");
            var stored = profiles.findById(profile.getId()).orElseThrow();
            assertThat(stored.getStatus()).isEqualTo(StudentProfileStatus.ON_HOLD);
            assertThat(stored.getStageId()).isEqualTo(profile.getStageId());
            assertThat(stored.getClosedAt()).isNull();
            assertThat(countStatusHistory(profile.getId())).isEqualTo(2);
            assertThat(countHistory(profile.getId())).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void failureAfterFlushRollsBackStatusAndItsHistory() {
        var profile = createProfile();
        loginForUpdate(profile.getCounselorId());
        doThrow(new IllegalStateException("Simulated response failure")).when(mapper).toResponse(any(StudentProfile.class));
        assertThatThrownBy(() -> statusService.updateStatus(profile.getId(), holdRequest()))
                .isInstanceOf(IllegalStateException.class);
        var stored = profiles.findById(profile.getId()).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(StudentProfileStatus.OPEN);
        assertThat(stored.getStageId()).isEqualTo(profile.getStageId());
        assertThat(countStatusHistory(profile.getId())).isEqualTo(1);
    }

    @Test
    @Timeout(30)
    void stageMoveAndHoldUseSameLockWithoutOverwritingStatus() throws Exception {
        var profile = createProfile();
        UUID translation = targetStage(profile.getPipelineId(), "TRANSLATION");
        var ready = new CountDownLatch(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var hold = executor.submit(() -> updateAfterBothReady(profile, ready,
                    () -> statusService.updateStatus(profile.getId(), holdRequest())));
            var move = executor.submit(() -> updateAfterBothReady(profile, ready,
                    () -> stageService.updateStage(profile.getId(), change(profile.getStageId(), translation))));
            String holdResult = hold.get(20, TimeUnit.SECONDS);
            String moveResult = move.get(20, TimeUnit.SECONDS);
            var stored = profiles.findById(profile.getId()).orElseThrow();
            if ("OK".equals(moveResult)) {
                assertThat(holdResult).isEqualTo(ErrorCode.CONCURRENT_MODIFICATION.name());
                assertThat(stored.getStatus()).isEqualTo(StudentProfileStatus.OPEN);
                assertThat(stored.getStageId()).isEqualTo(translation);
                assertThat(countHistory(profile.getId())).isEqualTo(2);
                assertThat(countStatusHistory(profile.getId())).isEqualTo(1);
            } else {
                assertThat(holdResult).isEqualTo("OK");
                assertThat(moveResult).isEqualTo(ErrorCode.PROFILE_NOT_MODIFIABLE.name());
                assertThat(stored.getStatus()).isEqualTo(StudentProfileStatus.ON_HOLD);
                assertThat(stored.getStageId()).isEqualTo(profile.getStageId());
                assertThat(countHistory(profile.getId())).isEqualTo(1);
                assertThat(countStatusHistory(profile.getId())).isEqualTo(2);
            }
            assertThat(stored.getVersion()).isEqualTo(1L);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void cancellationClosesProfileAndWritesBothHistoriesOnPostgres() {
        var profile = createProfile();
        loginForUpdate(profile.getCounselorId());
        var result = statusService.cancel(profile.getId(), cancelRequest(profile));
        UUID cancelledStage = targetStage(profile.getPipelineId(), "CANCELLED");

        assertThat(result.getStatus()).isEqualTo(StudentProfileStatus.CANCELLED);
        assertThat(result.getStageId()).isEqualTo(cancelledStage);
        var stored = profiles.findById(profile.getId()).orElseThrow();
        assertThat(stored.getClosedAt()).isNotNull();
        assertThat(stored.getUpdatedBy()).isEqualTo(profile.getCounselorId());
        assertThat(countStatusHistory(profile.getId())).isEqualTo(2);
        assertThat(countHistory(profile.getId())).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                select reason from stage_history
                where student_profile_id = ? and to_stage_id = ?
                """, String.class, profile.getId(), cancelledStage)).isEqualTo("Gia đình xin hủy");
    }

    @Test
    void failureAfterFlushRollsBackCancellationAndBothHistories() {
        var profile = createProfile();
        loginForUpdate(profile.getCounselorId());
        // Test không có transaction bao ngoài: lỗi sau flush phải rollback giao dịch của service.
        doThrow(new IllegalStateException("Simulated cancellation response failure"))
                .when(mapper).toResponse(any(StudentProfile.class));

        assertThatThrownBy(() -> statusService.cancel(profile.getId(), cancelRequest(profile)))
                .isInstanceOf(IllegalStateException.class);

        var stored = profiles.findById(profile.getId()).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(StudentProfileStatus.OPEN);
        assertThat(stored.getStageId()).isEqualTo(profile.getStageId());
        assertThat(stored.getClosedAt()).isNull();
        assertThat(countStatusHistory(profile.getId())).isEqualTo(1);
        assertThat(countHistory(profile.getId())).isEqualTo(1);
    }

    @Test
    @Timeout(30)
    void simultaneousCancellationsDoNotDuplicateHistories() throws Exception {
        var profile = createProfile();
        var ready = new CountDownLatch(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> updateAfterBothReady(profile, ready,
                    () -> statusService.cancel(profile.getId(), cancelRequest(profile))));
            var second = executor.submit(() -> updateAfterBothReady(profile, ready,
                    () -> statusService.cancel(profile.getId(), cancelRequest(profile))));
            assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                    .containsExactly("OK", "OK");
            var stored = profiles.findById(profile.getId()).orElseThrow();
            assertThat(stored.getStatus()).isEqualTo(StudentProfileStatus.CANCELLED);
            assertThat(stored.getStageId()).isEqualTo(targetStage(profile.getPipelineId(), "CANCELLED"));
            assertThat(stored.getClosedAt()).isNotNull();
            assertThat(countStatusHistory(profile.getId())).isEqualTo(2);
            assertThat(countHistory(profile.getId())).isEqualTo(2);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @Timeout(30)
    void cancellationAndStageMoveUseSameLockAndPreserveTerminalState() throws Exception {
        var profile = createProfile();
        UUID translation = targetStage(profile.getPipelineId(), "TRANSLATION");
        var ready = new CountDownLatch(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var cancel = executor.submit(() -> updateAfterBothReady(profile, ready,
                    () -> statusService.cancel(profile.getId(), cancelRequest(profile))));
            var move = executor.submit(() -> updateAfterBothReady(profile, ready,
                    () -> stageService.updateStage(profile.getId(), change(profile.getStageId(), translation))));
            String cancelResult = cancel.get(20, TimeUnit.SECONDS);
            String moveResult = move.get(20, TimeUnit.SECONDS);
            var stored = profiles.findById(profile.getId()).orElseThrow();

            // Luồng thắng khóa trước quyết định dữ liệu mới; luồng sau phải kiểm tra lại.
            if ("OK".equals(cancelResult)) {
                assertThat(moveResult).isEqualTo(ErrorCode.PROFILE_NOT_MODIFIABLE.name());
                assertThat(stored.getStatus()).isEqualTo(StudentProfileStatus.CANCELLED);
                assertThat(stored.getStageId()).isEqualTo(targetStage(profile.getPipelineId(), "CANCELLED"));
                assertThat(stored.getClosedAt()).isNotNull();
                assertThat(countStatusHistory(profile.getId())).isEqualTo(2);
            } else {
                assertThat(cancelResult).isEqualTo(ErrorCode.CONCURRENT_MODIFICATION.name());
                assertThat(moveResult).isEqualTo("OK");
                assertThat(stored.getStatus()).isEqualTo(StudentProfileStatus.OPEN);
                assertThat(stored.getStageId()).isEqualTo(translation);
                assertThat(stored.getClosedAt()).isNull();
                assertThat(countStatusHistory(profile.getId())).isEqualTo(1);
            }
            assertThat(countHistory(profile.getId())).isEqualTo(2);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void completionWritesBothHistoriesAndReturnsClosingTimeOnMigratedPostgres() {
        var profile = createProfile();
        loginForUpdate(profile.getCounselorId());
        var request = completeRequest(profile);
        request.setReason("  Đã xác nhận bay  ");

        var result = statusService.complete(profile.getId(), request);

        assertThat(result.getStatus()).isEqualTo(StudentProfileStatus.COMPLETED);
        assertThat(result.getStageId()).isEqualTo(targetStage(profile.getPipelineId(), "DEPARTED"));
        assertThat(result.getClosedAt()).isNotNull();
        var stored = profiles.findById(profile.getId()).orElseThrow();
        assertThat(stored.getClosedAt()).isEqualToIgnoringNanos(result.getClosedAt());
        assertThat(stored.getUpdatedBy()).isEqualTo(profile.getCounselorId());
        assertThat(countStatusHistory(profile.getId())).isEqualTo(2);
        assertThat(countHistory(profile.getId())).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                select reason from student_profile_status_history
                where student_profile_id = ? and to_status = 'COMPLETED'
                """, String.class, profile.getId())).isEqualTo("Đã xác nhận bay");
    }

    @Test
    void failureAfterFlushRollsBackCompletionAndBothHistories() {
        var profile = createProfile();
        loginForUpdate(profile.getCounselorId());
        doThrow(new IllegalStateException("Simulated completion response failure"))
                .when(mapper).toResponse(any(StudentProfile.class));

        assertThatThrownBy(() -> statusService.complete(profile.getId(), completeRequest(profile)))
                .isInstanceOf(IllegalStateException.class);

        var stored = profiles.findById(profile.getId()).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(StudentProfileStatus.OPEN);
        assertThat(stored.getStageId()).isEqualTo(profile.getStageId());
        assertThat(stored.getClosedAt()).isNull();
        assertThat(countStatusHistory(profile.getId())).isEqualTo(1);
        assertThat(countHistory(profile.getId())).isEqualTo(1);
    }

    @Test
    @Timeout(30)
    void simultaneousCompletionsWriteOnlyOneTransition() throws Exception {
        var profile = createProfile();
        var ready = new CountDownLatch(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> updateAfterBothReady(profile, ready,
                    () -> statusService.complete(profile.getId(), completeRequest(profile))));
            var second = executor.submit(() -> updateAfterBothReady(profile, ready,
                    () -> statusService.complete(profile.getId(), completeRequest(profile))));
            assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                    .containsExactly("OK", "OK");
            var stored = profiles.findById(profile.getId()).orElseThrow();
            assertThat(stored.getStatus()).isEqualTo(StudentProfileStatus.COMPLETED);
            assertThat(stored.getStageId()).isEqualTo(targetStage(profile.getPipelineId(), "DEPARTED"));
            assertThat(stored.getClosedAt()).isNotNull();
            assertThat(countStatusHistory(profile.getId())).isEqualTo(2);
            assertThat(countHistory(profile.getId())).isEqualTo(2);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @Timeout(30)
    void completionAndStageMoveCannotOverwriteEachOther() throws Exception {
        var profile = createProfile();
        UUID translation = targetStage(profile.getPipelineId(), "TRANSLATION");
        var ready = new CountDownLatch(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var complete = executor.submit(() -> updateAfterBothReady(profile, ready,
                    () -> statusService.complete(profile.getId(), completeRequest(profile))));
            var move = executor.submit(() -> updateAfterBothReady(profile, ready,
                    () -> stageService.updateStage(profile.getId(), change(profile.getStageId(), translation))));
            String completeResult = complete.get(20, TimeUnit.SECONDS);
            String moveResult = move.get(20, TimeUnit.SECONDS);
            var stored = profiles.findById(profile.getId()).orElseThrow();

            if ("OK".equals(completeResult)) {
                assertThat(moveResult).isEqualTo(ErrorCode.PROFILE_NOT_MODIFIABLE.name());
                assertThat(stored.getStatus()).isEqualTo(StudentProfileStatus.COMPLETED);
                assertThat(stored.getStageId()).isEqualTo(targetStage(profile.getPipelineId(), "DEPARTED"));
                assertThat(stored.getClosedAt()).isNotNull();
                assertThat(countStatusHistory(profile.getId())).isEqualTo(2);
            } else {
                assertThat(completeResult).isEqualTo(ErrorCode.CONCURRENT_MODIFICATION.name());
                assertThat(moveResult).isEqualTo("OK");
                assertThat(stored.getStatus()).isEqualTo(StudentProfileStatus.OPEN);
                assertThat(stored.getStageId()).isEqualTo(translation);
                assertThat(stored.getClosedAt()).isNull();
                assertThat(countStatusHistory(profile.getId())).isEqualTo(1);
            }
            assertThat(countHistory(profile.getId())).isEqualTo(2);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @Timeout(30)
    void completionAndCancellationHaveOnlyOneWinner() throws Exception {
        var profile = createProfile();
        var ready = new CountDownLatch(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var complete = executor.submit(() -> updateAfterBothReady(profile, ready,
                    () -> statusService.complete(profile.getId(), completeRequest(profile))));
            var cancel = executor.submit(() -> updateAfterBothReady(profile, ready,
                    () -> statusService.cancel(profile.getId(), cancelRequest(profile))));
            String completeResult = complete.get(20, TimeUnit.SECONDS);
            String cancelResult = cancel.get(20, TimeUnit.SECONDS);
            var stored = profiles.findById(profile.getId()).orElseThrow();
            if ("OK".equals(completeResult)) {
                assertThat(cancelResult).isEqualTo(ErrorCode.PROFILE_CANCEL_NOT_ALLOWED.name());
                assertThat(stored.getStatus()).isEqualTo(StudentProfileStatus.COMPLETED);
                assertThat(stored.getStageId()).isEqualTo(targetStage(profile.getPipelineId(), "DEPARTED"));
            } else {
                assertThat(completeResult).isEqualTo(ErrorCode.PROFILE_COMPLETE_NOT_ALLOWED.name());
                assertThat(cancelResult).isEqualTo("OK");
                assertThat(stored.getStatus()).isEqualTo(StudentProfileStatus.CANCELLED);
                assertThat(stored.getStageId()).isEqualTo(targetStage(profile.getPipelineId(), "CANCELLED"));
            }
            assertThat(stored.getClosedAt()).isNotNull();
            assertThat(countStatusHistory(profile.getId())).isEqualTo(2);
            assertThat(countHistory(profile.getId())).isEqualTo(2);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void versionRejectsOldTerminalCommandsAfterMovingAwayAndBackOnPostgres() {
        var profile = createProfile();
        loginForUpdate(profile.getCounselorId());
        UUID translation = targetStage(profile.getPipelineId(), "TRANSLATION");
        var moved = stageService.updateStage(profile.getId(), change(profile.getStageId(), translation));
        var back = change(translation, profile.getStageId());
        back.setExpectedVersion(moved.getVersion());
        var returned = stageService.updateStage(profile.getId(), back);

        assertThat(returned.getVersion()).isEqualTo(2L);
        assertThatThrownBy(() -> statusService.cancel(profile.getId(), cancelRequest(profile)))
                .isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.CONCURRENT_MODIFICATION));
        assertThatThrownBy(() -> statusService.complete(profile.getId(), completeRequest(profile)))
                .isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.CONCURRENT_MODIFICATION));
        var stored = profiles.findById(profile.getId()).orElseThrow();
        assertThat(stored.getVersion()).isEqualTo(2L);
        assertThat(stored.getStatus()).isEqualTo(StudentProfileStatus.OPEN);
        assertThat(stored.getClosedAt()).isNull();
        assertThat(countStatusHistory(profile.getId())).isEqualTo(1);
        assertThat(countHistory(profile.getId())).isEqualTo(3);
    }

    private StudentProfileStatusCompleteRequest completeRequest(StudentProfileResponse profile) {
        var request = new StudentProfileStatusCompleteRequest();
        request.setExpectedVersion(0L);
        request.setExpectedStatus(StudentProfileStatus.OPEN);
        request.setExpectedStageId(UUID.fromString(profile.getStageId().toString()));
        return request;
    }

    private StudentProfileStatusCancelRequest cancelRequest(StudentProfileResponse profile) {
        var request = new StudentProfileStatusCancelRequest();
        request.setExpectedVersion(0L);
        request.setExpectedStatus(StudentProfileStatus.OPEN);
        request.setExpectedStageId(UUID.fromString(profile.getStageId().toString()));
        request.setReason("  Gia đình xin hủy  ");
        return request;
    }

    private String updateAfterBothReady(StudentProfileResponse profile, CountDownLatch ready, Runnable action)
            throws InterruptedException {
        loginForUpdate(profile.getCounselorId());
        try {
            ready.countDown();
            if (!ready.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Workers not ready");
            action.run();
            return "OK";
        } catch (AppException error) {
            return error.getErrorCode().name();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private StudentProfileStatusUpdateRequest holdRequest() {
        var request = new StudentProfileStatusUpdateRequest();
        request.setExpectedVersion(0L);
        request.setExpectedStatus(StudentProfileStatus.OPEN);
        request.setTargetStatus(StudentProfileStatus.ON_HOLD);
        request.setReason("Chờ giấy tờ");
        return request;
    }

    private int countStatusHistory(UUID profileId) {
        return jdbc.queryForObject("select count(*) from student_profile_status_history where student_profile_id = ?",
                Integer.class, profileId);
    }

    private String moveAfterBothReady(StudentProfileResponse profile, UUID target, CountDownLatch ready)
            throws InterruptedException {
        loginForUpdate(profile.getCounselorId());
        try {
            ready.countDown();
            if (!ready.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Workers not ready");
            stageService.updateStage(profile.getId(), change(profile.getStageId(), target));
            return "OK";
        } catch (AppException error) {
            if (error.getErrorCode() != ErrorCode.CONCURRENT_MODIFICATION) throw error;
            return "CONFLICT";
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void loginForUpdate(UUID actorId) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                actorId.toString(), null, List.of(new SimpleGrantedAuthority("PROFILES.UPDATE"))));
    }

    private StudentProfileStageUpdateRequest change(UUID expected, UUID target) {
        var request = new StudentProfileStageUpdateRequest();
        request.setExpectedVersion(0L);
        request.setExpectedStageId(expected);
        request.setTargetStageId(target);
        return request;
    }

    private UUID targetStage(UUID pipelineId, String code) {
        return jdbc.queryForObject("select id from pipeline_stages where pipeline_id = ? and code = ?",
                UUID.class, pipelineId, code);
    }

    private int countHistory(UUID profileId) {
        return jdbc.queryForObject("select count(*) from stage_history where student_profile_id = ?",
                Integer.class, profileId);
    }
}
