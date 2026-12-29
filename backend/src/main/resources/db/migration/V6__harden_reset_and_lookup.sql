-- Migration V6: đếm số lần nhập sai mã đặt lại mật khẩu (chống dò mã 6 số)
-- và thêm chỉ mục để tìm nhanh đơn theo ngăn, lệnh theo đơn.
-- Tương thích cả PostgreSQL 16 và H2 (cho CI test).

ALTER TABLE password_reset_tokens ADD COLUMN failed_attempts INTEGER NOT NULL DEFAULT 0;

CREATE INDEX idx_deliveries_compartment_status ON deliveries (compartment_id, status);
CREATE INDEX idx_locker_commands_delivery ON locker_commands (delivery_id, created_at);
