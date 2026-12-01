# Xem Customer sau khi chuyển đổi Lead

## Thử bằng Postman

1. Đăng nhập và lấy access token như các API hiện tại.
2. Gọi `POST /api/v1/leads/{leadId}/convert` với hợp đồng đã ký.
3. Lấy **customerId** trong `result` của response chuyển đổi (không dùng leadId/personId).
4. Gọi `GET http://localhost:8081/crm-korean/api/v1/customers/{customerId}`.
5. Authorization chọn Bearer Token, điền access token. GET không cần body.

Người gọi phải có authority `CUSTOMERS.READ`, kể cả Admin/Manager.
Thành công trả `ApiResponse<CustomerResponse>`, HTTP 200, code 1000.

## Phạm vi dữ liệu

- Khi convert, Customer kế thừa `assignedTo` của Lead tại thời điểm đó.
- `createdBy` là người thao tác; Manager convert hộ không trở thành counselor phụ trách.
- Admin/Manager có quyền đọc xem được mọi Customer, kể cả Customer chưa được giao.
- Role khác chỉ xem Customer có `assignedTo` trùng ID của mình.
- Thiếu quyền đọc trả 403. Customer không tồn tại/ngoài phạm vi hoặc Person đã xóa mềm trả cùng lỗi 404 `CUSTOMER_NOT_FOUND` (6001).
- Customer INACTIVE/BLOCKED vẫn đọc được khi đúng phạm vi để nhân viên tra cứu lịch sử; điều này không cấp quyền thực hiện thao tác nghiệp vụ.

## Luồng code

`CustomerController → CustomerService → CurrentActorService → CustomerRepository → CustomerAccessPolicy → PersonRepository / PersonContactService → CustomerMapper → ApiResponse`

Service kiểm tra phạm vi trước khi đọc tên và contact. Tên được lấy từ Person hiện tại.
Phone/email ưu tiên contact chính theo logic dùng chung, thiếu contact thì trả null.
Mapper chỉ đưa các trường trong CustomerResponse ra API; không trả entity Person, giấy tờ định danh hoặc ghi chú riêng của Person.
Audit trong DTO lấy từ Customer, không lấy nhầm từ Person.

## Migration V6

Thêm `customers.assigned_to` (FK users) và index. Khi chạy lại ứng dụng với Flyway bật,
V6 bổ sung assignee cho Customer cũ theo Lead chuyển đổi đầu tiên, dựa trên converted_at rồi conversion ID.
Đây là dữ liệu assignee hiện có ở Lead, không khẳng định khôi phục được assignee lịch sử nếu Lead từng bị sửa trực tiếp.
Customer không có conversion hoặc Lead không có counselor giữ null để Manager/Admin xử lý sau.
Không sửa checksum hay xóa dữ liệu V1–V5. API điều chuyển Customer cần quy tắc quyền và lịch sử riêng.

## Danh sách và cập nhật

`GET /api/v1/customers?page=0&size=20&search=An&status=ACTIVE&sortBy=becameCustomerAt&sortDir=DESC`
nhận query parameter, trả `ApiResponse<PageResponse<CustomerResponse>>`.
`search` tìm trong mã Customer, tên Person, số điện thoại và email; số Việt Nam `0...`
khớp với dạng `+84...` đang lưu. Có thể thêm `assignedTo=<UUID>`; counselor luôn chỉ nhận
Customer được giao, kể cả khi tự truyền ID của người khác. Mặc định trang 0, 20 bản ghi;
size 1–100. Chỉ sort theo `becameCustomerAt`, `createdAt`, `customerNumber`, `status`, `id`.

`PATCH /api/v1/customers/{customerId}` dùng `CUSTOMERS.UPDATE`:

```json
{"fullName":"Nguyễn Văn An","phone":"0987654321","email":"an@example.com"}
```

Chỉ gửi trường muốn đổi; `null` hoặc không gửi thì giữ nguyên. Tên, phone, email rỗng
không hợp lệ. Phone được chuẩn hóa giống lúc tạo Lead; email lưu bản hiển thị và bản
chữ thường để tìm kiếm. Những contact khác của Person vẫn được giữ. Khi đổi contact
đã xác minh bằng giá trị khác, cờ xác minh được xóa để tránh coi giá trị mới là đã xác minh.
Tên/contact nằm trên Person nên Lead cũ và Customer cùng thấy giá trị mới.
Nếu Person còn Lead OPEN do counselor khác phụ trách, counselor không thể sửa tên/contact
qua Customer; Manager/Admin xử lý trường hợp dùng chung này sau khi đối chiếu.
Chỉ Manager/Admin có `CUSTOMERS.UPDATE` mới đổi được `status` qua PATCH.
Customer `BLOCKED` vẫn đọc được nhưng counselor không sửa; Manager/Admin xử lý khi cần.
Không nhận `personId`, `customerNumber`, `assignedTo` hoặc audit từ client.
Customer ngoài phạm vi trả 404, thiếu authority trả 403.

## Kiểm chứng

Bộ test có ca convert rồi đọc Customer, Manager convert hộ vẫn giữ counselor cũ,
kiểm tra quyền/scope, Person xóa mềm, contact chính và định dạng response.
Test nghiệp vụ hiện dùng H2; FlywayMigrationSmokeTest dùng PostgreSQL khi có ba biến MIGRATION_TEST_DB_*.
Lần kiểm chứng 30/11 đã chạy 202 test thành công, gồm smoke V1–V6 và Hibernate validate trên PostgreSQL 18 riêng cho kiểm thử.
Đã kiểm tra riêng dữ liệu nâng cấp V5 → V6: nhiều conversion chọn bản đầu tiên,
Customer không có conversion/Lead chưa giao giữ null, và FK từ assigned_to sang users có hiệu lực.
Đây không phải bằng chứng toàn bộ test nghiệp vụ đã chạy trên PostgreSQL.
