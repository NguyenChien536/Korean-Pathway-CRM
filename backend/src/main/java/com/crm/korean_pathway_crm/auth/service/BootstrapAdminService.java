package com.crm.korean_pathway_crm.auth.service;

import com.crm.korean_pathway_crm.auth.config.BootstrapAdminProperties;
import com.crm.korean_pathway_crm.role.entity.Role;
import com.crm.korean_pathway_crm.role.enums.RoleStatus;
import com.crm.korean_pathway_crm.role.enums.SystemRoleCode;
import com.crm.korean_pathway_crm.role.repository.RoleRepository;
import com.crm.korean_pathway_crm.user.entity.User;
import com.crm.korean_pathway_crm.user.repository.UserRepository;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;

@Slf4j
@Service
@RequiredArgsConstructor
public class BootstrapAdminService {
    private final BootstrapAdminProperties properties;
    private final UserRepository users;
    private final RoleRepository roles;
    private final PasswordEncoder passwordEncoder;
    private final Validator validator;

    @Transactional
    public void initialize() {
        // Hash BCrypt giới hạn 72 byte, khác với số ký tự khi mật khẩu có Unicode.
        // Báo lỗi chung để stack trace không chứa giá trị password bị từ chối.
        if (!validator.validate(properties).isEmpty()
                || properties.getPassword().getBytes(StandardCharsets.UTF_8).length > 72
                || properties.getFullName().strip().length() < 2) {
            throw new IllegalStateException("Invalid bootstrap admin configuration. Check BOOTSTRAP_ADMIN_* variables; "
                    + "password must be 8-72 characters, at most 72 UTF-8 bytes, with upper/lowercase, digit and symbol.");
        }

        // Khóa role có sẵn trước khi kiểm tra: hai instance khởi động cùng lúc
        // phải chờ nhau, nên chỉ instance đầu tiên tạo admin. Flyway seed role trước runner.
        String adminCode = SystemRoleCode.SYSTEM_ADMIN.name();
        Role role = roles.findByCodeForUpdate(adminCode)
                .filter(candidate -> candidate.isSystem() && candidate.getStatus() == RoleStatus.ACTIVE)
                .orElseThrow(() -> new IllegalStateException("Active system role SYSTEM_ADMIN is required for bootstrap"));

        if (users.countActiveByRoleCode(adminCode) > 0) {
            // Không đổi password/role của admin cũ, kể cả khi Environment thay đổi.
            log.info("Bootstrap admin skipped: an active system administrator already exists");
            return;
        }

        String username = properties.getUsername().strip();
        String email = properties.getEmail().strip().toLowerCase(Locale.ROOT);
        if (username.length() < 2 || users.existsByUsernameIgnoreCase(username)
                || users.existsByEmailIgnoreCase(email)) {
            // Không nâng quyền hoặc kích hoạt lại tài khoản có username/email trùng.
            throw new IllegalStateException("Bootstrap admin identity is invalid or already in use; no account was changed");
        }

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        User admin = User.builder()
                .username(username)
                .email(email)
                .fullName(properties.getFullName().strip())
                .passwordHash(passwordEncoder.encode(properties.getPassword()))
                .role(role)
                .isActive(true)
                .passwordChangedAt(now)
                .createdAt(now)
                .updatedAt(now)
                .build();
        // createdBy/updatedBy để null vì đây là tài khoản khởi tạo, chưa có actor đăng nhập.
        users.saveAndFlush(admin);
        log.info("Bootstrap admin created; disable BOOTSTRAP_ADMIN_ENABLED and remove its password from Environment");
    }
}
