-- KEYS[1]: key bộ đếm của một IP.
-- ARGV[1]: độ dài cửa sổ, tính bằng giây.
-- ARGV[2]: số request tối đa.
local count = redis.call("INCR", KEYS[1])
local ttl = redis.call("TTL", KEYS[1])

-- Chỉ tạo cửa sổ khi request đầu tiên đến, hoặc sửa key bị thiếu thời hạn.
-- Request tiếp theo, kể cả request bị chặn, không kéo dài thời gian chờ.
if count == 1 or ttl < 0 then
    redis.call("EXPIRE", KEYS[1], ARGV[1])
    ttl = tonumber(ARGV[1])
end

if count > tonumber(ARGV[2]) then
    -- TTL có thể là 0 khi gần hết hạn; vẫn phải phân biệt với kết quả được phép.
    return math.max(ttl, 1)
end

return 0
