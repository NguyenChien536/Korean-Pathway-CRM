package com.crm.korean_pathway_crm.studentprofile;

import com.crm.korean_pathway_crm.customer.entity.Customer;
import com.crm.korean_pathway_crm.customer.enums.CustomerStatus;
import com.crm.korean_pathway_crm.customer.repository.CustomerRepository;
import com.crm.korean_pathway_crm.exception.AppException;
import com.crm.korean_pathway_crm.exception.ErrorCode;
import com.crm.korean_pathway_crm.person.entity.Person;
import com.crm.korean_pathway_crm.person.repository.PersonRepository;
import com.crm.korean_pathway_crm.role.entity.Role;
import com.crm.korean_pathway_crm.role.repository.RoleRepository;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileCreationRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileFilterRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileStageUpdateRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileStatusCancelRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.request.StudentProfileStatusUpdateRequest;
import com.crm.korean_pathway_crm.studentprofile.dto.response.StudentProfileStageResponse;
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
        "spring.datasource.url=jdbc:h2:mem:student_profile_create;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
@Transactional // Fixture của từng test được rollback, tránh pipeline/visa của test trước ảnh hưởng test sau.
class StudentProfileServiceIntegrationTest {
    @Autowired StudentProfileService service;
    @Autowired StudentProfileStageService stageService;
    @Autowired StudentProfileStatusService statusService;
    @Autowired StudentProfileRepository profiles;
    @Autowired CustomerRepository customers;
    @Autowired PersonRepository persons;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;

    private User counselor;
    private Customer customer;
    private UUID pipelineId;
    private UUID initialStageId;

    @BeforeEach
    void setUp() {
        counselor = createUser("COUNSELOR");
        Person person = persons.saveAndFlush(Person.builder().fullName("Nguyễn Văn An").build());
        customer = customers.saveAndFlush(Customer.builder().personId(person.getId())
                .customerNumber("CUS-" + UUID.randomUUID()).assignedTo(counselor.getId()).build());
        pipelineId = UUID.randomUUID();
        initialStageId = UUID.randomUUID();
        jdbc.update("""
                insert into pipelines (id, code, name, entity_type, is_default, status, created_at, updated_at)
                values (?, ?, 'Student', 'STUDENT_PROFILE', true, 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, pipelineId, pipelineId.toString());
        jdbc.update("""
                insert into pipeline_stages (id, pipeline_id, code, name, order_index, category,
                    is_initial, is_terminal, status, created_at)
                values (?, ?, 'DOCUMENT_PREPARATION', 'Prepare', 10, 'OPEN', true, false, 'ACTIVE', CURRENT_TIMESTAMP)
                """, initialStageId, pipelineId);
        jdbc.update("insert into visa_types (code, name, status) values ('D-4-1', 'Language', 'ACTIVE')");
        login(counselor, "PROFILES.CREATE");
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void readsOnlyAssignedProfilesBeforePaginationAndHidesDeletedProfiles() {
        var own = service.create(request());
        var hidden = service.create(request());
        var removed = profiles.findById(hidden.getId()).orElseThrow();
        removed.setDeletedAt(LocalDateTime.now(ZoneOffset.UTC));
        profiles.saveAndFlush(removed);
        User other = createUser("COUNSELOR");
        var copy = com.crm.korean_pathway_crm.studentprofile.entity.StudentProfile.builder()
                .customerId(customer.getId()).profileNumber("PRO-" + UUID.randomUUID())
                .pipelineId(pipelineId).stageId(initialStageId).counselorId(other.getId()).build();
        profiles.saveAndFlush(copy);
        login(counselor, "PROFILES.READ");
        var filter = new StudentProfileFilterRequest();
        filter.setSize(1);
        assertThat(service.getAll(filter).getTotalElements()).isEqualTo(1);
        assertThat(service.getAll(filter).getContent().get(0).getId()).isEqualTo(own.getId());
        assertThat(service.getById(own.getId()).getId()).isEqualTo(own.getId());
        assertError(ErrorCode.PROFILE_NOT_FOUND, () -> service.getById(copy.getId()));
        assertError(ErrorCode.PROFILE_NOT_FOUND, () -> service.getById(hidden.getId()));
        filter.setCounselorId(other.getId());
        assertThat(service.getAll(filter).getTotalElements()).isZero();
        login(createUser("MANAGER"), "PROFILES.READ");
        assertThat(service.getAll(new StudentProfileFilterRequest()).getTotalElements()).isEqualTo(2);
        assertThat(service.getById(copy.getId()).getId()).isEqualTo(copy.getId());
    }

    @Test
    void profileReadRequiresAuthorityAndRejectsInvalidSorting() {
        var own = service.create(request());
        assertThatThrownBy(() -> service.getById(own.getId())).isInstanceOf(AccessDeniedException.class);
        login(counselor, "PROFILES.READ");
        var filter = new StudentProfileFilterRequest();
        filter.setSortBy("passwordHash");
        assertError(ErrorCode.INVALID_PARAMETER, () -> service.getAll(filter));
    }

    @Test
    void createsProfileWithServerOwnedFieldsAndInitialHistory() {
        StudentProfileCreationRequest request = request();
        request.setTargetMajor("  Korean language  ");
        request.setVisaTypeCode(" d-4-1 ");
        var response = service.create(request);

        assertThat(response.getId()).isNotNull();
        assertThat(response.getCustomerId()).isEqualTo(customer.getId());
        assertThat(response.getProfileNumber()).startsWith("PRO-");
        assertThat(response.getPipelineId()).isEqualTo(pipelineId);
        assertThat(response.getStageId()).isEqualTo(initialStageId);
        assertThat(response.getCounselorId()).isEqualTo(counselor.getId());
        assertThat(response.getTargetMajor()).isEqualTo("Korean language");
        assertThat(response.getVisaTypeCode()).isEqualTo("D-4-1");
        assertThat(response.getStatus()).isEqualTo(StudentProfileStatus.OPEN);
        assertThat(response.getCreatedBy()).isEqualTo(counselor.getId());
        assertThat(profiles.findById(response.getId()).orElseThrow().getCurrencyCode()).isEqualTo("VND");
        assertThat(count("stage_history", response.getId())).isEqualTo(1);
        assertThat(count("student_profile_status_history", response.getId())).isEqualTo(1);
    }

    @Test
    void oneCustomerMayHaveSeparateProfileCycles() {
        var first = service.create(request());
        var second = service.create(request());
        assertThat(first.getId()).isNotEqualTo(second.getId());
        assertThat(first.getProfileNumber()).isNotEqualTo(second.getProfileNumber());
        assertThat(first.getCustomerId()).isEqualTo(second.getCustomerId());
    }

    @Test
    void rejectsOtherCounselorEvenWithCreateAuthority() {
        login(createUser("COUNSELOR"), "PROFILES.CREATE");
        assertError(ErrorCode.CUSTOMER_NOT_FOUND, () -> service.create(request()));
        assertThat(profiles.count()).isZero();
    }

    @Test
    void rejectsCustomerThatIsBlockedOrHasDeletedPerson() {
        customer.setStatus(CustomerStatus.BLOCKED);
        customers.saveAndFlush(customer);
        assertError(ErrorCode.CUSTOMER_NOT_ELIGIBLE_FOR_PROFILE, () -> service.create(request()));
        customer.setStatus(CustomerStatus.ACTIVE);
        customers.saveAndFlush(customer);
        Person person = persons.findById(customer.getPersonId()).orElseThrow();
        person.setDeletedAt(LocalDateTime.now(ZoneOffset.UTC));
        persons.saveAndFlush(person);
        assertError(ErrorCode.CUSTOMER_NOT_FOUND, () -> service.create(request()));
        assertThat(profiles.count()).isZero();
    }

    @Test
    void rejectsInactiveVisaAndUnavailableInitialStage() {
        jdbc.update("update visa_types set status = 'INACTIVE' where code = 'D-4-1'");
        StudentProfileCreationRequest request = request();
        request.setVisaTypeCode("D-4-1");
        assertError(ErrorCode.VISA_TYPE_UNAVAILABLE, () -> service.create(request));
        jdbc.update("update pipeline_stages set status = 'INACTIVE' where id = ?", initialStageId);
        assertError(ErrorCode.PROFILE_INITIAL_STAGE_NOT_CONFIGURED, () -> service.create(request()));
        assertThat(profiles.count()).isZero();
    }

    @Test
    void requiresProfilePipelineAndAuthority() {
        jdbc.update("update pipelines set status = 'INACTIVE' where id = ?", pipelineId);
        assertError(ErrorCode.PROFILE_PIPELINE_NOT_CONFIGURED, () -> service.create(request()));
        jdbc.update("update pipelines set status = 'ACTIVE' where id = ?", pipelineId);
        login(counselor, "CUSTOMERS.READ");
        assertThatThrownBy(() -> service.create(request())).isInstanceOf(AccessDeniedException.class);
        assertThat(profiles.count()).isZero();
    }

    @Test
    void listsOnlyActiveOpenStagesFromProfilesOwnPipelineInOrder() {
        var profile = service.create(request());
        UUID next = addStage(pipelineId, "TRANSLATION", 20, "OPEN", false, "ACTIVE");
        addStage(pipelineId, "OLD", 30, "OPEN", false, "INACTIVE");
        addStage(pipelineId, "DONE", 40, "WON", true, "ACTIVE");
        login(counselor, "PROFILES.READ");
        assertThat(stageService.getAvailableStages(profile.getId()))
                .extracting(StudentProfileStageResponse::getId)
                .containsExactly(initialStageId, next);
    }

    @Test
    void changesStageWithAuditAndRejectsStaleRequestWithoutAdditionalHistory() {
        var profile = service.create(request());
        UUID next = addStage(pipelineId, "TRANSLATION", 20, "OPEN", false, "ACTIVE");
        login(counselor, "PROFILES.UPDATE");
        var change = stageRequest(initialStageId, next);
        change.setReason("  Đã nhận đủ giấy tờ  ");
        var response = stageService.updateStage(profile.getId(), change);
        assertThat(response.getStageId()).isEqualTo(next);
        assertThat(response.getStatus()).isEqualTo(StudentProfileStatus.OPEN);
        assertThat(profiles.findById(profile.getId()).orElseThrow().getUpdatedBy()).isEqualTo(counselor.getId());
        assertThat(count("stage_history", profile.getId())).isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "select reason from stage_history where student_profile_id = ? and from_stage_id = ?",
                String.class, profile.getId(), initialStageId)).isEqualTo("Đã nhận đủ giấy tờ");
        assertError(ErrorCode.CONCURRENT_MODIFICATION, () -> stageService.updateStage(profile.getId(), change));
        var noOp = stageRequest(next, next);
        noOp.setExpectedVersion(response.getVersion());
        assertThat(stageService.updateStage(profile.getId(), noOp).getStageId()).isEqualTo(next);
        assertThat(count("stage_history", profile.getId())).isEqualTo(2);
    }

    @Test
    void stageApisRequireAuthorityAndHideOtherCounselorsOrDeletedProfiles() {
        var profile = service.create(request());
        assertThatThrownBy(() -> stageService.getAvailableStages(profile.getId()))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> stageService.updateStage(profile.getId(), stageRequest(initialStageId, initialStageId)))
                .isInstanceOf(AccessDeniedException.class);
        login(createUser("COUNSELOR"), "PROFILES.READ");
        assertError(ErrorCode.PROFILE_NOT_FOUND, () -> stageService.getAvailableStages(profile.getId()));
        login(createUser("COUNSELOR"), "PROFILES.UPDATE");
        assertError(ErrorCode.PROFILE_NOT_FOUND,
                () -> stageService.updateStage(profile.getId(), stageRequest(initialStageId, initialStageId)));
        login(createUser("MANAGER"), "PROFILES.READ");
        assertThat(stageService.getAvailableStages(profile.getId())).hasSize(1);
        var deleted = profiles.findById(profile.getId()).orElseThrow();
        deleted.setDeletedAt(LocalDateTime.now(ZoneOffset.UTC));
        profiles.saveAndFlush(deleted);
        assertError(ErrorCode.PROFILE_NOT_FOUND, () -> stageService.getAvailableStages(profile.getId()));
        login(counselor, "PROFILES.UPDATE");
        assertError(ErrorCode.PROFILE_NOT_FOUND,
                () -> stageService.updateStage(profile.getId(), stageRequest(initialStageId, initialStageId)));
    }

    @Test
    void rejectsClosedProfileAndInvalidTargetOrPipeline() {
        var profile = service.create(request());
        UUID inactive = addStage(pipelineId, "OLD", 20, "OPEN", false, "INACTIVE");
        UUID terminal = addStage(pipelineId, "DONE", 30, "WON", true, "ACTIVE");
        UUID otherPipeline = UUID.randomUUID();
        jdbc.update("""
                insert into pipelines (id, code, name, entity_type, is_default, status, created_at, updated_at)
                values (?, ?, 'Lead', 'LEAD', false, 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, otherPipeline, otherPipeline.toString());
        UUID foreignStage = addStage(otherPipeline, "NEW", 10, "OPEN", false, "ACTIVE");
        login(counselor, "PROFILES.UPDATE");
        for (UUID target : List.of(inactive, terminal, foreignStage, UUID.randomUUID())) {
            assertError(ErrorCode.PROFILE_STAGE_UNAVAILABLE,
                    () -> stageService.updateStage(profile.getId(), stageRequest(initialStageId, target)));
        }
        var entity = profiles.findById(profile.getId()).orElseThrow();
        for (StudentProfileStatus status : List.of(StudentProfileStatus.ON_HOLD,
                StudentProfileStatus.COMPLETED, StudentProfileStatus.CANCELLED)) {
            entity.setStatus(status);
            profiles.saveAndFlush(entity);
            assertError(ErrorCode.PROFILE_NOT_MODIFIABLE,
                    () -> stageService.updateStage(profile.getId(), stageRequest(initialStageId, initialStageId)));
        }
        entity.setStatus(StudentProfileStatus.OPEN);
        profiles.saveAndFlush(entity);
        jdbc.update("update pipelines set status = 'INACTIVE' where id = ?", pipelineId);
        // Xóa cache persistence để đọc lại pipeline đã đổi bằng JDBC.
        entityManager.clear();
        assertError(ErrorCode.PROFILE_PIPELINE_UNAVAILABLE,
                () -> stageService.updateStage(profile.getId(), stageRequest(initialStageId, initialStageId)));
        assertThat(count("stage_history", profile.getId())).isEqualTo(1);
    }

    @Test
    void pausesAndResumesWithoutChangingStageOrOpeningTime() {
        var profile = service.create(request());
        login(counselor, "PROFILES.UPDATE");
        var hold = statusRequest(StudentProfileStatus.OPEN, StudentProfileStatus.ON_HOLD, "  Chờ bổ sung tài chính  ");
        var paused = statusService.updateStatus(profile.getId(), hold);
        assertThat(paused.getStatus()).isEqualTo(StudentProfileStatus.ON_HOLD);
        assertThat(paused.getStageId()).isEqualTo(profile.getStageId());
        assertThat(paused.getOpenedAt()).isEqualTo(profile.getOpenedAt());
        assertError(ErrorCode.PROFILE_NOT_MODIFIABLE,
                () -> stageService.updateStage(profile.getId(), stageRequest(initialStageId, initialStageId)));
        assertThat(jdbc.queryForObject(
                "select reason from student_profile_status_history where student_profile_id = ? and from_status = 'OPEN'",
                String.class, profile.getId())).isEqualTo("Chờ bổ sung tài chính");

        var resume = statusRequest(StudentProfileStatus.ON_HOLD, StudentProfileStatus.OPEN, "   ");
        resume.setExpectedVersion(paused.getVersion());
        var resumed = statusService.updateStatus(profile.getId(), resume);
        assertThat(resumed.getStatus()).isEqualTo(StudentProfileStatus.OPEN);
        assertThat(resumed.getStageId()).isEqualTo(profile.getStageId());
        assertThat(resumed.getOpenedAt()).isEqualTo(profile.getOpenedAt());
        var stored = profiles.findById(profile.getId()).orElseThrow();
        assertThat(stored.getClosedAt()).isNull();
        assertThat(stored.getUpdatedBy()).isEqualTo(counselor.getId());
        assertThat(count("student_profile_status_history", profile.getId())).isEqualTo(3);
        assertThat(count("stage_history", profile.getId())).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select changed_by from student_profile_status_history where student_profile_id = ? and from_status = 'ON_HOLD'",
                UUID.class, profile.getId())).isEqualTo(counselor.getId());
    }

    @Test
    void repeatingDesiredStatusDoesNotAddHistoryOrModifyAudit() {
        var profile = service.create(request());
        login(counselor, "PROFILES.UPDATE");
        var hold = statusRequest(StudentProfileStatus.OPEN, StudentProfileStatus.ON_HOLD, "Chờ giấy tờ");
        statusService.updateStatus(profile.getId(), hold);
        var updatedAt = profiles.findById(profile.getId()).orElseThrow().getUpdatedAt();
        assertThat(statusService.updateStatus(profile.getId(), hold).getStatus())
                .isEqualTo(StudentProfileStatus.ON_HOLD);
        assertThat(profiles.findById(profile.getId()).orElseThrow().getUpdatedAt()).isEqualTo(updatedAt);
        assertThat(count("student_profile_status_history", profile.getId())).isEqualTo(2);

        var resume = statusRequest(StudentProfileStatus.ON_HOLD, StudentProfileStatus.OPEN, null);
        resume.setExpectedVersion(profiles.findById(profile.getId()).orElseThrow().getVersion());
        statusService.updateStatus(profile.getId(), resume);
        statusService.updateStatus(profile.getId(), resume);
        assertThat(count("student_profile_status_history", profile.getId())).isEqualTo(3);
    }

    @Test
    void requiresHoldReasonAndRejectsStaleOrUnsupportedRequests() {
        var profile = service.create(request());
        login(counselor, "PROFILES.UPDATE");
        for (String reason : new String[] {null, "", "  \t "}) {
            assertError(ErrorCode.PROFILE_HOLD_REASON_REQUIRED, () -> statusService.updateStatus(profile.getId(),
                    statusRequest(StudentProfileStatus.OPEN, StudentProfileStatus.ON_HOLD, reason)));
        }
        assertError(ErrorCode.CONCURRENT_MODIFICATION, () -> statusService.updateStatus(profile.getId(),
                statusRequest(StudentProfileStatus.ON_HOLD, StudentProfileStatus.ON_HOLD, "Chờ giấy tờ")));
        for (StudentProfileStatus closed : List.of(StudentProfileStatus.COMPLETED, StudentProfileStatus.CANCELLED)) {
            assertError(ErrorCode.PROFILE_STATUS_TRANSITION_NOT_ALLOWED, () -> statusService.updateStatus(profile.getId(),
                    statusRequest(StudentProfileStatus.OPEN, closed, "Lý do")));
        }
        assertError(ErrorCode.INVALID_REQUEST, () -> statusService.updateStatus(profile.getId(),
                statusRequest(null, StudentProfileStatus.ON_HOLD, "Lý do")));
        assertError(ErrorCode.INVALID_REQUEST, () -> statusService.updateStatus(profile.getId(),
                statusRequest(StudentProfileStatus.OPEN, null, "Lý do")));
        assertError(ErrorCode.INVALID_REQUEST, () -> statusService.updateStatus(profile.getId(),
                statusRequest(StudentProfileStatus.OPEN, StudentProfileStatus.ON_HOLD, "x".repeat(1001))));
        assertError(ErrorCode.INVALID_REQUEST, () -> statusService.updateStatus(profile.getId(), null));
        assertError(ErrorCode.INVALID_REQUEST, () -> statusService.updateStatus(null,
                statusRequest(StudentProfileStatus.OPEN, StudentProfileStatus.ON_HOLD, "Lý do")));
        assertThat(count("student_profile_status_history", profile.getId())).isEqualTo(1);
    }

    @Test
    void statusChangesRequireAuthorityAndRecordScopeIncludingNoOp() {
        var profile = service.create(request());
        var hold = statusRequest(StudentProfileStatus.OPEN, StudentProfileStatus.ON_HOLD, "Chờ giấy tờ");
        assertThatThrownBy(() -> statusService.updateStatus(profile.getId(), hold))
                .isInstanceOf(AccessDeniedException.class);
        login(createUser("COUNSELOR"), "PROFILES.UPDATE");
        assertError(ErrorCode.PROFILE_NOT_FOUND, () -> statusService.updateStatus(profile.getId(), hold));
        assertError(ErrorCode.PROFILE_NOT_FOUND, () -> statusService.updateStatus(UUID.randomUUID(), hold));
        login(createUser("MANAGER"), "PROFILES.UPDATE");
        assertThat(statusService.updateStatus(profile.getId(), hold).getStatus()).isEqualTo(StudentProfileStatus.ON_HOLD);
        login(createUser("COUNSELOR"), "PROFILES.UPDATE");
        assertError(ErrorCode.PROFILE_NOT_FOUND, () -> statusService.updateStatus(profile.getId(), hold));
        login(createUser("SYSTEM_ADMIN"), "PROFILES.UPDATE");
        var resume = statusRequest(StudentProfileStatus.ON_HOLD, StudentProfileStatus.OPEN, null);
        resume.setExpectedVersion(profiles.findById(profile.getId()).orElseThrow().getVersion());
        assertThat(statusService.updateStatus(profile.getId(), resume).getStatus())
                .isEqualTo(StudentProfileStatus.OPEN);
        var deleted = profiles.findById(profile.getId()).orElseThrow();
        deleted.setDeletedAt(LocalDateTime.now(ZoneOffset.UTC));
        profiles.saveAndFlush(deleted);
        assertError(ErrorCode.PROFILE_NOT_FOUND, () -> statusService.updateStatus(profile.getId(), hold));
    }

    @Test
    void closedProfilesCannotBeResumedOrPaused() {
        var profile = service.create(request());
        login(counselor, "PROFILES.UPDATE");
        var stored = profiles.findById(profile.getId()).orElseThrow();
        for (StudentProfileStatus closed : List.of(StudentProfileStatus.COMPLETED, StudentProfileStatus.CANCELLED)) {
            stored.setStatus(closed);
            stored.setClosedAt(LocalDateTime.now(ZoneOffset.UTC));
            profiles.saveAndFlush(stored);
            assertError(ErrorCode.PROFILE_STATUS_TRANSITION_NOT_ALLOWED, () -> statusService.updateStatus(profile.getId(),
                    statusRequest(closed, StudentProfileStatus.OPEN, null)));
        }
        assertThat(count("student_profile_status_history", profile.getId())).isEqualTo(1);
    }

    @Test
    void cancelsOpenProfileAndRecordsHistory() {
        // ARRANGE: Tạo một Profile đang OPEN.
        // setUp() đã đăng nhập counselor với quyền PROFILES.CREATE.
        var profile = service.create(request());

        // Tạo stage hủy trong pipeline đang dùng cho bài test.
        UUID cancelledStageId = addStage(
                pipelineId,
                "CANCELLED",
                90,
                "LOST",
                true,
                "ACTIVE"
        );

        // Chuyển quyền của người đăng nhập để gọi chức năng hủy.
        login(counselor, "PROFILES.UPDATE");

        var cancelRequest = new StudentProfileStatusCancelRequest();

        cancelRequest.setExpectedVersion(0L);
        cancelRequest.setExpectedStatus(StudentProfileStatus.OPEN);
        cancelRequest.setExpectedStageId(profile.getStageId());
        cancelRequest.setReason("  Gia đình chưa đủ tài chính  ");

        // ACT: Gọi chức năng cần kiểm tra.
        var result = statusService.cancel(profile.getId(), cancelRequest);

        // ASSERT: Kiểm tra dữ liệu trả về.
        assertThat(result.getId()).isEqualTo(profile.getId());
        assertThat(result.getStatus())
                .isEqualTo(StudentProfileStatus.CANCELLED);
        assertThat(result.getStageId()).isEqualTo(cancelledStageId);

        // Đẩy dữ liệu xuống DB và bỏ các entity đang được giữ trong bộ nhớ.
        entityManager.flush();
        entityManager.clear();

        // Đọc lại để kiểm tra dữ liệu đã ghi xuống database test.
        var stored = profiles.findById(profile.getId()).orElseThrow();

        assertThat(stored.getStatus())
                .isEqualTo(StudentProfileStatus.CANCELLED);
        assertThat(stored.getStageId()).isEqualTo(cancelledStageId);
        assertThat(stored.getClosedAt()).isNotNull();
        assertThat(stored.getUpdatedBy()).isEqualTo(counselor.getId());

        // Khi tạo Profile đã có một history mỗi loại.
        // Hủy thành công phải thêm một history mỗi loại nữa.
        assertThat(count("student_profile_status_history", profile.getId()))
                .isEqualTo(2);
        assertThat(count("stage_history", profile.getId()))
                .isEqualTo(2);
    }

    @Test
    void cancelRejectsChangedStageWithUnchangedStatus() {
        var profile = service.create(request());
        addStage(pipelineId, "CANCELLED", 90, "LOST", true, "ACTIVE");
        UUID translation = addStage(pipelineId, "TRANSLATION", 20, "OPEN", false, "ACTIVE");
        login(counselor, "PROFILES.UPDATE");
        var cancel = cancelRequest(initialStageId);

        // Màn hình giữ stage cũ, nhưng người khác đã chuyển hồ sơ sang bước tiếp theo.
        stageService.updateStage(profile.getId(), stageRequest(initialStageId, translation));

        assertError(ErrorCode.CONCURRENT_MODIFICATION, () -> statusService.cancel(profile.getId(), cancel));
        var stored = profiles.findById(profile.getId()).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(StudentProfileStatus.OPEN);
        assertThat(stored.getStageId()).isEqualTo(translation);
        assertThat(stored.getClosedAt()).isNull();
        assertThat(count("student_profile_status_history", profile.getId())).isEqualTo(1);
        assertThat(count("stage_history", profile.getId())).isEqualTo(2);
    }

    @Test
    void cancelRejectsChangedStatusWithUnchangedStage() {
        var profile = service.create(request());
        addStage(pipelineId, "CANCELLED", 90, "LOST", true, "ACTIVE");
        login(counselor, "PROFILES.UPDATE");
        var cancel = cancelRequest(profiles.findById(profile.getId()).orElseThrow().getStageId());

        // Tạm dừng giữ nguyên stage, nhưng yêu cầu hủy vẫn mang status OPEN cũ.
        statusService.updateStatus(profile.getId(),
                statusRequest(StudentProfileStatus.OPEN, StudentProfileStatus.ON_HOLD, "Chờ giấy tờ"));

        assertError(ErrorCode.CONCURRENT_MODIFICATION, () -> statusService.cancel(profile.getId(), cancel));
        var stored = profiles.findById(profile.getId()).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(StudentProfileStatus.ON_HOLD);
        assertThat(stored.getStageId()).isEqualTo(initialStageId);
        assertThat(stored.getClosedAt()).isNull();
        assertThat(count("student_profile_status_history", profile.getId())).isEqualTo(2);
        assertThat(count("stage_history", profile.getId())).isEqualTo(1);
    }

    @Test
    void cancelsHeldProfileWithEqualStageUuidFromAnotherObject() {
        var profile = service.create(request());
        UUID cancelledStage = addStage(pipelineId, "CANCELLED", 90, "LOST", true, "ACTIVE");
        login(counselor, "PROFILES.UPDATE");
        statusService.updateStatus(profile.getId(),
                statusRequest(StudentProfileStatus.OPEN, StudentProfileStatus.ON_HOLD, "Chờ giấy tờ"));
        var cancel = cancelRequest(UUID.fromString(initialStageId.toString()));
        cancel.setExpectedVersion(profiles.findById(profile.getId()).orElseThrow().getVersion());
        cancel.setExpectedStatus(StudentProfileStatus.ON_HOLD);

        // UUID được deserialize từ HTTP là object khác nhưng có cùng giá trị.
        assertThat(cancel.getExpectedStageId()).isNotSameAs(initialStageId);
        var result = statusService.cancel(profile.getId(), cancel);

        assertThat(result.getStatus()).isEqualTo(StudentProfileStatus.CANCELLED);
        assertThat(result.getStageId()).isEqualTo(cancelledStage);
        assertThat(count("student_profile_status_history", profile.getId())).isEqualTo(3);
        assertThat(count("stage_history", profile.getId())).isEqualTo(2);
    }

    @Test
    void repeatingCancellationPreservesHistoryReasonAndClosingTime() {
        var profile = service.create(request());
        addStage(pipelineId, "CANCELLED", 90, "LOST", true, "ACTIVE");
        login(counselor, "PROFILES.UPDATE");
        var cancel = cancelRequest(initialStageId);
        statusService.cancel(profile.getId(), cancel);
        entityManager.flush();
        entityManager.clear();
        var before = profiles.findById(profile.getId()).orElseThrow();
        var closedAt = before.getClosedAt();
        var updatedAt = before.getUpdatedAt();

        statusService.cancel(profile.getId(), cancel);
        entityManager.flush();
        entityManager.clear();

        var after = profiles.findById(profile.getId()).orElseThrow();
        assertThat(after.getClosedAt()).isEqualTo(closedAt);
        assertThat(after.getUpdatedAt()).isEqualTo(updatedAt);
        assertThat(count("student_profile_status_history", profile.getId())).isEqualTo(2);
        assertThat(count("stage_history", profile.getId())).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                select reason from student_profile_status_history
                where student_profile_id = ? and to_status = 'CANCELLED'
                """, String.class, profile.getId())).isEqualTo("Gia đình chưa đủ tài chính");
    }

    @Test
    void cancellationRequiresAuthorityAndScopeEvenWhenAlreadyCancelled() {
        var profile = service.create(request());
        addStage(pipelineId, "CANCELLED", 90, "LOST", true, "ACTIVE");
        var cancel = cancelRequest(initialStageId);
        assertThatThrownBy(() -> statusService.cancel(profile.getId(), cancel))
                .isInstanceOf(AccessDeniedException.class);
        login(createUser("COUNSELOR"), "PROFILES.UPDATE");
        assertError(ErrorCode.PROFILE_NOT_FOUND, () -> statusService.cancel(profile.getId(), cancel));
        assertError(ErrorCode.PROFILE_NOT_FOUND, () -> statusService.cancel(UUID.randomUUID(), cancel));

        login(createUser("MANAGER"), "PROFILES.UPDATE");
        assertThat(statusService.cancel(profile.getId(), cancel).getStatus())
                .isEqualTo(StudentProfileStatus.CANCELLED);
        login(createUser("COUNSELOR"), "PROFILES.UPDATE");
        assertError(ErrorCode.PROFILE_NOT_FOUND, () -> statusService.cancel(profile.getId(), cancel));
        login(createUser("SYSTEM_ADMIN"), "PROFILES.UPDATE");
        assertThat(statusService.cancel(profile.getId(), cancel).getStatus())
                .isEqualTo(StudentProfileStatus.CANCELLED);

        var stored = profiles.findById(profile.getId()).orElseThrow();
        stored.setDeletedAt(LocalDateTime.now(ZoneOffset.UTC));
        profiles.saveAndFlush(stored);
        assertError(ErrorCode.PROFILE_NOT_FOUND, () -> statusService.cancel(profile.getId(), cancel));
    }

    @Test
    void completedProfileCannotBeCancelled() {
        var profile = service.create(request());
        var stored = profiles.findById(profile.getId()).orElseThrow();
        stored.setStatus(StudentProfileStatus.COMPLETED);
        stored.setClosedAt(LocalDateTime.now(ZoneOffset.UTC));
        profiles.saveAndFlush(stored);
        login(counselor, "PROFILES.UPDATE");

        assertError(ErrorCode.PROFILE_CANCEL_NOT_ALLOWED,
                () -> statusService.cancel(profile.getId(), cancelRequest(initialStageId)));
        assertThat(count("student_profile_status_history", profile.getId())).isEqualTo(1);
        assertThat(count("stage_history", profile.getId())).isEqualTo(1);
    }

    @Test
    void cancellationRejectsInvalidRequestBeforeWritingHistory() {
        var profile = service.create(request());
        login(counselor, "PROFILES.UPDATE");
        for (String reason : new String[] {null, "", "   ", "x".repeat(1001)}) {
            var cancel = cancelRequest(initialStageId);
            cancel.setReason(reason);
            assertError(ErrorCode.INVALID_REQUEST, () -> statusService.cancel(profile.getId(), cancel));
        }
        for (StudentProfileStatus expected : new StudentProfileStatus[] {
                null, StudentProfileStatus.CANCELLED, StudentProfileStatus.COMPLETED}) {
            var cancel = cancelRequest(initialStageId);
            cancel.setExpectedStatus(expected);
            assertError(ErrorCode.INVALID_REQUEST, () -> statusService.cancel(profile.getId(), cancel));
        }
        assertError(ErrorCode.INVALID_REQUEST, () -> statusService.cancel(profile.getId(), cancelRequest(null)));
        assertError(ErrorCode.INVALID_REQUEST, () -> statusService.cancel(profile.getId(), null));
        assertError(ErrorCode.INVALID_REQUEST, () -> statusService.cancel(null, cancelRequest(initialStageId)));
        assertThat(count("student_profile_status_history", profile.getId())).isEqualTo(1);
        assertThat(count("stage_history", profile.getId())).isEqualTo(1);
    }

    @Test
    void cancellationRequiresActivePipelineAndValidTerminalStage() {
        var profile = service.create(request());
        login(counselor, "PROFILES.UPDATE");
        var cancel = cancelRequest(initialStageId);
        assertError(ErrorCode.PROFILE_CANCEL_STAGE_UNAVAILABLE, () -> statusService.cancel(profile.getId(), cancel));
        UUID stage = addStage(pipelineId, "CANCELLED", 90, "LOST", true, "INACTIVE");
        assertError(ErrorCode.PROFILE_CANCEL_STAGE_UNAVAILABLE, () -> statusService.cancel(profile.getId(), cancel));
        jdbc.update("update pipeline_stages set status = 'ACTIVE', is_terminal = false where id = ?", stage);
        assertError(ErrorCode.PROFILE_CANCEL_STAGE_UNAVAILABLE, () -> statusService.cancel(profile.getId(), cancel));
        jdbc.update("update pipeline_stages set is_terminal = true, category = 'OPEN' where id = ?", stage);
        assertError(ErrorCode.PROFILE_CANCEL_STAGE_UNAVAILABLE, () -> statusService.cancel(profile.getId(), cancel));
        jdbc.update("update pipeline_stages set category = 'LOST' where id = ?", stage);
        jdbc.update("update pipelines set status = 'INACTIVE' where id = ?", pipelineId);
        entityManager.flush(); // Giữ các history khởi tạo đang chờ ghi trước khi clear.
        entityManager.clear(); // Truy vấn JDBC vừa đổi pipeline; bỏ bản ACTIVE đang được JPA giữ trong bộ nhớ.
        assertError(ErrorCode.PROFILE_PIPELINE_UNAVAILABLE, () -> statusService.cancel(profile.getId(), cancel));
        assertThat(profiles.findById(profile.getId()).orElseThrow().getStatus()).isEqualTo(StudentProfileStatus.OPEN);
        assertThat(count("student_profile_status_history", profile.getId())).isEqualTo(1);
        assertThat(count("stage_history", profile.getId())).isEqualTo(1);
    }

    private StudentProfileStatusCancelRequest cancelRequest(UUID expectedStageId) {
        var request = new StudentProfileStatusCancelRequest();
        request.setExpectedVersion(0L);
        request.setExpectedStatus(StudentProfileStatus.OPEN);
        request.setExpectedStageId(expectedStageId);
        request.setReason("  Gia đình chưa đủ tài chính  ");
        return request;
    }

    private StudentProfileStatusUpdateRequest statusRequest(
            StudentProfileStatus expected, StudentProfileStatus target, String reason) {
        var request = new StudentProfileStatusUpdateRequest();
        request.setExpectedVersion(0L);
        request.setExpectedStatus(expected);
        request.setTargetStatus(target);
        request.setReason(reason);
        return request;
    }

    private UUID addStage(UUID pipeline, String code, int order, String category, boolean terminal, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into pipeline_stages (id, pipeline_id, code, name, order_index, category,
                    is_initial, is_terminal, status, created_at)
                values (?, ?, ?, ?, ?, ?, false, ?, ?, CURRENT_TIMESTAMP)
                """, id, pipeline, code, code, order, category, terminal, status);
        return id;
    }

    private StudentProfileStageUpdateRequest stageRequest(
            UUID expected, UUID target) {
        var request = new StudentProfileStageUpdateRequest();
        request.setExpectedVersion(0L);
        request.setExpectedStageId(expected);
        request.setTargetStageId(target);
        return request;
    }

    private StudentProfileCreationRequest request() {
        StudentProfileCreationRequest request = new StudentProfileCreationRequest();
        request.setCustomerId(customer.getId());
        request.setTargetIntake("2027 Spring");
        return request;
    }

    private User createUser(String code) {
        Role role = roles.findByCodeIgnoreCase(code).orElseGet(() -> roles.saveAndFlush(
                Role.builder().code(code).name(code).build()));
        String username = UUID.randomUUID().toString();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        return users.saveAndFlush(User.builder().username(username).email(username + "@test.local")
                .fullName("Counselor").passwordHash("test-only").role(role)
                .createdAt(now).updatedAt(now).build());
    }

    private void login(User actor, String authority) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                actor.getId().toString(), null, List.of(new SimpleGrantedAuthority(authority))));
    }

    private int count(String table, UUID profileId) {
        entityManager.flush();
        return jdbc.queryForObject("select count(*) from " + table + " where student_profile_id = ?",
                Integer.class, profileId);
    }

    private void assertError(ErrorCode expected, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(AppException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(expected));
    }
}
