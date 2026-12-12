# Chuyển Lead thành Customer — nền tảng

## API

`POST /api/v1/leads/{leadId}/convert`, có Bearer token và authority `LEADS.CONVERT`.
Counselor/role khác chỉ được convert Lead được giao; Manager/Admin có phạm vi toàn bộ.

```json
{
  "contractNumber": "HD-2026-001",
  "contractSignedAt": "2026-11-28T03:00:00",
  "notes": "Đã đối chiếu hợp đồng giấy do khách ký"
}
```

`contractSignedAt` dùng UTC theo quy ước LocalDateTime của dự án; không nhận thời điểm tương lai.
Số hợp đồng được bỏ khoảng trắng hai đầu, tối đa 80 ký tự; phân biệt hoa/thường như UNIQUE hiện tại.
Notes tùy chọn, tối đa 1.000 ký tự; chuỗi trắng được chuẩn hóa thành null.
Client không quyết định personId, customerId, status, convertedBy hoặc convertedAt.

## Xử lý

1. Kiểm tra quyền và phạm vi trước mọi kết quả, kể cả retry.
2. Khóa Lead; chỉ chuyển mới từ OPEN. Khóa Person trước khi kiểm tra Customer tồn tại.
3. Dùng nguyên personId của Lead. Bản đầu từ chối Person đã có Customer bằng 409;
   luồng sử dụng lại Customer cho nhu cầu mới sẽ được thiết kế riêng.
4. Pipeline phải dành cho LEAD, ACTIVE; stage đích phải có code WON,
   category WON, terminal=true và ACTIVE trong đúng pipeline.
5. Tạo Customer ACTIVE với mã CUS-UUID, ghi nhận Contract SIGNED,
   tạo LeadConversion, hai lịch sử và cập nhật Lead CONVERTED/convertedAt.
6. Tất cả cùng transaction; lỗi ở bất kỳ bước nào trước commit sẽ rollback.

Thông tin hợp đồng do người có quyền xác nhận sau khi kiểm tra giấy tờ.
Đây là ghi nhận hợp đồng đã ký ngoài hệ thống, không phải dịch vụ ký số hoặc tự xác minh chữ ký.
Chưa tạo Student Profile hoặc invoice/payment. Đã có API xem chi tiết Customer
`GET /api/v1/customers/{customerId}` (xem CUSTOMER_DETAIL.md); chưa có API sửa Customer/quản lý Contract.
Customer kế thừa counselor của Lead vào assigned_to, độc lập với người bấm convert.

## Retry và dữ liệu cũ

API trả HTTP 200 và ApiResponse<LeadConversionResponse> khi tạo thành công hoặc gửi lại cùng yêu cầu.
Lead đã CONVERTED: cùng số hợp đồng, thời điểm ký (chuẩn hóa microsecond) và notes
thì trả conversion cũ. Payload khác trả 409 LEAD_CONVERSION_CONFLICT, không sửa dữ liệu cũ.

V5 thêm contract_id, UNIQUE(contract_id) và FK kép để hợp đồng/conversion cùng Customer.
Giữ contract_id nullable cho conversion cũ; không tự tạo hợp đồng giả để backfill.
Retry conversion cũ thiếu hợp đồng liên kết trả 409 để đối soát riêng.
Customer.person_id và LeadConversion.lead_id vẫn có UNIQUE tại database.

## Giới hạn kiểm chứng

Integration test dùng H2 kiểm tra quyền, transaction, retry và tranh chấp trên cùng Lead.
FlywayMigrationSmokeTest/CI PostgreSQL kiểm tra migration và Hibernate validate khi có
MIGRATION_TEST_DB_URL, MIGRATION_TEST_DB_USERNAME, MIGRATION_TEST_DB_PASSWORD.
Không coi test H2 là bằng chứng đã kiểm chứng mọi hành vi PostgreSQL.
