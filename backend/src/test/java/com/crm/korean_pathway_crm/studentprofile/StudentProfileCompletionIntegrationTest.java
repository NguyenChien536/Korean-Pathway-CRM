package com.crm.korean_pathway_crm.studentprofile;

import com.crm.korean_pathway_crm.customer.entity.Customer;
import com.crm.korean_pathway_crm.customer.repository.CustomerRepository;
import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.exception.ErrorCode;
import com.crm.korean_pathway_crm.person.entity.Person;
import com.crm.korean_pathway_crm.person.repository.PersonRepository;
import com.crm.korean_pathway_crm.role.entity.Role;
import com.crm.korean_pathway_crm.role.repository.RoleRepository;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileCreationRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileStageUpdateRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileStatusCancelRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileStatusCompleteRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileStatusUpdateRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.response.StudentProfileResponse;
import com.crm.korean_pathway_crm.studentprofile.enums.StudentProfileStatus;
import com.crm.korean_pathway_crm.studentprofile.repository.StudentProfileRepository;
import com.crm.korean_pathway_crm.studentprofile.service.StudentProfileService;
import com.crm.korean_pathway_crm.studentprofile.service.StudentProfileStageService;
import com.crm.korean_pathway_crm.studentprofile.service.StudentProfileStatusService;
import com.crm.korean_pathway_crm.user.entity.User;
import com.crm.korean_pathway_crm.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties =
        "spring.datasource.url=jdbc:h2:mem:student_profile_completion;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
@Transactional
class StudentProfileCompletionIntegrationTest {
    @Autowired StudentProfileService service;
    @Autowired StudentProfileStatusService statusService;
    @Autowired StudentProfileStageService stageService;
    @Autowired StudentProfileRepository profiles;
    @Autowired CustomerRepository customers;
    @Autowired PersonRepository persons;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;

    private User counselor;
    private Customer customer;
    private StudentProfileResponse profile;
    private UUID pipelineId;
    private UUID departedStageId;

    @BeforeEach
    void setUp() {
        counselor = createUser("COUNSELOR");
        Person person = persons.saveAndFlush(Person.builder().fullName("Nguyễn Văn An").build());
        customer = customers.saveAndFlush(Customer.builder().personId(person.getId())
                .customerNumber("CUS-" + UUID.randomUUID()).assignedTo(counselor.getId()).build());
        pipelineId = UUID.randomUUID();
        UUID initialStage = UUID.randomUUID();
        jdbc.update("""
                insert into pipelines (id, code, name, entity_type, is_default, status, created_at, updated_at)
                values (?, ?, 'Student', 'STUDENT_PROFILE', true, 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, pipelineId, pipelineId.toString());
        jdbc.update("""
                insert into pipeline_stages (id, pipeline_id, code, name, order_index, category,
                    is_initial, is_terminal, status, created_at)
                values (?, ?, 'DOCUMENT_PREPARATION', 'Prepare', 10, 'OPEN', true, false, 'ACTIVE', CURRENT_TIMESTAMP)
                """, initialStage, pipelineId);
        departedStageId = addStage("DEPARTED", "WON", true, "ACTIVE");
        login(counselor, "PROFILES.CREATE");
        var creation = new StudentProfileCreationRequest();
        creation.setCustomerId(customer.getId());
        profile = service.create(creation);
        login(counselor, "PROFILES.UPDATE");
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void completesProfileAndReturnsClosingTimeWithBothHistories() {
        // Arrange: ghi chú có khoảng trắng, còn thời điểm đóng phải do server tạo.
        var request = completeRequest();
        request.setReason("  Đã xác nhận học sinh bay  ");
        LocalDateTime before = LocalDateTime.now(ZoneOffset.UTC);

        var result = statusService.complete(profile.getId(), request);

        assertThat(result.getStatus()).isEqualTo(StudentProfileStatus.COMPLETED);
        assertThat(result.getStageId()).isEqualTo(departedStageId);
        assertThat(result.getClosedAt()).isBetween(before, LocalDateTime.now(ZoneOffset.UTC));
        assertThat(result.getOpenedAt()).isEqualTo(profile.getOpenedAt());
        entityManager.flush();
        entityManager.clear();
        var stored = profiles.findById(profile.getId()).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(StudentProfileStatus.COMPLETED);
        assertThat(stored.getUpdatedBy()).isEqualTo(counselor.getId());
        assertThat(stored.getClosedAt()).isEqualToIgnoringNanos(result.getClosedAt());
        assertThat(customers.findById(customer.getId()).orElseThrow().getStatus()).isEqualTo(customer.getStatus());
        assertThat(persons.findById(customer.getPersonId())).isPresent();
        assertThat(count("student_profile_status_history")).isEqualTo(2);
        assertThat(count("stage_history")).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                select reason from student_profile_status_history
                where student_profile_id = ? and to_status = 'COMPLETED'
                """, String.class, profile.getId())).isEqualTo("Đã xác nhận học sinh bay");
        assertThat(jdbc.queryForObject("""
                select reason from stage_history where student_profile_id = ? and to_stage_id = ?
                """, String.class, profile.getId(), departedStageId)).isEqualTo("Đã xác nhận học sinh bay");
    }

    @Test
    void blankReasonIsStoredAsNull() {
        var request = completeRequest();
        request.setReason("   ");
        statusService.complete(profile.getId(), request);
        entityManager.flush();
        assertThat(jdbc.queryForObject("""
                select reason from student_profile_status_history
                where student_profile_id = ? and to_status = 'COMPLETED'
                """, String.class, profile.getId())).isNull();
    }

    @Test
    void replayPreservesClosingTimeAuditAndHistories() {
        var request = completeRequest();
        request.setReason("Xác nhận lần đầu");
        var first = statusService.complete(profile.getId(), request);
        entityManager.flush();
        var updatedAt = profiles.findById(profile.getId()).orElseThrow().getUpdatedAt();
        request.setReason("Ghi chú khác khi gửi lại");

        var replay = statusService.complete(profile.getId(), request);

        assertThat(replay.getClosedAt()).isEqualTo(first.getClosedAt());
        assertThat(profiles.findById(profile.getId()).orElseThrow().getUpdatedAt()).isEqualTo(updatedAt);
        assertThat(count("student_profile_status_history")).isEqualTo(2);
        assertThat(count("stage_history")).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                select reason from student_profile_status_history
                where student_profile_id = ? and to_status = 'COMPLETED'
                """, String.class, profile.getId())).isEqualTo("Xác nhận lần đầu");
    }

    @Test
    void changedStageRejectsStaleCompletionWithoutAddingHistory() {
        var request = completeRequest();
        UUID translation = addStage("TRANSLATION", "OPEN", false, "ACTIVE");
        var move = new StudentProfileStageUpdateRequest();
        move.setExpectedVersion(0L);
        move.setExpectedStageId(profile.getStageId());
        move.setTargetStageId(translation);
        stageService.updateStage(profile.getId(), move);

        assertError(ErrorCode.CONCURRENT_MODIFICATION, () -> statusService.complete(profile.getId(), request));

        var stored = profiles.findById(profile.getId()).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(StudentProfileStatus.OPEN);
        assertThat(stored.getStageId()).isEqualTo(translation);
        assertThat(stored.getClosedAt()).isNull();
        assertThat(count("student_profile_status_history")).isEqualTo(1);
        assertThat(count("stage_history")).isEqualTo(2);
    }

    @Test
    void heldProfileMustResumeBeforeCompletion() {
        var hold = new StudentProfileStatusUpdateRequest();
        hold.setExpectedVersion(0L);
        hold.setExpectedStatus(StudentProfileStatus.OPEN);
        hold.setTargetStatus(StudentProfileStatus.ON_HOLD);
        hold.setReason("Chờ xác nhận");
        statusService.updateStatus(profile.getId(), hold);

        assertError(ErrorCode.PROFILE_COMPLETE_NOT_ALLOWED,
                () -> statusService.complete(profile.getId(), completeRequest()));
        assertThat(profiles.findById(profile.getId()).orElseThrow().getClosedAt()).isNull();
        assertThat(count("student_profile_status_history")).isEqualTo(2);
        assertThat(count("stage_history")).isEqualTo(1);
    }

    @Test
    void cancelledProfileCannotComplete() {
        var stored = profiles.findById(profile.getId()).orElseThrow();
        stored.setStatus(StudentProfileStatus.CANCELLED);
        stored.setClosedAt(LocalDateTime.now(ZoneOffset.UTC));
        profiles.saveAndFlush(stored);

        assertError(ErrorCode.PROFILE_COMPLETE_NOT_ALLOWED,
                () -> statusService.complete(profile.getId(), completeRequest()));
        assertThat(count("student_profile_status_history")).isEqualTo(1);
        assertThat(count("stage_history")).isEqualTo(1);
    }

    @Test
    void completedProfileCannotBeMovedHeldOrCancelled() {
        statusService.complete(profile.getId(), completeRequest());
        var move = new StudentProfileStageUpdateRequest();
        move.setExpectedVersion(0L);
        move.setExpectedStageId(departedStageId);
        move.setTargetStageId(profile.getStageId());
        assertError(ErrorCode.PROFILE_NOT_MODIFIABLE, () -> stageService.updateStage(profile.getId(), move));
        var hold = new StudentProfileStatusUpdateRequest();
        hold.setExpectedVersion(0L);
        hold.setExpectedStatus(StudentProfileStatus.OPEN);
        hold.setTargetStatus(StudentProfileStatus.ON_HOLD);
        hold.setReason("Tạm dừng");
        assertError(ErrorCode.PROFILE_STATUS_TRANSITION_NOT_ALLOWED,
                () -> statusService.updateStatus(profile.getId(), hold));
        var cancel = new StudentProfileStatusCancelRequest();
        cancel.setExpectedVersion(0L);
        cancel.setExpectedStatus(StudentProfileStatus.OPEN);
        cancel.setExpectedStageId(departedStageId);
        cancel.setReason("Xin hủy");
        assertError(ErrorCode.PROFILE_CANCEL_NOT_ALLOWED, () -> statusService.cancel(profile.getId(), cancel));
        assertThat(count("student_profile_status_history")).isEqualTo(2);
        assertThat(count("stage_history")).isEqualTo(2);
    }

    @Test
    void requiresAuthorityAndScopeIncludingReplayAndDeletedProfile() {
        login(counselor, "PROFILES.READ");
        assertThatThrownBy(() -> statusService.complete(profile.getId(), completeRequest()))
                .isInstanceOf(AccessDeniedException.class);
        login(createUser("COUNSELOR"), "PROFILES.UPDATE");
        assertError(ErrorCode.PROFILE_NOT_FOUND, () -> statusService.complete(profile.getId(), completeRequest()));
        assertError(ErrorCode.PROFILE_NOT_FOUND, () -> statusService.complete(UUID.randomUUID(), completeRequest()));

        login(createUser("MANAGER"), "PROFILES.UPDATE");
        var first = statusService.complete(profile.getId(), completeRequest());
        login(createUser("COUNSELOR"), "PROFILES.UPDATE");
        assertError(ErrorCode.PROFILE_NOT_FOUND, () -> statusService.complete(profile.getId(), completeRequest()));
        login(createUser("SYSTEM_ADMIN"), "PROFILES.UPDATE");
        assertThat(statusService.complete(profile.getId(), completeRequest()).getClosedAt()).isEqualTo(first.getClosedAt());
        var stored = profiles.findById(profile.getId()).orElseThrow();
        stored.setDeletedAt(LocalDateTime.now(ZoneOffset.UTC));
        profiles.saveAndFlush(stored);
        assertError(ErrorCode.PROFILE_NOT_FOUND, () -> statusService.complete(profile.getId(), completeRequest()));
        assertThat(count("student_profile_status_history")).isEqualTo(2);
    }

    @Test
    void rejectsInvalidRequestWithoutWritingHistory() {
        for (StudentProfileStatus status : StudentProfileStatus.values()) {
            if (status == StudentProfileStatus.OPEN) continue;
            var request = completeRequest();
            request.setExpectedStatus(status);
            assertError(ErrorCode.INVALID_REQUEST, () -> statusService.complete(profile.getId(), request));
        }
        var missingStatus = completeRequest();
        missingStatus.setExpectedStatus(null);
        assertError(ErrorCode.INVALID_REQUEST, () -> statusService.complete(profile.getId(), missingStatus));
        var missingStage = completeRequest();
        missingStage.setExpectedStageId(null);
        assertError(ErrorCode.INVALID_REQUEST, () -> statusService.complete(profile.getId(), missingStage));
        var tooLong = completeRequest();
        tooLong.setReason("x".repeat(1001));
        assertError(ErrorCode.INVALID_REQUEST, () -> statusService.complete(profile.getId(), tooLong));
        assertError(ErrorCode.INVALID_REQUEST, () -> statusService.complete(null, completeRequest()));
        assertError(ErrorCode.INVALID_REQUEST, () -> statusService.complete(profile.getId(), null));
        assertThat(count("student_profile_status_history")).isEqualTo(1);
        assertThat(count("stage_history")).isEqualTo(1);
    }

    @Test
    void requiresActiveWonTerminalStageInTheProfilesPipeline() {
        jdbc.update("update pipeline_stages set status = 'INACTIVE' where id = ?", departedStageId);
        assertError(ErrorCode.PROFILE_COMPLETE_STAGE_UNAVAILABLE,
                () -> statusService.complete(profile.getId(), completeRequest()));
        jdbc.update("update pipeline_stages set status = 'ACTIVE', category = 'LOST' where id = ?", departedStageId);
        assertError(ErrorCode.PROFILE_COMPLETE_STAGE_UNAVAILABLE,
                () -> statusService.complete(profile.getId(), completeRequest()));
        jdbc.update("update pipeline_stages set category = 'WON', is_terminal = false where id = ?", departedStageId);
        assertError(ErrorCode.PROFILE_COMPLETE_STAGE_UNAVAILABLE,
                () -> statusService.complete(profile.getId(), completeRequest()));
        jdbc.update("delete from pipeline_stages where id = ?", departedStageId);
        assertError(ErrorCode.PROFILE_COMPLETE_STAGE_UNAVAILABLE,
                () -> statusService.complete(profile.getId(), completeRequest()));
        assertThat(count("student_profile_status_history")).isEqualTo(1);
        assertThat(count("stage_history")).isEqualTo(1);
    }

    @Test
    void requiresActiveStudentProfilePipeline() {
        for (String invalid : List.of("status = 'INACTIVE'", "status = 'ACTIVE', entity_type = 'LEAD'")) {
            jdbc.update("update pipelines set " + invalid + " where id = ?", pipelineId);
            entityManager.flush();
            entityManager.clear();
            assertError(ErrorCode.PROFILE_PIPELINE_UNAVAILABLE,
                    () -> statusService.complete(profile.getId(), completeRequest()));
        }
        assertThat(count("student_profile_status_history")).isEqualTo(1);
        assertThat(count("stage_history")).isEqualTo(1);
    }

    @Test
    void oldRequestsCannotMutateProfileAfterStageMovesAwayAndBack() {
        var oldComplete = completeRequest();
        UUID translation = addStage("TRANSLATION", "OPEN", false, "ACTIVE");
        var oldMove = new StudentProfileStageUpdateRequest();
        oldMove.setExpectedVersion(profile.getVersion());
        oldMove.setExpectedStageId(profile.getStageId());
        oldMove.setTargetStageId(translation);
        var moved = stageService.updateStage(profile.getId(), oldMove);
        var back = new StudentProfileStageUpdateRequest();
        back.setExpectedVersion(moved.getVersion());
        back.setExpectedStageId(translation);
        back.setTargetStageId(profile.getStageId());
        var returned = stageService.updateStage(profile.getId(), back);

        // Status/stage lại giống lúc đầu, nhưng version đã thay đổi nên màn hình cũ vẫn phải bị từ chối.
        assertThat(profile.getVersion()).isZero();
        assertThat(returned.getVersion()).isEqualTo(2L);
        assertError(ErrorCode.CONCURRENT_MODIFICATION,
                () -> statusService.complete(profile.getId(), oldComplete));
        assertError(ErrorCode.CONCURRENT_MODIFICATION,
                () -> stageService.updateStage(profile.getId(), oldMove));
        var oldCancel = new StudentProfileStatusCancelRequest();
        oldCancel.setExpectedVersion(profile.getVersion());
        oldCancel.setExpectedStatus(StudentProfileStatus.OPEN);
        oldCancel.setExpectedStageId(profile.getStageId());
        oldCancel.setReason("Yêu cầu từ màn hình cũ");
        assertError(ErrorCode.CONCURRENT_MODIFICATION,
                () -> statusService.cancel(profile.getId(), oldCancel));
        var oldHold = new StudentProfileStatusUpdateRequest();
        oldHold.setExpectedVersion(profile.getVersion());
        oldHold.setExpectedStatus(StudentProfileStatus.OPEN);
        oldHold.setTargetStatus(StudentProfileStatus.ON_HOLD);
        oldHold.setReason("Yêu cầu từ màn hình cũ");
        assertError(ErrorCode.CONCURRENT_MODIFICATION,
                () -> statusService.updateStatus(profile.getId(), oldHold));
        assertThat(count("student_profile_status_history")).isEqualTo(1);
        assertThat(count("stage_history")).isEqualTo(3);
    }

    @Test
    void oldHoldReplayIsRejectedAfterAnotherHoldResumeCycle() {
        var hold = new StudentProfileStatusUpdateRequest();
        hold.setExpectedVersion(profile.getVersion());
        hold.setExpectedStatus(StudentProfileStatus.OPEN);
        hold.setTargetStatus(StudentProfileStatus.ON_HOLD);
        hold.setReason("Chờ giấy tờ");
        var paused = statusService.updateStatus(profile.getId(), hold);
        var resume = new StudentProfileStatusUpdateRequest();
        resume.setExpectedVersion(paused.getVersion());
        resume.setExpectedStatus(StudentProfileStatus.ON_HOLD);
        resume.setTargetStatus(StudentProfileStatus.OPEN);
        var resumed = statusService.updateStatus(profile.getId(), resume);
        var nextHold = new StudentProfileStatusUpdateRequest();
        nextHold.setExpectedVersion(resumed.getVersion());
        nextHold.setExpectedStatus(StudentProfileStatus.OPEN);
        nextHold.setTargetStatus(StudentProfileStatus.ON_HOLD);
        nextHold.setReason("Lý do tạm dừng mới");
        var pausedAgain = statusService.updateStatus(profile.getId(), nextHold);

        assertThat(pausedAgain.getVersion()).isEqualTo(3L);
        assertError(ErrorCode.CONCURRENT_MODIFICATION, () -> statusService.updateStatus(profile.getId(), hold));
        assertThat(count("student_profile_status_history")).isEqualTo(4);
        assertThat(count("stage_history")).isEqualTo(1);
    }

    @Test
    void allProfileMutationsRequireNonNegativeVersion() {
        for (Long version : new Long[] {null, -1L}) {
            var complete = completeRequest();
            complete.setExpectedVersion(version);
            assertError(ErrorCode.INVALID_REQUEST, () -> statusService.complete(profile.getId(), complete));
            var cancel = new StudentProfileStatusCancelRequest();
            cancel.setExpectedVersion(version);
            cancel.setExpectedStatus(StudentProfileStatus.OPEN);
            cancel.setExpectedStageId(profile.getStageId());
            cancel.setReason("Xin hủy");
            assertError(ErrorCode.INVALID_REQUEST, () -> statusService.cancel(profile.getId(), cancel));
            var hold = new StudentProfileStatusUpdateRequest();
            hold.setExpectedVersion(version);
            hold.setExpectedStatus(StudentProfileStatus.OPEN);
            hold.setTargetStatus(StudentProfileStatus.ON_HOLD);
            hold.setReason("Chờ giấy tờ");
            assertError(ErrorCode.INVALID_REQUEST, () -> statusService.updateStatus(profile.getId(), hold));
            var move = new StudentProfileStageUpdateRequest();
            move.setExpectedVersion(version);
            move.setExpectedStageId(profile.getStageId());
            move.setTargetStageId(profile.getStageId());
            assertError(ErrorCode.INVALID_REQUEST, () -> stageService.updateStage(profile.getId(), move));
        }
        assertThat(count("student_profile_status_history")).isEqualTo(1);
        assertThat(count("stage_history")).isEqualTo(1);
    }

    private StudentProfileStatusCompleteRequest completeRequest() {
        var request = new StudentProfileStatusCompleteRequest();
        request.setExpectedVersion(0L);
        request.setExpectedStatus(StudentProfileStatus.OPEN);
        // Một UUID object khác nhưng có cùng giá trị phải được chấp nhận.
        request.setExpectedStageId(UUID.fromString(profile.getStageId().toString()));
        return request;
    }

    private UUID addStage(String code, String category, boolean terminal, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into pipeline_stages (id, pipeline_id, code, name, order_index, category,
                    is_initial, is_terminal, status, created_at)
                values (?, ?, ?, ?, 60, ?, false, ?, ?, CURRENT_TIMESTAMP)
                """, id, pipelineId, code, code, category, terminal, status);
        return id;
    }

    private User createUser(String code) {
        Role role = roles.findByCodeIgnoreCase(code).orElseGet(() -> roles.saveAndFlush(
                Role.builder().code(code).name(code).build()));
        String username = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        return users.saveAndFlush(User.builder().username(username).email(username + "@test.local")
                .fullName("Counselor test").passwordHash("test-only").role(role)
                .createdAt(now).updatedAt(now).build());
    }

    private void login(User actor, String authority) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                actor.getId().toString(), null, List.of(new SimpleGrantedAuthority(authority))));
    }

    private int count(String table) {
        entityManager.flush();
        return jdbc.queryForObject("select count(*) from " + table + " where student_profile_id = ?",
                Integer.class, profile.getId());
    }

    private void assertError(ErrorCode expected, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(AppException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(expected));
    }
}
