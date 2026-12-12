-- Người phụ trách được lưu riêng; created_by là người thao tác, có thể là Manager.
-- Cho phép null vì Lead có thể chưa được giao và Customer cũ có thể thiếu nguồn chuyển đổi.
ALTER TABLE customers
    ADD COLUMN assigned_to uuid REFERENCES users(id);

CREATE INDEX ix_customers_assigned_to ON customers(assigned_to);

-- Customer cũ kế thừa assignee hiện có của Lead chuyển đổi đầu tiên.
-- Nếu nhiều Lead cùng chuyển vào một Customer, chọn ổn định theo thời gian rồi ID.
-- Không dùng converted_by/created_by để đoán counselor; không có dữ liệu thì giữ null.
WITH original_leads AS (
    SELECT DISTINCT ON (lc.customer_id)
        lc.customer_id, l.assigned_to
    FROM lead_conversions lc
    JOIN leads l ON l.id = lc.lead_id
    ORDER BY lc.customer_id, lc.converted_at, lc.id
)
UPDATE customers c
SET assigned_to = original_leads.assigned_to
FROM original_leads
WHERE c.id = original_leads.customer_id;
