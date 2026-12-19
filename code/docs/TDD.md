# TDD - Market Chain (Technical Design Document)

- **Dự án:** Hệ thống Quản lý Chuỗi Siêu thị & Bán hàng tại Quầy (`Market Chain`)
- **Phiên bản tài liệu:** `v1.1` (Bám sát [PRD.md](file:///home/antigravity/trungbui551/web_java/code/docs/PRD.md) `v1.3` & tích hợp chuẩn `Modern Web Guidance`)
- **Nhánh mã nguồn cơ sở (Baseline):** `demo` (`commit d73ce86`)
- **Đối tượng sử dụng:** Lập trình viên chính & AI Coding Agent triển khai các phân hệ mở rộng

> [!IMPORTANT]
> **Nguyên tắc kế thừa bắt buộc trên nhánh `demo`:**
> 1. Tuyệt đối **không chỉnh sửa** 5 tệp migration đã áp dụng (`V1__supermarket.sql` đến `V5__invoice_snapshots_and_request_version.sql`). Toàn bộ bảng và cột mở rộng phải viết từ `V6__chain_shift_loyalty_ai.sql` trở đi và khớp 100% với thực thể JPA (`spring.jpa.hibernate.ddl-auto=validate`).
> 2. **Bảo toàn 100%** các bài kiểm thử tự động đang chạy xanh trên nhánh `demo` (`JwtAuthenticationTest`, `InventoryConcurrencyTest`, `SupermarketWorkflowTest`).
> 3. Giữ từ khóa `Supermarket` trong thẻ `<title>` của `frontend/index.html` (`Market Chain Supermarket`) để không phá vỡ cơ chế kiểm tra cổng `8080` của script `scripts/start-supermarket.ps1`.

---

## 1. Tổng quan Kiến trúc Hệ thống

### 1.1. Phân định Hiện trạng (`demo`) và Kiến trúc Mục tiêu (`Target`)

| Thành phần | Đã có trên nhánh `demo` (`[EXISTING]`) | Bổ sung / Nâng cấp trong TDD (`[NEW / EXTEND]`) |
| :--- | :--- | :--- |
| **Frontend SPA** | Vue `3.5.44`, Pinia `3`, Vue Router `4` (`createMemoryHistory`), Chart.js `4`, 6 View cơ bản, tự đăng xuất cứng sau `900s`. | Nâng cấp giao diện sang **Phong cách A (`Market Chain` `#091E3A` / `#0059FD`)** với quy tắc chống trùng màu ô `<input>`; thêm tự làm mới phiên ngầm 12h, màn hình khóa PIN 4 số, nhận sự kiện `SSE` và in hóa đơn nhiệt `80mm`. |
| **Auth & Session** | HS256 Bearer JWT (15 phút), BCrypt(12), `revoked_tokens`, kiểm tra `enabled` + `accountVersion` trên mỗi request. | **[Quyết định 1A]** Thêm cookie `HttpOnly` hạn 12h (`shift_sessions`) cho `/api/auth/refresh`, API mở khóa PIN (`unlock-pin`), vé `sseTicket` 30 giây dùng 1 lần và khôi phục mật khẩu qua Email OTP (`password_otps`). |
| **Catalog & Stock** | CRUD `categories`, `products`, `skus`, `suppliers`, `warehouses`, phiếu nhập `import_receipts`; `storeWarehouse()` đang lấy cứng kho đầu tiên. | Thêm `warehouses.type` (`CENTRAL`/`RETAIL`), `idle_lock_minutes`, `skus.vat_rate`, và phân hệ **Phiếu điều chuyển kho nội bộ (`stock_transfers`)** chống deadlock. |
| **POS & Payment** | Tạo đơn `DRAFT`, hủy `DRAFT`, thanh toán `CASH`/`TRANSFER` vào bảng `payments`, tạo ảnh VietQR tĩnh. | **[Quyết định 2A & 3A]** Bảng ca trực `pos_shifts`, gắn cứng `warehouse_id` & `shift_id` vào `invoices` theo chuỗi ưu tiên 3 lớp; cập nhật giỏ hàng `DRAFT`; tích/đổi điểm hội viên + chiết khấu + VAT; bảng `payment_attempts` + đối soát **Webhook ký `HMAC-SHA256` (idempotent)** + Sandbox Simulator. |
| **AI & Automation** | `GeminiClient` (phụ thuộc `GEMINI_API_KEY`), nhận diện ảnh mặt hàng lẻ, chat số liệu kèm `localAnswer()` và dự báo WMA 4 tuần. | **[Quyết định 4A]** Chuỗi AI ưu tiên nội bộ (`OllamaClient` `qwen2.5vl:3b` -> `Tesseract CLI` -> `Java Fallback`); tiến trình `ReceiptFolderWatcher` (`WatchService`) quét `incoming-receipts/` chống trùng `SHA-256`, lưu vào `receipt_ingestions` và bắn `SSE` lên màn hình Quản lý; nút tạo phiếu chuyển kho 1 chạm. |
| **Audit & Report** | Doanh thu 14 ngày, Top sản phẩm, dự báo tổng hợp (`ReportService`). | Tách cơ cấu Tiền mặt / QR, lọc báo cáo theo chi nhánh/ca trực, xuất tệp `CSV` và bảng lịch sử thao tác bảo mật **`audit_logs`**. |

### 1.2. Sơ đồ Kiến trúc Tổng thể (Target Architecture)

```mermaid
flowchart TB
  subgraph Client["Trình duyệt Quầy POS & Quản lý (Vue 3.5 + Pinia)"]
    UI["8 Phân hệ Giao diện Phong cách A"]
    PiniaAuth["Pinia Auth Store (JWT 15m trong RAM + Idle Timer)"]
    SSEClient["EventSource Client (/api/management/events?ticket=...)"]
    Print80["Mẫu In Nhiệt 80mm (@media print)"]
  end

  subgraph SpringBoot["Spring Boot 3.5 Monolith (Cổng 8080)"]
    Sec["SecurityConfig (Bearer JWT + HttpOnly Refresh Cookie)"]
    ModAcc["modules.account (Nhân sự, Duyệt MK, Email OTP)"]
    ModCat["modules.catalog (Ngành hàng, Sản phẩm, SKU, VAT)"]
    ModStock["modules.stock (Đa kho, Nhập kho, Điều chuyển)"]
    ModPos["modules.pos (Ca trực, Giữ đơn, Hội viên, Webhook QR)"]
    ModRep["modules.report (Doanh thu chi nhánh, Dự báo WMA, CSV)"]
    ModAudit["modules.audit (Ghi nhận lịch sử thao tác nhạy cảm)"]
    ModAI["modules.ai (WatchService + Chuỗi AI + SSE Hub)"]
  end

  subgraph Infra["Hạ tầng Nội bộ (Local / Docker Compose)"]
    PG[("PostgreSQL 17 (Migrations V1 - V6)")]
    Scanner["Thư mục incoming-receipts/ (Ảnh phiếu giao hàng)"]
    Ollama["Ollama Container (qwen2.5vl:3b - Cổng 11434)"]
    MailHog["MailHog SMTP / Web UI (Cổng 1025 / 8025)"]
  end

  UI --> PiniaAuth
  PiniaAuth -->|"Authorization: Bearer JWT"| Sec
  SSEClient -->|"Ticket dùng 1 lần (30s)"| ModAI
  Sec --> ModAcc & ModCat & ModStock & ModPos & ModRep & ModAudit & ModAI
  ModAcc & ModCat & ModStock & ModPos & ModRep & ModAudit & ModAI --> PG
  Scanner -->|"Sự kiện ENTRY_CREATE"| ModAI
  ModAI -->|"Ưu tiên 1: HTTP nội bộ"| Ollama
  ModAcc -->|"Gửi mã OTP 6 số"| MailHog
```

### 1.3. Tổ chức Cây Thư mục Dự kiến (Phần mở rộng trên nhánh `demo`)

```text
code/
├── compose.yaml                                         [EXTEND] Thêm dịch vụ mailhog & ollama (profile tùy chọn)
├── incoming-receipts/                                   [NEW] Thư mục nhận ảnh phiếu giao hàng tự động (.gitkeep)
├── processed-receipts/                                  [NEW] Thư mục lưu trữ ảnh đã bóc tách (.gitkeep)
├── failed-receipts/                                     [NEW] Thư mục cách ly ảnh lỗi / vượt 5MB (.gitkeep)
├── backend/
│   ├── pom.xml                                          [EXTEND] Thêm spring-boot-starter-mail
│   └── src/main/
│       ├── resources/
│       │   ├── application.properties                   [EXTEND] Cấu hình ca 12h, SMTP, Webhook HMAC, Ollama, WatchDir
│       │   └── db/migration/
│       │       ├── V1..V4__*.sql                        [EXISTING - KHÔNG SỬA]
│       │       └── V6__chain_shift_loyalty_ai.sql       [NEW] Toàn bộ bảng & cột mở rộng
│       └── java/com/supermarket/
│           ├── SecurityConfig.java                      [EXTEND] Mở permitAll cho logo, refresh, OTP, webhook, SSE
│           ├── AuthController.java                      [EXTEND] Thêm /refresh, /unlock-pin, /set-pin
│           ├── domain/
│           │   ├── ShiftSession.java                    [NEW] Phiên ca 12h gắn HttpOnly Cookie
│           │   ├── PasswordOtp.java                     [NEW] Mã OTP 6 số khôi phục mật khẩu
│           │   ├── PosShift.java                        [NEW] Ca thu ngân & đối soát tiền mặt
│           │   ├── PaymentAttempt.java                  [NEW] Lượt sinh mã QR chờ đối soát Webhook
│           │   ├── StockTransfer.java / TransferLine    [NEW] Phiếu điều chuyển kho nội bộ
│           │   ├── ReceiptIngestion.java / Line         [NEW] Phiếu nhập nháp từ AI Không chạm
│           │   └── AuditLog.java                        [NEW] Nhật ký thao tác bảo mật
│           └── modules/
│               ├── audit/ (AuditService, AuditController)                    [NEW]
│               ├── account/ (Mở rộng OTP Email, PIN, gán kho nhân sự)        [EXTEND]
│               ├── stock/ (Mở rộng Điều chuyển kho, chính sách khóa cửa hàng)[EXTEND]
│               ├── pos/ (PosShiftService, QrWebhookController, Hội viên/VAT) [EXTEND]
│               ├── report/ (Lọc theo kho, tách Tiền mặt/QR, xuất CSV)        [EXTEND]
│               └── ai/ (OllamaClient, ReceiptFolderWatcher, SseHub, IngestionService) [EXTEND]
└── frontend/src/
    ├── App.vue & components/AppShell.vue                [EXTEND] Khung Phong cách A + Banner SSE + Trợ lý cửa hàng
    ├── components/PinLockOverlay.vue                    [NEW] Lớp phủ khóa chờ mở bằng PIN 4 số
    ├── components/ThermalReceiptModal.vue               [NEW] Xem trước & in phiếu nhiệt 80mm
    ├── stores/auth.js                                   [EXTEND] Timer làm mới 12 phút, theo dõi không thao tác (Idle)
    └── views/ (PosView, CatalogView, StockView, CustomersInvoicesView, ReportsView, AccountsView) [EXTEND]
```

---

## 2. Thiết kế Cơ sở Dữ liệu (`Database Design`)

### 2.1. Sơ đồ Quan hệ Thực thể Mở rộng (`ERD`)

```mermaid
erDiagram
    WAREHOUSES ||--o{ EMPLOYEES : "default_warehouse"
    EMPLOYEES ||--o| ACCOUNTS : "authenticates"
    ACCOUNTS ||--o{ SHIFT_SESSIONS : "maintains_12h"
    ACCOUNTS ||--o{ PASSWORD_OTPS : "recovers_via_email"
    WAREHOUSES ||--o{ POS_SHIFTS : "hosts"
    EMPLOYEES ||--o{ POS_SHIFTS : "operates"
    POS_SHIFTS ||--o{ INVOICES : "records"
    WAREHOUSES ||--o{ INVOICES : "deducts_from"
    CUSTOMERS o|--o{ INVOICES : "earns_redeems_points"
    INVOICES ||--o{ INVOICE_LINES : "contains"
    INVOICES ||--o{ PAYMENT_ATTEMPTS : "initiates_qr"
    INVOICES ||--o| PAYMENTS : "settles"
    WAREHOUSES ||--o{ STOCK_TRANSFERS : "transfers_from_to"
    STOCK_TRANSFERS ||--o{ STOCK_TRANSFER_LINES : "moves_skus"
    RECEIPT_INGESTIONS ||--o{ RECEIPT_INGESTION_LINES : "parses_ocr"
    RECEIPT_INGESTIONS o|--o| IMPORT_RECEIPTS : "approves_into"
```

### 2.2. Đặc tả Migration `V6__chain_shift_loyalty_ai.sql`

Toàn bộ câu lệnh dưới đây dùng cú pháp SQL chuẩn chạy đồng nhất trên cả **PostgreSQL 17** và **H2 (`MODE=PostgreSQL`)**:

```sql
-- 1. Mở rộng bảng warehouses: phân loại kho tổng/quầy lẻ và chính sách tự khóa màn hình chờ
ALTER TABLE warehouses ADD COLUMN type VARCHAR(20) NOT NULL DEFAULT 'RETAIL'
    CHECK (type IN ('CENTRAL', 'RETAIL'));
ALTER TABLE warehouses ADD COLUMN idle_lock_minutes INTEGER NOT NULL DEFAULT 30
    CHECK (idle_lock_minutes IN (0, 30, 60));

-- 2. Mở rộng bảng employees & accounts: email nhận OTP, kho trực thuộc và mã PIN khóa ca
ALTER TABLE employees ADD COLUMN email VARCHAR(160) UNIQUE;
ALTER TABLE employees ADD COLUMN default_warehouse_id BIGINT REFERENCES warehouses(id);
ALTER TABLE accounts ADD COLUMN pin_hash VARCHAR(100);

-- 3. Mở rộng bảng customers & skus: tích điểm hội viên (có @Version) và thuế suất GTGT
ALTER TABLE customers ADD COLUMN points INTEGER NOT NULL DEFAULT 0 CHECK (points >= 0);
ALTER TABLE customers ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE customers ADD CONSTRAINT uq_customer_phone UNIQUE (phone);

ALTER TABLE skus ADD COLUMN vat_rate INTEGER NOT NULL DEFAULT 8 CHECK (vat_rate IN (0, 8, 10));

-- 4. Bảng phiên ca 12h (gắn với HttpOnly Cookie cho /api/auth/refresh)
CREATE TABLE shift_sessions (
    id VARCHAR(36) PRIMARY KEY,
    account_id BIGINT NOT NULL REFERENCES accounts(id),
    token_hash VARCHAR(100) NOT NULL,
    account_version BIGINT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    revoked BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE INDEX idx_shift_session_account ON shift_sessions(account_id);
CREATE INDEX idx_shift_session_expiry ON shift_sessions(expires_at);

-- 5. Bảng mã OTP 6 chữ số khôi phục mật khẩu qua Email
CREATE TABLE password_otps (
    id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    account_id BIGINT NOT NULL REFERENCES accounts(id),
    otp_hash VARCHAR(100) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    used_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_password_otp_account ON password_otps(account_id);

-- 6. Bảng ca làm việc thu ngân & kiểm quỹ tiền mặt tại quầy
CREATE TABLE pos_shifts (
    id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    code VARCHAR(40) NOT NULL UNIQUE,
    employee_id BIGINT NOT NULL REFERENCES employees(id),
    warehouse_id BIGINT NOT NULL REFERENCES warehouses(id),
    opening_cash NUMERIC(19,2) NOT NULL CHECK (opening_cash >= 0),
    cash_sales NUMERIC(19,2) NOT NULL DEFAULT 0 CHECK (cash_sales >= 0),
    transfer_sales NUMERIC(19,2) NOT NULL DEFAULT 0 CHECK (transfer_sales >= 0),
    expected_cash NUMERIC(19,2) NOT NULL DEFAULT 0 CHECK (expected_cash >= 0),
    closing_cash_actual NUMERIC(19,2) CHECK (closing_cash_actual >= 0),
    cash_difference NUMERIC(19,2),
    status VARCHAR(20) NOT NULL CHECK (status IN ('OPEN', 'CLOSED')),
    note VARCHAR(500),
    opened_at TIMESTAMP WITH TIME ZONE NOT NULL,
    closed_at TIMESTAMP WITH TIME ZONE
);
CREATE INDEX idx_pos_shift_emp_status ON pos_shifts(employee_id, status);

-- 7. Mở rộng bảng invoices & invoice_lines cho đa kho, ca trực, chiết khấu, điểm và VAT
ALTER TABLE invoices ADD COLUMN warehouse_id BIGINT REFERENCES warehouses(id);
ALTER TABLE invoices ADD COLUMN shift_id BIGINT REFERENCES pos_shifts(id);
ALTER TABLE invoices ADD COLUMN subtotal NUMERIC(19,2) NOT NULL DEFAULT 0 CHECK (subtotal >= 0);
ALTER TABLE invoices ADD COLUMN discount_percent INTEGER NOT NULL DEFAULT 0 CHECK (discount_percent BETWEEN 0 AND 100);
ALTER TABLE invoices ADD COLUMN discount_amount NUMERIC(19,2) NOT NULL DEFAULT 0 CHECK (discount_amount >= 0);
ALTER TABLE invoices ADD COLUMN points_redeemed INTEGER NOT NULL DEFAULT 0 CHECK (points_redeemed >= 0);
ALTER TABLE invoices ADD COLUMN points_earned INTEGER NOT NULL DEFAULT 0 CHECK (points_earned >= 0);
ALTER TABLE invoices ADD COLUMN vat_amount NUMERIC(19,2) NOT NULL DEFAULT 0 CHECK (vat_amount >= 0);

UPDATE invoices SET warehouse_id = (SELECT id FROM warehouses ORDER BY id ASC LIMIT 1), subtotal = total
WHERE warehouse_id IS NULL;

ALTER TABLE invoice_lines ADD COLUMN vat_rate INTEGER NOT NULL DEFAULT 8 CHECK (vat_rate IN (0, 8, 10));
CREATE INDEX idx_invoice_warehouse ON invoices(warehouse_id);
CREATE INDEX idx_invoice_shift ON invoices(shift_id);

-- 8. Bảng lượt chờ thanh toán QR động (tách khỏi bảng payments của V3 để tránh đụng UNIQUE)
CREATE TABLE payment_attempts (
    id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    merchant_order_ref VARCHAR(64) NOT NULL UNIQUE,
    invoice_id BIGINT NOT NULL REFERENCES invoices(id),
    provider VARCHAR(32) NOT NULL,
    amount NUMERIC(19,2) NOT NULL CHECK (amount >= 0),
    qr_payload VARCHAR(2000) NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('PENDING', 'PAID', 'CANCELLED', 'EXPIRED')),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    paid_at TIMESTAMP WITH TIME ZONE,
    version BIGINT NOT NULL DEFAULT 0
);
CREATE INDEX idx_payment_attempt_invoice ON payment_attempts(invoice_id);

-- 9. Bảng phiếu điều chuyển kho nội bộ
CREATE TABLE stock_transfers (
    id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    code VARCHAR(40) NOT NULL UNIQUE,
    from_warehouse_id BIGINT NOT NULL REFERENCES warehouses(id),
    to_warehouse_id BIGINT NOT NULL REFERENCES warehouses(id),
    employee_id BIGINT NOT NULL REFERENCES employees(id),
    note VARCHAR(500),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT chk_transfer_diff_wh CHECK (from_warehouse_id <> to_warehouse_id)
);

CREATE TABLE stock_transfer_lines (
    id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    transfer_id BIGINT NOT NULL REFERENCES stock_transfers(id),
    sku_id BIGINT NOT NULL REFERENCES skus(id),
    quantity INTEGER NOT NULL CHECK (quantity > 0),
    CONSTRAINT uq_transfer_sku UNIQUE (transfer_id, sku_id)
);

-- 10. Bảng tạm lưu phiếu giao hàng tự đọc từ WatchService + AI Không chạm
CREATE TABLE receipt_ingestions (
    id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    file_name VARCHAR(255) NOT NULL,
    file_sha256 VARCHAR(64) NOT NULL UNIQUE,
    stored_path VARCHAR(500) NOT NULL,
    supplier_name_raw VARCHAR(200),
    matched_supplier_id BIGINT REFERENCES suppliers(id),
    target_warehouse_id BIGINT REFERENCES warehouses(id),
    engine_used VARCHAR(40) NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('PROCESSING', 'DRAFT', 'APPROVED', 'REJECTED', 'FAILED')),
    warning_summary VARCHAR(1000),
    approved_receipt_id BIGINT REFERENCES import_receipts(id),
    handled_by BIGINT REFERENCES accounts(id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    handled_at TIMESTAMP WITH TIME ZONE
);

CREATE TABLE receipt_ingestion_lines (
    id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    ingestion_id BIGINT NOT NULL REFERENCES receipt_ingestions(id),
    raw_name VARCHAR(255) NOT NULL,
    matched_sku_id BIGINT REFERENCES skus(id),
    confidence VARCHAR(16) NOT NULL CHECK (confidence IN ('HIGH', 'LOW')),
    quantity INTEGER NOT NULL CHECK (quantity > 0),
    unit_cost NUMERIC(19,2) NOT NULL CHECK (unit_cost >= 0),
    prev_unit_cost NUMERIC(19,2),
    line_warning VARCHAR(300)
);
CREATE INDEX idx_ingestion_status ON receipt_ingestions(status);
CREATE INDEX idx_ingestion_line_parent ON receipt_ingestion_lines(ingestion_id);

-- 11. Bảng lịch sử thao tác bảo mật (Audit Log)
CREATE TABLE audit_logs (
    id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    actor_account VARCHAR(64) NOT NULL,
    action_type VARCHAR(40) NOT NULL,
    target_type VARCHAR(40) NOT NULL,
    target_ref VARCHAR(100),
    summary VARCHAR(1000) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_audit_created_at ON audit_logs(created_at DESC);
CREATE INDEX idx_audit_actor ON audit_logs(actor_account);
```

> [!NOTE]
> Tương thích PostgreSQL 17 & H2 Test: Ràng buộc `ALTER TABLE customers ADD CONSTRAINT uq_customer_phone UNIQUE (phone)` được chọn thay cho Partial Index (`WHERE phone IS NOT NULL`) vì cả PostgreSQL 17 lẫn H2 (`MODE=PostgreSQL`) đều cho phép nhiều bản ghi khách lẻ mang giá trị `NULL` trên cột `UNIQUE`, đồng thời bắt trùng chặt chẽ mọi số điện thoại khác `NULL`.

---

## 3. Xác thực, Phân quyền & Bảo mật (`Auth & Security`)

### 3.1. Luồng Phiên Ca 12 Tiếng + Khóa Màn Hình PIN + Vé `sseTicket` (Quyết định 1A)

```mermaid
sequenceDiagram
    participant UI as Vue 3 + Pinia (RAM)
    participant Auth as AuthController / AuthService
    participant SSE as SseHub (/api/management/events)
    participant DB as PostgreSQL

    UI->>Auth: POST /api/auth/login {accountName, password}
    Auth->>DB: Xác thực BCrypt, tạo bản ghi shift_sessions (hạn +12h)
    Auth-->>UI: 200 OK {accessToken (15m), user, storeIdleMinutes}<br/>+ Set-Cookie: MC_SHIFT=<id>.<secret>; HttpOnly; SameSite=Strict; Path=/api/auth; Max-Age=43200

    Note over UI,Auth: Định kỳ mỗi 12 phút (hoặc khi người dùng nhấn F5 làm mới trang)
    UI->>Auth: POST /api/auth/refresh (Trình duyệt tự đính kèm Cookie MC_SHIFT)
    Auth->>DB: Kiểm tra shift_sessions chưa hết hạn, chưa revoked & khớp accounts.version
    Auth-->>UI: 200 OK {accessToken mới (15m), user}

    Note over UI,Auth: Khi hết thời gian nghỉ của cửa hàng (30p/60p) hoặc bấm "Khóa tạm"
    UI->>UI: Bật PinLockOverlay (giữ nguyên giỏ hàng trong RAM)
    UI->>Auth: POST /api/auth/unlock-pin {pin} (kèm Bearer JWT)
    Auth->>DB: Đối chiếu BCrypt với accounts.pin_hash
    Auth-->>UI: 200 OK -> Tắt PinLockOverlay tiếp tục bán hàng

    Note over UI,SSE: Khi Quản lý mở giao diện nhận thông báo phiếu giao hàng thời gian thực
    UI->>SSE: POST /api/management/events/ticket (kèm Bearer JWT)
    SSE-->>UI: 200 OK {ticket: "uuid-ngau-nhien", expiresIn: 30}
    UI->>SSE: GET /api/management/events?ticket=uuid-ngau-nhien (EventSource)
    SSE->>SSE: Xóa vé khỏi ConcurrentHashMap ngay khi khớp (Single-use) & giữ luồng SseEmitter
```

### 3.2. Mở rộng `SecurityConfig.java` & Ma trận Quyền hạn

1. **Danh sách `permitAll()` cập nhật trong `SecurityConfig`**:
   - `GET`: `/`, `/index.html`, `/assets/**`, `/favicon.ico`, `/favicon.png`, `/logo-marketchain*.png`, `/uploads/**`
   - `POST`: `/api/auth/login`, `/api/auth/refresh`, `/api/auth/password-requests`, `/api/auth/password-otp/send`, `/api/auth/password-otp/verify`, `/api/payments/webhook`
   - `GET`: `/api/management/events` (tự xác thực bằng `sseTicket` 1 lần gắn vai trò `MANAGER`/`ADMIN`; từ chối `401` nếu vé thiếu hoặc quá 30 giây).
   - Lưu ý CSRF: Endpoint `/api/auth/refresh` tuy đọc cookie `MC_SHIFT` nhưng kết hợp `SameSite=Strict`, chỉ chấp nhận `POST` có header tùy chỉnh `X-Requested-With: MarketChain` (trình duyệt chặn cross-site form đặt custom header), đảm bảo chống CSRF tuyệt đối mà không ảnh hưởng các route Bearer JWT.

2. **Ma trận Phân quyền Chi tiết**:

| Nhóm nghiệp vụ | `STAFF` | `MANAGER` | `ADMIN` | Ghi chú kiểm soát ở tầng Service |
| :--- | :---: | :---: | :---: | :--- |
| Mở/Kết ca, Quét hàng, Giữ đơn, Thu tiền, Hội viên (`/api/pos/**`) | Có | Có | Có | Khóa chặt theo `warehouse_id` của ca trực hiện tại. |
| Đổi mật khẩu cá nhân, Đặt/Mở khóa PIN (`/api/auth/**`) | Có | Có | Có | Tăng `accounts.version` khi đổi mật khẩu (không tăng khi chỉ mở khóa PIN). |
| Ngành hàng, Sản phẩm, SKU, Nhập kho, Điều chuyển (`/api/management/**`) | Không | Có | Có | Ghi `audit_logs` khi đổi `unit_price` hoặc lập phiếu kho. |
| Duyệt phiếu giao hàng AI Không chạm & Chat số liệu (`/api/management/ai/**`) | Không | Có | Có | Chỉ cộng tồn kho thật khi bấm `approve`. |
| Tạo/Khóa tài khoản & Duyệt yêu cầu đổi mật khẩu (`/api/management/accounts/**`) | Không | **Chỉ `STAFF`** | **Tất cả** | Giữ nguyên hàm `AccountService.canManage(actor, target)` trên nhánh `demo`; nâng chuẩn mật khẩu lên `12-72` ký tự. |
| Cấu hình `idle_lock_minutes` cửa hàng & Xem `audit_logs` (`/api/admin/**`) | Không | Không | Có | Chặn cứng ở tầng URL Filter `hasRole("ADMIN")`. |

---

## 4. Thiết kế Hợp đồng REST API (`API Contracts`)

### 4.1. Phân hệ Xác thực, Khóa PIN & Email OTP
| Method & Path | Trạng thái | Quyền | Request Body chính | Response / Hành vi |
| :--- | :---: | :---: | :--- | :--- |
| `POST /api/auth/login` | `[EXTEND]` | Công khai | `{accountName, password}` | Trả `LoginResponse` (giữ tương thích test cũ, mở rộng `user` có `warehouseId`, `hasPin`, `idleLockMinutes`) + Set-Cookie `MC_SHIFT`. |
| `POST /api/auth/refresh` | `[NEW]` | Cookie `MC_SHIFT` | Header `X-Requested-With: MarketChain` | `200 OK` trả `LoginResponse` với Access JWT 15m mới; `401` nếu hết ca 12h hoặc tài khoản bị khóa/đổi MK. |
| `POST /api/auth/logout` | `[EXTEND]` | Đã đăng nhập | Bearer JWT | Lưu `revoked_tokens`, đánh dấu `shift_sessions.revoked = true`, xóa cookie `MC_SHIFT`. |
| `PUT /api/auth/pin` | `[NEW]` | Đã đăng nhập | `{currentPassword, pinCode: "4 chữ số"}` | Xác thực mật khẩu hiện tại, lưu BCrypt của mã PIN 4 số vào `accounts.pin_hash`. |
| `POST /api/auth/unlock-pin` | `[NEW]` | Đã đăng nhập | `{pinCode}` | `200 OK` nếu khớp `pin_hash` (hoặc mật khẩu đăng nhập); `401` nếu sai (giới hạn 5 lần sai liên tiếp thì ép đăng nhập lại). |
| `POST /api/auth/password-otp/send` | `[NEW]` | Công khai | `{email}` | Sinh mã 6 số `SecureRandom`, lưu BCrypt hạn 5 phút vào `password_otps`, gửi qua `JavaMailSender` (MailHog), giới hạn 60s/lần gửi. Luôn trả `202 Accepted` chống dò email. |
| `POST /api/auth/password-otp/verify` | `[NEW]` | Công khai | `{email, otp, newPassword}` | Tối đa 5 lần nhập sai (`attempts`); nếu đúng đổi BCrypt mật khẩu, tăng `accounts.version`, đánh dấu `used_at`. |

### 4.2. Phân hệ Ca trực POS, Giỏ hàng Nháp, Hội viên & Webhook QR
| Method & Path | Trạng thái | Quyền | Request Body chính | Response / Hành vi |
| :--- | :---: | :---: | :--- | :--- |
| `GET /api/pos/shifts/current` | `[NEW]` | `/api/pos/**` | - | Trả thông tin ca `OPEN` hiện tại của nhân viên (kèm tiền mặt tạm tính từ hóa đơn) hoặc `204 No Content`. |
| `POST /api/pos/shifts/open` | `[NEW]` | `/api/pos/**` | `{warehouseId, openingCash}` | Kiểm tra kho thuộc loại `RETAIL` và nhân viên chưa có ca `OPEN` khác; tạo `pos_shifts`. |
| `POST /api/pos/shifts/{id}/close` | `[NEW]` | `/api/pos/**` | `{closingCashActual, note}` | Tính `cash_sales`, `transfer_sales`, `expected_cash = opening_cash + cash_sales`, `cash_difference`, đóng ca & ghi `audit_logs`. |
| `POST /api/pos/invoices` | `[EXTEND]` | `/api/pos/**` | `{lines, customerName, customerPhone, discountPercent, redeemPoints}` | Tạo đơn `DRAFT` gắn `warehouse_id` & `shift_id` (chuỗi 3 lớp), tính `subtotal`, `discount_amount`, `vat_amount`, `total` (chưa trừ tồn kho, chưa trừ điểm). |
| `PUT /api/pos/invoices/{id}` | `[NEW]` | `/api/pos/**` | `{lines, customerPhone, discountPercent, redeemPoints}` | Cho phép cập nhật lại đơn nháp (`Hold Bill`) khi khách gọi lại lên quầy; hủy các `payment_attempts` `PENDING` cũ của đơn đó. |
| `GET /api/pos/invoices/drafts` | `[NEW]` | `/api/pos/**` | - | Danh sách các đơn `DRAFT` đang giữ tại cửa hàng hiện tại. |
| `POST /api/pos/invoices/{id}/qr-attempt` | `[NEW]` | `/api/pos/**` | - | Tạo bản ghi `payment_attempts` (`PENDING`, mã `merchant_order_ref` duy nhất) ngoài transaction kho, trả chuỗi dữ liệu VietQR & ảnh QR. |
| `POST /api/payments/webhook` | `[NEW]` | Công khai + HMAC | Header `X-Payment-Signature` + `{merchantOrderRef, amount, transactionId}` | Kiểm tra chữ ký `HMAC-SHA256`, khớp `amount`, xử lý `idempotent`, trừ tồn kho (`@Version`), cộng/trừ điểm hội viên, ghi `payments`, chuyển đơn sang `PAID`. |
| `POST /api/pos/payment-attempts/{ref}/simulate-webhook` | `[NEW]` | `/api/pos/**` | - | (Chỉ bật khi `app.payment.sandbox-enabled=true`) Tự ký `HMAC-SHA256` hợp lệ và gọi nội bộ luồng xử lý Webhook để demo/chấm bài offline. |
| `GET /api/pos/customers` & `POST /api/pos/customers` | `[NEW]` | `/api/pos/**` | `?q=` / `{fullName, phone}` | Tra cứu nhanh hội viên theo SĐT/họ tên và đăng ký thẻ tích điểm mới ngay tại quầy. |

### 4.3. Phân hệ Kho Đa điểm, AI Không chạm (`Zero-Touch`) & Báo cáo / Audit
| Method & Path | Trạng thái | Quyền | Request Body / Tham số | Response / Hành vi |
| :--- | :---: | :---: | :--- | :--- |
| `POST /api/management/transfers` | `[NEW]` | `MANAGER`, `ADMIN` | `{fromWarehouseId, toWarehouseId, note, lines: [{skuId, quantity}]}` | Trừ kho xuất, cộng kho nhập trong 1 transaction (khóa thứ tự tăng dần chống deadlock), ghi `stock_transfers` & `audit_logs`. |
| `PUT /api/admin/warehouses/{id}/policy` | `[NEW]` | `ADMIN` | `{type, idleLockMinutes}` | Cập nhật loại kho và chế độ tự khóa màn hình chờ (`0`, `30`, `60` phút), ghi `audit_logs`. |
| `POST /api/management/events/ticket` & `GET /api/management/events` | `[NEW]` | `MANAGER`, `ADMIN` | `?ticket=...` | Mở luồng `SseEmitter` nhận thông báo `RECEIPT_PARSED` và `RECEIPT_FAILED` thời gian thực. |
| `GET /api/management/receipt-ingestions` | `[NEW]` | `MANAGER`, `ADMIN` | `?status=DRAFT` | Danh sách phiếu giao hàng AI vừa tự đọc kèm các dòng hàng, độ tin cậy (`HIGH`/`LOW`) và cảnh báo tăng giá nhập. |
| `POST /api/management/receipt-ingestions/upload` | `[NEW]` | `MANAGER`, `ADMIN` | `MultipartFile image` | Nút tải ảnh thủ công (hoặc mô phỏng máy scan thả ảnh trực tiếp vào `incoming-receipts/`). |
| `POST /api/management/receipt-ingestions/{id}/approve` | `[NEW]` | `MANAGER`, `ADMIN` | `{warehouseId, supplierId, lines: [{skuId, quantity, unitCost}]}` | Kiểm tra mọi dòng đã chọn `skuId`, gọi `StockService.createImport()` tạo phiếu thật vào `import_receipts`, cộng tồn kho và đổi sang `APPROVED`. |
| `GET /api/management/reports/export.csv` | `[NEW]` | `MANAGER`, `ADMIN` | `?days=14&warehouseId=` | Xuất tệp `text/csv` (có UTF-8 BOM `\uFEFF` để mở thẳng bằng Microsoft Excel tiếng Việt không lỗi phông). |
| `GET /api/admin/audit-logs` | `[NEW]` | `ADMIN` | `?actor=&action=&page=0` | Tra cứu lịch sử thao tác nhạy cảm có phân trang. |

---

## 5. Thiết kế Các Luồng Xử lý Nghiệp vụ Trọng tâm

### 5.1. Chuỗi Suy luận Kho Tác nghiệp 3 Lớp & Công thức Hóa đơn POS (Quyết định 2A)

1. **Hàm dùng chung `PosShiftService.resolveActiveWarehouse(Account actor)`**:
   - **Bước 1**: Tìm trong `pos_shifts` bản ghi có `employee_id = actor.employee.id` và `status = 'OPEN'`. Nếu có, trả về `(shift.warehouse, shift)`.
   - **Bước 2**: Nếu chưa mở ca, kiểm tra `actor.employee.defaultWarehouse`. Nếu có, trả về `(defaultWarehouse, null)`.
   - **Bước 3**: Nếu vẫn `null` (như trong `SupermarketWorkflowTest`), trả về `(stockService.storeWarehouse(), null)` (ưu tiên kho có `type = 'RETAIL'` đầu tiên).
2. **Công thức tính tiền, điểm hội viên và thuế GTGT (làm tròn `HALF_UP` đến đồng VNĐ)**:
   - `subtotal = SUM(line.unitPrice * line.quantity)`
   - Tỷ lệ quy đổi mặc định (cấu hình được trong `application.properties`): Tích điểm `100.000 ₫ = 1 điểm`, tiêu điểm `1 điểm = 1.000 ₫`.
   - `pointsDiscount = pointsRedeemed * 1000` (không vượt quá số điểm khách đang có và không vượt quá `subtotal`).
   - `percentDiscount = round(subtotal * discountPercent / 100)`
   - `discountAmount = min(subtotal, percentDiscount + pointsDiscount)`
   - Thuế GTGT tính trên giá sau chiết khấu phân bổ theo tỷ trọng từng dòng: `vatAmount = SUM(round(lineNetAmount * line.vatRate / 100))`
   - `total = subtotal - discountAmount + vatAmount`

### 5.2. Luồng Đối soát Thanh toán QR Động qua Webhook HMAC Idempotent (Quyết định 3A)

```mermaid
sequenceDiagram
    participant Cashier as Màn hình POS
    participant PosAPI as PosController / PaymentService
    participant DB as PostgreSQL
    participant Gateway as Cổng QR / Sandbox Simulator

    Cashier->>PosAPI: POST /api/pos/invoices/{id}/qr-attempt
    Note over PosAPI,DB: Transaction ngắn: KHÔNG khóa bảng inventory
    PosAPI->>DB: Hủy các attempt PENDING cũ của đơn, lưu PaymentAttempt mới (merchant_order_ref = "MC-" + id + "-" + ts)
    PosAPI-->>Cashier: 200 OK {merchantOrderRef, amount, qrPayload, qrImageUrl}

    Gateway->>PosAPI: POST /api/payments/webhook (Header X-Payment-Signature: HMAC-SHA256)
    PosAPI->>PosAPI: 1. Tính HmacSHA256(rawBody, webhookSecret) bằng MessageDigest.isEqual (chống timing attack)
    alt Chữ ký sai
        PosAPI-->>Gateway: 401 Unauthorized
    else Chữ ký hợp lệ
        Note over PosAPI,DB: Bắt đầu @Transactional chốt đơn
        PosAPI->>DB: Đọc PaymentAttempt theo merchantOrderRef
        alt attempt.status == PAID (Webhook gọi lặp lần 2)
            PosAPI-->>Gateway: 200 OK {"status": "ALREADY_PROCESSED"} (Idempotent)
        else attempt.status == PENDING & khớp invoice.total
            PosAPI->>DB: Trừ tồn kho từng dòng tại invoice.warehouse qua InventoryService.decreaseStock (@Version)
            PosAPI->>DB: Cập nhật Customer.points (-pointsRedeemed + pointsEarned)
            PosAPI->>DB: Lưu bảng payments (method=TRANSFER) + Cộng pos_shifts.transfer_sales
            PosAPI->>DB: Đổi PaymentAttempt.status = PAID & Invoice.status = PAID
            PosAPI-->>Gateway: 200 OK {"status": "PAID"}
        end
    end
    Cashier->>PosAPI: Poll ngắn 2s GET /api/pos/invoices/{id} (hoặc nhận SSE) -> Thấy PAID -> Mở Phiếu In 80mm
```

### 5.3. Luồng Điều chuyển Kho Chống Deadlock (`StockTransfer`)

Khi 2 quản lý cùng lúc lập phiếu chuyển kho chéo nhau (ví dụ phiếu 1 chuyển `KHO-TONG -> CH-Q1`, phiếu 2 chuyển `CH-Q1 -> KHO-TONG` cho cùng một mặt hàng), việc cập nhật ngẫu nhiên thứ tự dòng `inventory` có thể gây Deadlock trên PostgreSQL.
- **Giải pháp bắt buộc trong `StockService.createTransfer()`**:
  1. Đảm bảo cả dòng `inventory` ở kho xuất và kho nhập đã được khởi tạo trước.
  2. Gom toàn bộ các cặp `(warehouseId, skuId)` liên quan trong phiếu, **sắp xếp tăng dần theo `warehouseId` rồi đến `skuId`** trước khi đọc và cập nhật số lượng (`@Version` + `inventory.flush()`).
  3. Kiểm tra kho xuất đủ hàng (`quantity >= transferQty`); nếu thiếu ném `ApiException.conflict` (`409`) nêu rõ tên mặt hàng và lượng tồn thực tế.

### 5.4. Luồng Nhập Kho Không Chạm (`WatchService` + Chuỗi AI + `SSE` - Quyết định 4A)

```mermaid
sequenceDiagram
    participant FS as Thư mục incoming-receipts/
    participant Watch as ReceiptFolderWatcher (@Async)
    participant AI as ReceiptVisionChain (Ollama -> Tesseract -> Heuristic)
    participant DB as PostgreSQL
    participant SSE as SseHub -> Trình duyệt Quản lý

    FS->>Watch: Phát sinh tệp ảnh mới (scan_hd_vinamilk.jpg)
    Watch->>Watch: Đợi kích thước tệp ổn định sau 400ms (tránh đọc tệp đang copy dở)
    Watch->>Watch: Kiểm tra đuôi ảnh (.jpg/.png/.webp) & dung lượng <= 5MB
    Watch->>Watch: Tính mã băm SHA-256 của tệp ảnh
    Watch->>DB: Kiểm tra receipt_ingestions.existsByFileSha256(hash)
    alt Đã tồn tại SHA-256 (Copy trùng ảnh cũ)
        Watch->>FS: Di chuyển sang processed-receipts/ (ghi hậu tố trùng)
        Watch->>SSE: Bắn sự kiện RECEIPT_DUPLICATE nhắc Quản lý
    else Ảnh mới hoàn toàn
        Watch->>DB: Tạo bản ghi receipt_ingestions (status = PROCESSING)
        Watch->>AI: Gửi ảnh trích xuất JSON {supplierName, lines: [{rawName, qty, unitCost, lineTotal}]}
        Note over AI: 1. Thử Ollama http://localhost:11434 (qwen2.5vl:3b, timeout 30s)<br/>2. Nếu tắt -> Thử Tesseract CLI (nếu có)<br/>3. Nếu không có -> Dùng HeuristicReceiptParser nội bộ
        Watch->>DB: Fuzzy-match rawName với bảng skus (khớp mã barcode hoặc độ tương đồng từ khóa >= 0.65)
        Watch->>DB: Tra giá nhập gần nhất từ import_lines để gắn cảnh báo nếu unitCost > prevUnitCost
        Watch->>FS: Di chuyển ảnh gốc sang processed-receipts/
        Watch->>DB: Cập nhật receipt_ingestions (status = DRAFT, warning_summary)
        Watch->>SSE: Phát sự kiện RECEIPT_PARSED lên màn hình Quản lý ngay lập tức
    end
```

---

## 6. Thiết kế Kiến trúc Frontend Vue 3 (`Phong cách A`)

1. **Kế thừa Router & Pinia của nhánh `demo`**:
   - Giữ nguyên `createMemoryHistory()` trong `frontend/src/router/index.js` để đóng gói tĩnh trong JAR Spring Boot không bao giờ gặp lỗi `404` khi điều hướng.
   - Mở rộng danh sách route thành 7 màn hình sau đăng nhập khớp với bộ Prototype đã duyệt: `/pos` (`Ca trực & Bán hàng POS`), `/catalog` (`Ngành hàng & SKU`), `/stock` (`Kho hàng & Phiếu nhập`), `/customers` (`Hội viên & Hóa đơn`), `/reports` (`Báo cáo Doanh thu`), `/accounts` (`Nhân sự & Lịch sử`), và `/password` (`Đổi mật khẩu`).
2. **Quản lý Phiên & Khóa chờ trong `stores/auth.js`**:
   - Khi ứng dụng khởi tạo (`App.vue` `onMounted`), tự gọi `POST /api/auth/refresh` (kèm header `X-Requested-With: MarketChain`). Nếu còn phiên ca 12h trong cookie `HttpOnly`, người dùng vào thẳng màn hình làm việc dù vừa bấm `F5`.
   - Bộ đếm làm mới ngầm chạy mỗi `12 phút` (`720.000 ms`).
   - Bộ theo dõi không thao tác (`Idle Listener` lắng nghe `mousemove`, `keydown`, `click`, `touchstart` có throttle 5 giây): nếu `idleLockMinutes > 0` và vượt ngưỡng không thao tác, bật `auth.pinLocked = true` hiển thị `PinLockOverlay.vue` mà **không xóa giỏ hàng POS**.
3. **Quy chuẩn Giao diện & Độ tương phản Ô nhập liệu**:
   - Chuyển toàn bộ bảng màu từ `identity.css` cũ sang bộ biến **Phong cách A** (`--mc-navy: #091e3a`, `--mc-primary: #0059fd`, `--mc-ink: #01183f`, `--mc-surface: #ffffff`, `--mc-border: #cbd5e1`).
   - Khóa cứng `min-width: 0; color-scheme: only light; accent-color: #0059fd; background-color: #ffffff !important; color: #01183f !important;` trên mọi `input, select, textarea` và dùng khoảng trắng không ngắt dòng `\u00A0₫` trong `formatVnd()` để không lặp lại lỗi chữ trắng trên nền trắng hay tràn nút trong CSS Grid.
4. **Quy chuẩn HTML/CSS Hiện đại theo `Modern Web Guidance` (Áp dụng cho Chặng 4)**:
   - **Hộp thoại gốc `<dialog>` (`Top Layer`)**: Sử dụng phần tử `<dialog>` mở bằng `showModal()` (kèm `dialog:modal { overscroll-behavior: contain; }` và `dialog::backdrop { overflow: hidden; overscroll-behavior: contain; }`) thay cho lớp phủ `<div class="backdrop">` tự chế, không gắn thừa `role="dialog"` hay `aria-modal`.
     - Với `PinLockOverlay.vue`: đặt `closedby="none"` và chặn sự kiện `cancel` để ngăn thoát màn hình khóa ca bằng phím `Esc` khi chưa xác thực đúng mã PIN.
     - Với `ThermalReceiptModal.vue`: đặt `closedby="any"` để thu ngân đóng nhanh bằng phím `Esc` hoặc nhấp ra vùng nền.
   - **Ngăn kéo Hỏi nhanh Số liệu (`<dialog popover="manual">`)**: Khung trợ lý cửa hàng sử dụng `<dialog popover="manual">` để nổi trên `Top Layer` mà không làm đơ (`inert`) bảng tồn kho phía dưới khi Quản lý vừa xem gợi ý vừa bấm duyệt phiếu.
   - **Ô nhập OTP 6 số, Mã PIN 4 số & Kiểm lỗi sau tương tác (`:user-invalid`)**:
     - Dùng 1 thẻ `<input type="text" inputmode="numeric" pattern="\d{6}" maxlength="6" autocomplete="one-time-code">` duy nhất cho mã OTP (và `maxlength="4"` cho mã PIN), không dùng `type="number"` để bảo toàn chữ số `0` ở đầu và tránh nhảy số khi cuộn chuột.
     - Đặt dòng nhắc quy tắc định dạng (`hint` gắn `aria-describedby`) nằm **phía trên** thẻ `<input>` để khung tự điền (`autofill`) không che khuất hướng dẫn.
     - Sử dụng giả lớp `:user-invalid` thay cho `:invalid` để chỉ tô viền cảnh báo sau khi người dùng đã nhập sai và rời ô hoặc bấm gửi biểu mẫu.
   - **Bảng dữ liệu dài & Thông báo đẩy SSE**:
     - Bọc các bảng danh sách lớn (Tồn kho, SKU, Hóa đơn, Audit Log) trong `<div tabindex="0" role="region">` có `container-type: inline-size` và `thead { position: sticky; inset-block-start: 0; z-index: 1; }`.
     - Khi `PinLockOverlay` (modal dialog) đang mở, hàng đợi sự kiện `SSE` tạm giữ thông báo phiếu giao hàng mới và chỉ hiển thị ngay sau khi mở khóa màn hình để Quản lý không bỏ sót cảnh báo.
   - **Chính sách hỗ trợ trình duyệt (`Browser Support Policy`)**: Nhắm tới trình duyệt Chrome / Edge hiện đại tại quầy thu ngân (Baseline 2024+), không cài thêm polyfill JavaScript bên ngoài và không dùng hiệu ứng cuộn trang trí (`parallax`, `scrollytelling`).

---

## 7. Cấu hình Hạ tầng, Xử lý Lỗi & Kế hoạch Kiểm thử

### 7.1. Mở rộng Cấu hình `application.properties` và `compose.yaml`

Các thuộc tính cấu hình mới có giá trị mặc định an toàn để chạy ngay không cần chỉnh tay:

```properties
# Phiên ca trực 12 tiếng
app.jwt.shift-lifetime-seconds=${SHIFT_LIFETIME_SECONDS:43200}

# SMTP / MailHog nội bộ cho Email OTP
spring.mail.host=${MAIL_HOST:localhost}
spring.mail.port=${MAIL_PORT:1025}
spring.mail.properties.mail.smtp.timeout=3000

# Thanh toán QR & Webhook HMAC
app.payment.webhook-secret=${PAYMENT_WEBHOOK_SECRET:marketchain-local-hmac-secret-2026}
app.payment.sandbox-enabled=${PAYMENT_SANDBOX_ENABLED:true}
app.loyalty.earn-unit-vnd=100000
app.loyalty.redeem-point-vnd=1000

# AI Nội bộ (Ollama Qwen2.5-VL) & Thư mục WatchService
app.ai.ollama-base-url=${OLLAMA_BASE_URL:http://localhost:11434}
app.ai.ollama-vision-model=${OLLAMA_VISION_MODEL:qwen2.5vl:3b}
app.ai.receipts-incoming-dir=${RECEIPTS_INCOMING_DIR:../incoming-receipts}
app.ai.receipts-processed-dir=${RECEIPTS_PROCESSED_DIR:../processed-receipts}
app.ai.receipts-failed-dir=${RECEIPTS_FAILED_DIR:../failed-receipts}
```

Trong `compose.yaml`, giữ `postgres:17` làm dịch vụ mặc định (để `Start-Supermarket.cmd -UseDocker` khởi động nhanh như cũ), thêm `mailhog/mailhog` (cổng `1025`/`8025`) và `ollama/ollama` (cổng `11434`, gắn `profiles: ["ai"]` để máy yếu không bị ép tải image nặng nếu không cần).

### 7.2. Kế hoạch Kiểm thử Tự động (`Automated Verification Plan`)

Bên cạnh 3 bộ test sẵn có phải tiếp tục chạy xanh (`JwtAuthenticationTest`, `InventoryConcurrencyTest`, `SupermarketWorkflowTest`), triển khai thêm **4 lớp Integration Test mới** trên H2 (`MODE=PostgreSQL`):

1. **`ShiftSessionAndPinOtpTest`**: Kiểm chứng đăng nhập nhận cookie `MC_SHIFT`, làm mới JWT qua `/api/auth/refresh`, thu hồi phiên khi logout/đổi mật khẩu, đặt & mở khóa PIN 4 số, và luồng gửi/xác thực OTP 6 số (chặn khi nhập sai quá 5 lần).
2. **`PosShiftLoyaltyAndQrWebhookTest`**: Kiểm chứng mở ca -> tạo đơn `DRAFT` -> sửa đơn `DRAFT` -> tạo `payment_attempts` -> từ chối `401` khi chữ ký HMAC giả mạo -> chốt `PAID` khi chữ ký HMAC đúng -> gọi lặp Webhook lần 2 trả `200 OK` nhưng **không trừ kho lần 2** -> tính đúng điểm hội viên, VAT và tiền chênh lệch khi kết ca.
3. **`StockTransferAndPolicyTest`**: Kiểm chứng phiếu điều chuyển kho trừ kho xuất / cộng kho nhập nguyên tử, chặn `409` khi kho xuất không đủ hàng, phân quyền `ADMIN` đổi `idle_lock_minutes` và tự động sinh bản ghi `audit_logs`.
4. **`ZeroTouchReceiptIngestionTest`**: Thả tệp ảnh mẫu vào thư mục tạm `@TempDir` -> kiểm chứng `ReceiptFolderWatcher` bắt tệp, tạo phiếu nháp `DRAFT`, chặn tạo đúp khi thả lại cùng tệp ảnh có mã băm `SHA-256` trùng, phát sự kiện qua `SseHub` và cộng tồn kho chính thức khi Quản lý gọi API `approve`.

### 7.3. Thứ tự Triển khai Cuốn chiếu Đề xuất (4 Chặng an toàn cho 1 Developer + AI)

```mermaid
flowchart LR
  P1["Chặng 1: Migration V6 + Auth Ca 12h + PIN + OTP + Audit Log"] --> P2["Chặng 2: Đa Kho + Điều chuyển + Ca POS + Hội viên/VAT + Webhook QR"]
  P2 --> P3["Chặng 3: WatchService + Ollama/Fallback + SSE + Báo cáo CSV"]
  P3 --> P4["Chặng 4: Ráp Giao diện Vue 3 Phong cách A (8 màn hình) & Chạy Full Test"]
```

### 7.4. Nhật ký Triển khai

**Chặng 1 (đã xong trên nhánh `demo`)**: Migration `V6`, phiên ca 12h + `/api/auth/refresh`, PIN khóa màn hình, Email OTP, module Audit. Các điểm chốt khi viết code, khác hoặc chi tiết hơn bản thiết kế ở trên:

1. `shift_sessions.account_id` và `password_otps.account_id` dùng `ON DELETE CASCADE`, `receipt_ingestions.handled_by` dùng `ON DELETE SET NULL`. Lý do: các test cũ gọi `accounts.deleteAll()` trong `@BeforeEach`, nếu không có cascade thì khóa ngoại chặn xóa ngay sau lần đăng nhập đầu tiên.
2. Trước khi thêm `uq_customer_phone`, `V6` bỏ SĐT ở các bản ghi khách trùng (giữ bản ghi có `id` nhỏ nhất) để migration không vỡ trên CSDL thật đã có dữ liệu.
3. `shift_sessions.token_hash` lưu SHA-256 (hex) của phần bí mật 32 byte ngẫu nhiên trong cookie `MC_SHIFT=<id>.<secret>`, so sánh bằng `MessageDigest.isEqual`. Không dùng BCrypt vì bí mật đã đủ entropy và `/refresh` được gọi định kỳ.
4. `PUT /api/auth/pin` ghi `pin_hash` qua câu `UPDATE` hàng loạt (`AccountRepository.updatePinHash`) nên `accounts.version` không tăng, JWT và phiên ca đang dùng vẫn hợp lệ. Bộ đếm sai PIN giữ trong RAM theo tài khoản; sai 5 lần thì thu hồi JWT hiện tại và mọi phiên ca, trả `401` kèm `forceLogout: true`.
5. Endpoint bổ sung `PUT /api/management/accounts/{id}/profile {email, warehouseId}` để gán email nhận OTP và kho trực thuộc cho tài khoản đã có (theo luật `canManage` hiện hành). `POST /api/management/accounts` nhận thêm `email`, `warehouseId`, `pinCode` (đều không bắt buộc).
6. Email OTP gửi sau khi giao dịch commit, ở luồng `@Async`. Không có SMTP thì chỉ ghi cảnh báo; đặt `MAIL_DEV_LOG_OTP=true` để in mã ra log khi chạy thử không có MailHog.
7. Cookie `MC_SHIFT` mặc định không có cờ `Secure` để chạy được qua `http://` trong mạng nội bộ; đặt `COOKIE_SECURE=true` khi triển khai sau HTTPS.
8. Khi gọi `/api/auth/refresh`, SPA không được gửi header `Authorization` (JWT hết hạn sẽ bị bộ lọc Bearer trả `401` trước khi tới controller).

**Chặng 2 (đã xong trên nhánh `demo`)**: Đa kho (`CENTRAL`/`RETAIL`), chính sách kho `ADMIN`, điều chuyển kho chống deadlock, ca trực POS, đơn nháp (`Hold Bill`), hội viên tích điểm, chiết khấu %, thuế GTGT (`VAT`) và đối soát QR động qua Webhook `HMAC-SHA256` Idempotent + Sandbox Simulator:

1. `StockService.createTransfer` khởi tạo sẵn dòng tồn kho ở cả kho xuất lẫn kho nhập, sau đó gom mọi cặp `(warehouseId, skuId)` sắp xếp tăng dần trước khi đọc và cập nhật số lượng (`@Version` + `inventory.flush()`), triệt tiêu nguy cơ deadlock khi hai phiếu chuyển chéo kho chạy đồng thời.
2. `GET /api/pos/warehouses` trả danh sách các cửa hàng `RETAIL` để thu ngân mở ca mà không cần quyền `/api/management/**`. `PUT /api/admin/warehouses/{id}/policy` khóa cứng cho `ADMIN` và ghi `audit_logs`.
3. `PosShiftService.resolveActiveWarehouse` áp dụng đúng chuỗi 3 lớp (`OPEN` `PosShift` -> `employee.defaultWarehouse` -> kho `RETAIL` đầu tiên), đồng bộ với `/api/auth/me` để giao diện cập nhật tức thì `warehouseId` và `idleLockMinutes` ngay khi mở ca.
4. Khi tạo mới SKU qua API mà payload không truyền `vatRate` (như trong các test luồng cũ), `CatalogService` gán `vatRate = 0` để giữ nguyên tính tương thích ngược; khi truyền rõ `0`, `8` hoặc `10` (hoặc khởi tạo qua `DemoCatalogBootstrap`), `PosService` phân bổ VAT trên giá thuần sau chiết khấu theo từng dòng hàng.
5. `QrPaymentService.handleWebhook` kiểm tra chữ ký `HMAC-SHA256` bằng `MessageDigest.isEqual` (chấp nhận cả tiền tố `sha256=`) trước khi mượn kết nối CSDL từ HikariCP. Nếu `PaymentAttempt` đã ở trạng thái `PAID`, API trả `200 OK` (`ALREADY_PROCESSED`) mà không trừ kho hay cộng điểm lần hai. Khi thu ngân sửa hoặc hủy đơn `DRAFT`, mọi `PaymentAttempt` `PENDING` cũ của đơn tự động chuyển sang `CANCELLED`.

**Chặng 3 (đã xong trên nhánh `demo`)**: Luồng thông báo đẩy `SseHub` (`sseTicket` dùng 1 lần, hạn 30 giây), `ReceiptFolderWatcher` (`WatchService` theo dõi `incoming-receipts/`), khử trùng tệp ảnh bằng `SHA-256`, chuỗi AI 3 lớp (`Ollama Qwen2.5-VL` -> `Tesseract CLI` -> `HeuristicReceiptParser`), duyệt phiếu nhập kho, gợi ý điều chuyển chi nhánh và xuất báo cáo `CSV` UTF-8 BOM:

1. `SseHub` xóa vé khỏi `ConcurrentHashMap` ngay khi khớp lần đầu trên `GET /api/management/events?ticket=...` (single-use), đồng thời lưu đệm 50 sự kiện gần nhất để phục vụ kiểm thử và đối chiếu.
2. `ReceiptVisionExtractor` đặt `connectTimeout = 1200ms` cho `OllamaClient` để máy không chạy Ollama chuyển sang lớp dự phòng gần như tức thì, không làm treo luồng nhập phiếu.
3. `ReceiptIngestionService` kiểm tra trùng mã băm `SHA-256` trước khi trích xuất AI: tệp trùng được dời khỏi `incoming-receipts/`, không sinh bản ghi thứ hai trong CSDL và phát sự kiện `RECEIPT_DUPLICATE`. Khi đối chiếu dòng hàng với `import_lines` lịch sử, nếu đơn giá mới cao hơn giá nhập gần nhất thì hệ thống tự gắn cảnh báo trên từng dòng và tóm tắt ở `warning_summary`. Tồn kho thật chỉ được cộng khi Quản lý gọi `POST /api/management/receipt-ingestions/{id}/approve`.
4. `ReportService` bổ sung `GET /api/management/reports/transfer-suggestions` (ưu tiên kéo hàng từ kho `CENTRAL` sang cửa hàng `RETAIL` chạm ngưỡng tồn thấp), lọc báo cáo theo `?warehouseId=` và xuất `GET /api/management/reports/export.csv` kèm BOM `\uFEFF` và khóa ký tự đầu `=+-@` chống CSV formula injection.

**Chặng 4 (đã xong trên nhánh `demo`)**: Nâng cấp toàn bộ Giao diện Vue 3 SPA chính thức (`code/frontend/src/`) sang **8 màn hình Phong cách A (`Market Chain`)**, đấu nối toàn bộ REST API + `EventSource` SSE của Chặng 1, 2, 3 và tuân thủ `Modern Web Guidance`:

1. **Quản lý phiên ca 12h & tự khóa chờ**: `stores/auth.js` tự gọi `POST /api/auth/refresh` (`X-Requested-With: MarketChain`, không gửi `Authorization` cũ) khi khởi tạo ứng dụng (`F5`) và lặp mỗi 12 phút; bộ theo dõi thao tác người dùng có throttle 5 giây tự kích hoạt `PinLockModal.vue` theo `idleLockMinutes` của cửa hàng hiện tại mà giữ nguyên giỏ hàng POS trong `stores/workspace.js`.
2. **Các lớp Top Layer gốc**: `PinLockModal.vue` dùng `<dialog closedby="none">` kèm chặn sự kiện `cancel`; `ThermalReceiptModal.vue` dùng `<dialog closedby="any">` kèm fallback kiểm tra tọa độ chuột ngoài khung hộp thoại để in phiếu nhiệt 80mm; `AiAssistantDrawer.vue` dùng `<dialog popover="manual">` để nổi trên Top Layer mà không khóa cứng (`inert`) bảng dữ liệu bên dưới.
3. **Biểu mẫu, bảng dữ liệu & SSE**: Ô nhập OTP 6 số và PIN 4 số dùng `<input type="text" inputmode="numeric">` đơn nhất kèm gợi ý đặt phía trên thẻ `<input>`, kiểm lỗi sau tương tác qua `:user-invalid` và chặn gửi nhầm bộ gõ qua `isImeComposing(event)`. Khi màn hình đang khóa PIN, hàng đợi `queuedSseBanners` giữ lại thông báo phiếu giao hàng mới và hiển thị ngay khi mở khóa.
4. **Tách gói Vite (`manualChunks`)**: Tách riêng `vendor`, `chart` và tải lười (`dynamic import`) `PrototypeApp.vue` chỉ khi có tham số `?prototype=1` hoặc `?screen=`, giữ bản đóng gói SPA sản xuất gọn nhẹ và không còn cảnh báo kích thước gói.
