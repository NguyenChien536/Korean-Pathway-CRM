package com.crm.korean_pathway_crm.auth.service;

import com.crm.korean_pathway_crm.auth.config.LoginRateLimitProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class LoginRateLimitService {
    private final StringRedisTemplate redisTemplate;
    private final LoginRateLimitProperties properties;

    // Nạp một script dùng lại cho các request; không tạo lại trong mỗi lần check().
    private final RedisScript<Long> loginRateLimitScript = RedisScript.of(
            new ClassPathResource("redis/login-rate-limit.lua"), Long.class);

    /**
     * Mỗi lần gọi tính là một request đăng nhập, kể cả khi thông tin đăng nhập sai.
     * Filter sẽ truyền định danh lấy từ request ở backend, không lấy từ body đăng nhập.
     *
     * @return 0 nếu được phép; số giây cần chờ nếu vượt giới hạn.
     */
    public long check(String clientId) {
        if (!properties.isEnabled()) {
            return 0;
        }
        if (clientId == null || clientId.isBlank()) {
            throw new IllegalArgumentException("Client identifier is required");
        }

        String key = properties.getKeyPrefix() + clientId;
        // KEYS[1] là key; ARGV[1] là windowSeconds; ARGV[2] là maxRequests.
        // Redis thực thi toàn bộ script mà không xen lệnh của request khác vào giữa.
        Long retryAfterSeconds = redisTemplate.execute(
                loginRateLimitScript,
                List.of(key),
                Long.toString(properties.getWindowSeconds()),
                Integer.toString(properties.getMaxRequests()));

        if (retryAfterSeconds == null || retryAfterSeconds < 0) {
            throw new IllegalStateException("Redis did not return a valid rate-limit decision");
        }
        // Lỗi kết nối Redis được ném ra ngoài, không biến lỗi kiểm tra thành quyền đi tiếp.
        return retryAfterSeconds;
    }
}
