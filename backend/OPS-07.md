# OPS-07 — Theo dõi webhook và khôi phục dữ liệu demo

## Kiểm tra trên Docker Compose

Chạy ở thư mục gốc bằng `docker compose up -d --build --wait`. Dùng profile `dev`, cấu hình webhook trong `.env` và gửi một request đã ký. Endpoint health dùng để kiểm tra ứng dụng và dịch vụ đi kèm. Hàng chờ có thể tăng khi worker tắt dù health vẫn `UP`.

Đăng nhập bằng tài khoản System Admin, rồi dùng access token với kiểu **Bearer Token** trong Postman để đọc `http://localhost:18081/crm-korean/actuator/metrics`. Profile `dev` bật endpoint này. Kiểm tra ba trường hợp truy cập gồm Admin nhận `200`, Counselor nhận `403` và request thiếu token nhận `401`.

## Chỉ số và log

| Metric | Cách xem |
| --- | --- |
| `http.server.requests` | Lọc tag `uri:/api/v1/webhooks/mock/leads` để xem số request và thời gian phản hồi. |
| `crm.webhook.accepted` | Lọc tag `outcome:new` hoặc `outcome:duplicate`. Counter tăng sau khi CRM lưu thành công. |
| `crm.webhook.worker.attempt` | Timer theo kết quả `done`, `review`, `retry`, `dead`, `stale` hoặc `error`. |
| `crm.webhook.event.duration` | Từ `received_at` đến lúc ghi kết quả `DONE` hoặc `REVIEW`, có cả thời gian chờ và retry. |
| `crm.webhook.queue.events` | Lọc tag `queue:ready`, `retry_waiting`, `processing`, `lease_expired`, `review` hoặc `dead`. |
| `crm.webhook.queue.oldest.ready.seconds` | Tuổi tính từ lúc nhận của event lâu nhất trong nhóm đến hạn xử lý. |
| `crm.webhook.queue.snapshot.available` | Giá trị `1` khi lần lấy mẫu gần nhất thành công. Khi là `0`, dùng log để kiểm tra việc đọc PostgreSQL. |
| `crm.webhook.worker.lease.exhausted` | Số event đến giới hạn retry khi worker nhận lại do lease hết hạn. |

Ví dụ trong Postman, gọi **GET** `/crm-korean/actuator/metrics/crm.webhook.queue.events?tag=queue:ready` với token Admin. Query trạng thái chạy định kỳ mỗi 5 giây, độc lập với worker. Các gauge hiển thị ảnh chụp mới nhất. Khi chạy nhiều instance cùng dùng PostgreSQL, mỗi instance nhìn cùng hàng chờ nên chọn số liệu từ một instance để xem tổng số event.

Gửi lại một event đã được tiếp nhận để kiểm tra counter `duplicate`. Tắt worker bằng `MOCK_WEBHOOK_WORKER_ENABLED=false`, áp dụng lại với `docker compose up -d --wait backend` và gửi event mới để quan sát hàng chờ tăng. Khi bật lại, theo dõi hàng chờ giảm và timer ghi nhận kết quả. Kiểm tra log bằng `docker compose logs backend`. Dùng `X-Request-Id` để tìm log HTTP, sau đó dùng `eventId` để tìm lần xử lý và mã lỗi của worker.

## Diễn tập backup và restore

Dùng Compose local với dữ liệu giả. Tạm dừng backend để trạng thái hàng chờ ổn định trong lúc so sánh:

```powershell
docker compose stop backend
./backend/scripts/verify-local-postgres-backup.ps1
docker compose up -d --wait backend
```

Script tạo bản sao `pg_dump` dạng custom, lưu file vào thư mục tạm của Windows và khôi phục bằng `pg_restore` vào database dành riêng cho lần diễn tập. Nó so sánh version Flyway, số Lead, trạng thái event và số liên kết tới Lead/Activity. Database tạm được dọn sau lần kiểm tra. Giữ file dump ở nơi phù hợp với dữ liệu bên trong và chỉ dùng dữ liệu giả nếu cần gửi kèm demo.
