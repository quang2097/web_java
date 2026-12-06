# Thiết kế Trọn bộ 8 Màn hình Prototype Market Chain (PRD v1.3 - Phong cách A)

> [!IMPORTANT]
> **Đã khắc phục triệt để lỗi trùng màu chữ và màu nền ô nhập liệu (`<input>`, `<select>`, `<textarea>`):**
> Toàn bộ ô nhập liệu trên cả bản chạy trực tiếp Vue 3 ([styles.css](file:///home/antigravity/trungbui551/web_java/code/frontend/styles.css)) lẫn tệp HTML độc lập đều được khóa cứng chế độ sáng (`color-scheme: light !important`), nền trắng `#FFFFFF`, chữ xanh mực đậm `#01183F` (tỷ lệ tương phản **17.4 : 1**), viền `#CBD5E1`, chữ gợi ý `#64748B` và chống ghi đè màu khi trình duyệt bật Dark Mode hoặc tự động điền (Autofill).

---

## 1. Hệ quy chiếu Thị giác đã chốt (Phong cách A + Màu xanh Logo)

- **Thương hiệu**: Logo `Market Chain` đặt trên cột điều hướng trái nền Xanh Navy đậm (`#091E3A`) có thanh nhấn đỉnh `5px` màu Xanh dương Logo (`#0059FD`).
- **Mặt bàn làm việc**: Nền trắng phẳng (`#FFFFFF`), phân tách khu vực bằng đường kẻ mảnh `1px` (`#E2E8F0`, `#CBD5E1`) thay cho các thẻ nổi lồng nhau.
- **Chữ & Con số**: Phông `Be Vietnam Pro`, cỡ chữ tối thiểu `12px`, bật `tabular-nums` cho mọi cột đơn giá, tồn kho, mã vạch, điểm hội viên và đồng hồ ca trực.

---

## 2. Bản đồ phủ kín 13 Tính năng PRD v1.3 trên 8 Màn hình

| Màn hình (`?screen=`) | Thành phần Vue 3 | Các Feature trong PRD v1.3 được hiện thực hóa |
| :--- | :--- | :--- |
| **1. Đăng nhập** (`login`) | [AuthScreenA.vue](file:///home/antigravity/trungbui551/web_java/code/frontend/src/prototype/AuthScreenA.vue) | **Feature 1**: Đăng nhập mở phiên ca trực 12 giờ liên tục, hiển thị giờ hệ thống và ca hiện tại. |
| **2. Quên & Đổi MK** (`password`) | [AuthScreenA.vue](file:///home/antigravity/trungbui551/web_java/code/frontend/src/prototype/AuthScreenA.vue) | **Feature 3**: Gồm đủ 3 luồng: (1) Gửi phiếu yêu cầu nội bộ lên Quản lý/Admin, (2) Tự khôi phục qua **Email OTP 6 số** kèm hộp thư giả lập **MailHog**, (3) Chủ động đổi mật khẩu (12-72 ký tự, tăng `version` thu hồi phiên cũ). |
| **3. Ca trực & POS** (`pos`) | [PosScreenA.vue](file:///home/antigravity/trungbui551/web_java/code/frontend/src/prototype/PosScreenA.vue) | **Features 6, 7, 8, 9**: Mở ca / Kết ca & kiểm quỹ tiền mặt lý thuyết so với thực đếm; Quét mã vạch SKU; **Giữ đơn tạm (Hold Bill)** & gọi lại đơn nháp; Tra cứu/tạo nhanh hội viên & đổi điểm tích lũy; Chiết khấu % & thuế GTGT (`VAT 8%/10%`); Thu tiền mặt & **VietQR động kèm nút giả lập Webhook** tự chốt đơn và bung phiếu in nhiệt `80mm`. |
| **4. Ngành hàng & SKU** (`catalog`) | [CatalogScreenA.vue](file:///home/antigravity/trungbui551/web_java/code/frontend/src/prototype/CatalogScreenA.vue) | **Feature 4**: Thêm ngành hàng, tạo sản phẩm & biến thể SKU (mã vạch, quy cách, đơn vị tính, thuế VAT, ngưỡng `min_stock_level`), bật/tắt kinh doanh và sửa giá bán trực tiếp có ghi nhận vào Audit Log. |
| **5. Kho & AI Không chạm** (`inventory`) | [InventoryScreenA.vue](file:///home/antigravity/trungbui551/web_java/code/frontend/src/prototype/InventoryScreenA.vue) | **Features 1, 5, 12, 13**: (Tab 1) **Nhập kho Không chạm (Zero-Touch Receipt)**: nút mô phỏng máy scan thả ảnh vào `incoming-receipts/` kích hoạt `WatchService` + `Qwen2.5-VL` bóc tách chữ, cảnh báo dòng viết tắt/tăng giá nhập và đẩy banner **SSE** thời gian thực; (Tab 2) **Dự báo đứt hàng AI** & nút duyệt chuyển kho 1 chạm + bảng tồn kho đa điểm (`version`); (Tab 3) Lập phiếu Nhập/Chuyển kho thủ công & cấu hình thời gian tự khóa màn hình chờ theo từng cửa hàng (`Tắt tự khóa` / `30 phút` / `60 phút`). |
| **6. Hội viên & Hóa đơn** (`customers`) | [CustomersInvoicesScreenA.vue](file:///home/antigravity/trungbui551/web_java/code/frontend/src/prototype/CustomersInvoicesScreenA.vue) | **Features 7, 8, 9**: Danh bạ khách hàng thành viên (điểm tích lũy, tổng chi tiêu), biên bản kết ca gần nhất và sổ tra cứu chứng từ hóa đơn kèm nút xem/in lại **phiếu nhiệt khổ 80mm**. |
| **7. Báo cáo Doanh thu** (`dashboard`) | [DashboardScreenA.vue](file:///home/antigravity/trungbui551/web_java/code/frontend/src/prototype/DashboardScreenA.vue) | **Feature 10**: Chỉ số doanh thu lũy kế 7 ngày, biểu đồ cột so sánh doanh thu theo cửa hàng (`CH-Q1`, `CH-Q7`), thanh tỷ trọng QR so với Tiền mặt, Top 5 SKU chủ lực và nút tải tệp **Báo cáo CSV**. |
| **8. Nhân sự & Audit Log** (`admin`) | [AdminAccountsScreenA.vue](file:///home/antigravity/trungbui551/web_java/code/frontend/src/prototype/AdminAccountsScreenA.vue) | **Features 2, 3, 11**: Tạo tài khoản nhân sự gắn cửa hàng & mã PIN 4 số theo đúng phân quyền UML (`MANAGER` chỉ tạo/duyệt `STAFF`; `ADMIN` tạo/duyệt cả 3 cấp), khóa/mở khóa tài khoản và tra cứu bảng **Nhật ký Kiểm toán (Audit Log)** bất biến. |
| **Lớp phủ dùng chung** | [OverlaysA.vue](file:///home/antigravity/trungbui551/web_java/code/frontend/src/prototype/OverlaysA.vue) & [AppShellA.vue](file:///home/antigravity/trungbui551/web_java/code/frontend/src/prototype/AppShellA.vue) | **Features 1, 9, 12, 13**: Màn hình **Khóa tạm bằng mã PIN 4 số** (giữ nguyên giỏ hàng đang quét dở); Hộp thoại xem trước & in **phiếu nhiệt 80mm** (`@media print`); Banner **SSE** toàn cục và ngăn kéo **Trợ lý AI Quản trị** tích hợp ngay trong giao diện web. |

---

## 3. Luồng tương tác gợi ý để kiểm thử nhanh

```mermaid
flowchart LR
  S1["1. Đăng nhập hoặc chọn Actor (NV / QL / Admin)"] --> S3["3. POS: Quét hàng, Giữ đơn, Giả lập Webhook QR"]
  S3 --> R80["Xem Phiếu in nhiệt 80mm & Khóa tạm bằng PIN 1234"]
  R80 --> S5["5. Kho & AI Không chạm: Bấm mô phỏng ảnh mới (SSE)"]
  S5 --> S7["7. Báo cáo Doanh thu: Lọc cửa hàng & Tải CSV"]
  S7 --> S8["8. Nhân sự & Audit Log: Kiểm tra lịch sử thao tác"]
```
