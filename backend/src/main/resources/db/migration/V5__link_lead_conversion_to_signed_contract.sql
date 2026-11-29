-- Giữ conversion cũ: contract_id được phép null nếu dữ liệu đã có trước migration này.
-- API mới luôn gắn conversion với hợp đồng đã ký được ghi nhận trong cùng transaction.
ALTER TABLE lead_conversions ADD COLUMN contract_id uuid;

ALTER TABLE contracts
    ADD CONSTRAINT uq_contracts_id_customer UNIQUE (id, customer_id);

-- FK kép bảo đảm hợp đồng và conversion thuộc cùng một Customer.
ALTER TABLE lead_conversions
    ADD CONSTRAINT fk_conversion_contract_customer
        FOREIGN KEY (contract_id, customer_id) REFERENCES contracts(id, customer_id),
    ADD CONSTRAINT uq_conversion_contract UNIQUE (contract_id);
