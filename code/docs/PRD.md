# PRD - Market Chain

**Mô tả ngắn:** Hệ thống web quản lý vận hành chuỗi siêu thị và bán hàng tại quầy (POS) dành cho thu ngân, quản lý cửa hàng và quản trị viên. Ứng dụng giải quyết trọn vẹn luồng mở ca, quét mã SKU, thu tiền mặt hoặc QR tự động đối soát, điều phối tồn kho đa điểm bán và phân quyền nhân sự chặt chẽ.

---

## ① Overview

- **App name:** Market Chain
- **Tagline:** Hệ thống bán hàng tại quầy (POS) và quản trị tồn kho đa chi nhánh cho chuỗi siêu thị bán lẻ.
- **Problem:** Các cửa hàng bán lẻ nhiều quầy thu ngân thường gặp tình trạng lệch tồn kho khi hai quầy bán cùng mặt hàng cuối cùng, lúng túng khi khách quên ví làm ùn tắc hàng chờ, khó đối soát tiền mặt với chuyển khoản QR cuối ca, và rủi ro lộ quyền khi dùng chung máy tính tại quầy.
- **Solution:** Cung cấp một nền tảng web tập trung gồm: (1) Quầy POS quét mã vạch nhanh có giữ đơn nháp, in hóa đơn nhiệt 80mm và thanh toán QR Sandbox tự động xác nhận qua webhook; (2) Quản lý tồn kho đa điểm bán dùng khóa phiên bản (`@Version` Optimistic Locking) chống âm kho; (3) Phân quyền 3 tầng (`STAFF`, `MANAGER`, `ADMIN`) kết hợp phiên ca trực liên tục có thời gian tự khóa màn hình tùy chỉnh riêng theo từng cửa hàng (`30 phút`, `60 phút` hoặc `Tắt tự khóa trong ca`).
- **Platform:** Web (Tối ưu cho màn hình máy tính/cảm ứng quầy POS Desktop và máy tính bảng của Quản lý kho; hỗ trợ xem báo cáo Responsive trên Mobile).

---

## ② Target User

### Persona 1 (Người dùng thường xuyên nhất - Thu ngân)
- **Tên / độ tuổi / nghề nghiệp:** Trần Thanh Hà, 23 tuổi, Nhân viên thu ngân ca sáng tại cửa hàng Market Chain Quận 1.
- **Họ đang làm gì hàng ngày:** Nhận bàn giao tiền lẻ đầu ca, đứng quầy quét mã vạch hàng trăm sản phẩm mỗi giờ, thu tiền mặt hoặc tạo mã QR cho khách quét, in hóa đơn và kiểm đếm tiền bàn giao cuối ca.
- **Nỗi đau cụ thể:** Đang tính tiền giỏ hàng 30 món mà khách chạy đi lấy thêm đồ thì người phía sau phải đứng đợi; khách chuyển khoản QR xong phải chụp màn hình gửi vào nhóm chat hỏi quản lý tiền đã về chưa; những khung giờ vắng khách (30-45 phút mới có một lượt khách) mà bị bắt đăng nhập lại mật khẩu dài liên tục thì rất phiền và làm khách phải chờ.
- **Họ dùng tool nào hiện tại:** Máy quét mã vạch USB cầm tay (giả lập bàn phím), phần mềm bán hàng cũ rời rạc với bảng Excel kiểm tiền cuối ca và mã QR giấy dán cố định trên mặt bàn.

### Persona 2 (Người vận hành & kiểm soát - Quản lý cửa hàng)
- **Tên / độ tuổi / nghề nghiệp:** Nguyễn Minh Anh, 30 tuổi, Quản lý cửa hàng phụ trách hàng hóa và nhân sự ca trực.
- **Họ đang làm gì hàng ngày:** Nhập hàng từ kho tổng về kệ bán lẻ, kiểm tra mặt hàng sắp hết, cấp tài khoản cho thu ngân mới, hỗ trợ thu ngân quên mật khẩu và đối chiếu doanh thu cuối ngày.
- **Nỗi đau cụ thể:** Tồn kho trên máy báo còn nhưng ra kệ đã hết do không tách rõ kho tổng và kệ bán lẻ; không biết ai đã chỉnh sửa số lượng tồn hay giá bán khi phát sinh thất thoát.
- **Họ dùng tool nào hiện tại:** Sổ phiếu nhập kho giấy, file Google Sheets tổng hợp doanh thu và nhắn tin Zalo duyệt mật khẩu.

### Persona 3 (Quản trị toàn chuỗi - Admin)
- **Tên / độ tuổi / nghề nghiệp:** Lê Hoàng Nam, 34 tuổi, Quản trị viên hệ thống chuỗi Market Chain.
- **Họ đang làm gì hàng ngày:** Thiết lập danh mục chi nhánh/kho, cấu hình chính sách bảo mật quầy phù hợp lưu lượng khách từng cửa hàng, phân quyền cho Quản lý và xem báo cáo doanh thu toàn chuỗi.
- **Nỗi đau cụ thể:** Cần khóa tức thời quyền truy cập của nhân sự nghỉ việc mà không phải đợi hết ca, đồng thời phân tách rõ việc Quản lý chỉ được tạo/duyệt tài khoản Nhân viên chứ không được tự tạo tài khoản Admin.
- **Họ dùng tool nào hiện tại:** Truy cập trực tiếp cơ sở dữ liệu (pgAdmin) để sửa bảng tài khoản thủ công.

---

## ③ Features & User Stories

### 🟢 MUST (bắt buộc có trong MVP)

#### Feature 1: Đăng nhập, Đăng xuất & Chính sách Khóa Màn hình Tùy chỉnh theo Cửa hàng
- **Story:** Là **Admin và nhân viên thu ngân**, tôi muốn **phiên làm việc tại quầy được duy trì xuyên suốt ca trực và cho phép Admin cấu hình thời gian chờ khóa màn hình riêng cho từng cửa hàng (`30 phút`, `60 phút` hoặc `Tắt tự khóa trong ca`)**, để **các cửa hàng vắng khách không bị phiền phức phải đăng nhập đi đăng nhập lại, trong khi các điểm bán đông người vẫn an toàn**.
- **Done khi:**
  - ✅ Xác thực `accountName` (3-64 ký tự) và `password` BCrypt (12-72 ký tự ASCII) qua `POST /api/auth/login`; giao diện Phong cách A (thương hiệu Market Chain, màu `#0059FD` / `#091E3A`).
  - ✅ **Duy trì phiên ngầm trong ca**: Backend vẫn dùng các mã JWT ngắn hạn (15 phút/lượt để dễ thu hồi), nhưng trình duyệt tự động gọi làm mới ngầm định kỳ suốt ca làm việc (tối đa 12 tiếng) để không bao giờ rớt phiên kỹ thuật khi đang mở tab.
  - ✅ **Tùy chỉnh thời gian chờ theo từng cửa hàng (`warehouses.idle_lock_minutes`)**: Admin chọn `30 phút`, `60 phút` hoặc `0 (Tắt tự khóa trong ca)`. Với cửa hàng chọn `Tắt tự khóa`, quầy giữ mở sẵn sàng dù 1-2 tiếng mới có khách; với cửa hàng bật `30/60 phút` (hoặc khi thu ngân chủ động bấm nút `Khóa tạm`), màn hình chuyển sang lớp khóa chờ giữ nguyên giỏ hàng và mở lại nhanh bằng mã PIN 4 số hoặc mật khẩu.
  - ✅ Bấm `Đăng xuất` gọi `POST /api/auth/logout` ghi ngay `jti` vào bảng `revoked_tokens`; mọi request dùng lại token cũ bị từ chối với HTTP `401`.
  - ❌ Không lưu token dài hạn vào `localStorage` trên ổ cứng trình duyệt.

#### Feature 2: Quản lý Nhân sự & Cấp phát Tài khoản Phân tầng theo Vai trò
- **Story:** Là **Quản lý cửa hàng hoặc Admin**, tôi muốn **tạo hồ sơ nhân viên gắn với điểm bán/kho trực thuộc và cấp tài khoản đúng thẩm quyền của mình**, để **nhân viên mới bắt đầu làm việc ngay mà không vượt quyền quản trị**.
- **Done khi:**
  - ✅ Admin (`ADMIN`) tạo được tài khoản thuộc cả 3 vai trò (`ADMIN`, `MANAGER`, `STAFF`), gán kho/cửa hàng mặc định, bật/khóa (`enabled`) tài khoản bất kỳ (trừ tự khóa chính mình).
  - ✅ Quản lý (`MANAGER`) chỉ được phép tạo tài khoản vai trò `STAFF` thuộc cửa hàng mình quản lý và bật/khóa tài khoản `STAFF`; backend trả HTTP `403` nếu `MANAGER` gửi yêu cầu tạo `MANAGER` hoặc `ADMIN`.
  - ✅ Khi khóa tài khoản (`enabled = false`) hoặc đổi vai trò, cột `accounts.version` tự tăng thêm 1 làm vô hiệu hóa tức thì mọi phiên đang mở của tài khoản đó.
  - ❌ Không làm hệ thống chấm công tính lương nhân sự hay xếp lịch ca tự động phức tạp.

#### Feature 3: Quên mật khẩu, Yêu cầu Cấp lại & Đổi mật khẩu (Kết hợp Duyệt nội bộ + Email OTP)
- **Story:** Là **Nhân viên hoặc Quản lý**, tôi muốn **tự đổi mật khẩu định kỳ hoặc gửi yêu cầu cấp lại mật khẩu (qua phê duyệt cấp trên hoặc mã OTP Email)**, để **khôi phục quyền truy cập nhanh chóng khi quên mật khẩu đầu ca**.
- **Done khi:**
  - ✅ **Luồng Đổi mật khẩu chủ động** (cho cả `STAFF`, `MANAGER`, `ADMIN`): Xác thực mật khẩu hiện tại, nhập mật khẩu mới (12-72 ký tự) và xác nhận khớp; lưu BCrypt mới và tăng `accounts.version`.
  - ✅ **Luồng Yêu cầu phê duyệt nội bộ** (luôn hoạt động không cần mạng ngoài): Người quên mật khẩu nhập `employeeCode`, `fullName`, `accountName` tạo bản ghi `PENDING` trong bảng `password_reset_requests`. `MANAGER` chỉ xem và duyệt yêu cầu của `STAFF`; `ADMIN` xem và duyệt yêu cầu của cả `STAFF` và `MANAGER` để cấp mật khẩu tạm.
  - ✅ **Luồng OTP qua Email** (tùy chọn khi nhân sự đã khai báo `email` và cấu hình SMTP/MailHog): Gửi mã OTP 6 chữ số có hiệu lực 5 phút (tối đa nhập sai 5 lần) để người dùng tự đặt lại mật khẩu.
  - ❌ Không tích hợp cổng SMS trả phí của nhà mạng viễn thông (chỉ hỗ trợ Email SMTP/MailHog và duyệt nội bộ).

#### Feature 4: Quản lý Danh mục Ngành hàng, Sản phẩm, Biến thể SKU & Ảnh mặt hàng
- **Story:** Là **Quản lý hoặc Admin**, tôi muốn **quản lý nhóm ngành hàng, thông tin sản phẩm, nhiều quy cách đóng gói (SKU), mã vạch và giá bán niêm yết**, để **thu ngân quét mã nhận diện chính xác từng đơn vị hàng hóa (lon, lốc, thùng)**.
- **Done khi:**
  - ✅ CRUD Ngành hàng (`categories`: Thực phẩm tươi, Đồ uống, Gia vị, Hóa mỹ phẩm...) và Sản phẩm (`products`: tên, mô tả, ảnh đại diện lưu local/static, trạng thái đang bán/ngừng bán).
  - ✅ Một sản phẩm gắn được nhiều `skus` (`code`/barcode duy nhất, `variant`, `unit`, `unit_price >= 0`, `min_stock_level`).
  - ✅ Thay đổi `unit_price` của SKU chỉ áp dụng cho các giao dịch mới, không làm thay đổi lịch sử giá (`invoice_lines.unit_price`) của các hóa đơn đã lập trước đó.
  - ❌ Không làm công cụ thiết kế và in tem mã vạch chuyên dụng ra máy in tem nhiệt.

#### Feature 5: Quản lý Đa Kho / Chi nhánh, Phiếu Nhập kho, Điều chuyển & Cảnh báo Tồn tối thiểu
- **Story:** Là **Quản lý kho hoặc Admin**, tôi muốn **quản lý tồn kho tách biệt theo từng kho/cửa hàng thông qua phiếu nhập hàng và phiếu chuyển kho nội bộ**, để **số liệu tồn kệ luôn có chứng từ đối chiếu và biết ngay mặt hàng nào sắp hết**.
- **Done khi:**
  - ✅ CRUD Kho/Điểm bán (`warehouses`: mã kho, tên điểm bán, loại Kho tổng hoặc Quầy bán lẻ, cấu hình `idle_lock_minutes` gồm `30`, `60` hoặc `0 - Tắt tự khóa trong ca`).
  - ✅ Tạo **Phiếu nhập kho** (tăng `inventory.quantity`) và **Phiếu điều chuyển kho** (trừ kho xuất, cộng kho nhập trong cùng 1 transaction có kiểm tra `@Version`).
  - ✅ Hiển thị danh sách tồn kho theo kho kèm bộ lọc cảnh báo đỏ cho các SKU có `quantity <= min_stock_level`.
  - ❌ Không làm quản lý công nợ phải trả nhà cung cấp nhiều kỳ hạn thanh toán.

#### Feature 6: Mở ca, Kết ca & Kiểm quỹ Tiền mặt tại Quầy POS
- **Story:** Là **nhân viên thu ngân**, tôi muốn **khai báo điểm bán trực ca cùng số tiền mặt đầu ca khi mở quầy, và chốt sổ tiền mặt thực tế khi kết thúc ca**, để **trừ tồn kho đúng cửa hàng đang đứng và bàn giao quỹ minh bạch cho quản lý**.
- **Done khi:**
  - ✅ Trước khi lập hóa đơn đầu tiên trong ca, thu ngân mở ca (`pos_shifts`): xác nhận cửa hàng/kho bán lẻ đang đứng và nhập số `opening_cash >= 0`.
  - ✅ Khi bấm `Kết ca`, hệ thống tự tổng hợp: tổng tiền mặt thu được từ các hóa đơn `PAID` trong ca, tổng tiền chuyển khoản QR, số tiền lý thuyết phải có trong két, và cho thu ngân nhập `closing_cash_actual` để tính chênh lệch thừa/thiếu kèm ghi chú.
  - ❌ Không kết nối phần cứng ngăn kéo đựng tiền tự bung qua cổng RJ11/COM vật lý.

#### Feature 7: Bán hàng POS: Quét mã SKU, Đếm số lượng, Giữ đơn tạm (`Hold Bill`) & In Hóa đơn 80mm
- **Story:** Là **nhân viên thu ngân**, tôi muốn **quét mã vạch liên tục để tự cộng dồn số lượng, lưu tạm giỏ hàng khi khách cần lấy thêm đồ và in phiếu hóa đơn khổ 80mm sau khi thu tiền**, để **xử lý hàng chờ tại quầy nhanh và chính xác**.
- **Done khi:**
  - ✅ Ô quét mã luôn sẵn sàng nhận chuỗi mã SKU + phím `Enter` từ súng mã vạch hoặc tìm theo tên sản phẩm; quét trùng mã tự cộng dồn `quantity` trên 1 dòng và kiểm tra ngay tồn kệ của cửa hàng hiện tại.
  - ✅ Bấm **Giữ đơn tạm** lưu hóa đơn ở trạng thái `DRAFT` (chưa trừ tồn kho thật) để màn hình trống phục vụ khách kế tiếp; cho phép mở danh sách đơn nháp gọi lại bất kỳ đơn nào lên quầy hoặc hủy nháp.
  - ✅ Sau khi hóa đơn chuyển sang `PAID`, hiển thị mẫu phiếu in nhiệt khổ 80mm chuẩn (logo Market Chain, chi nhánh, mã hóa đơn, thu ngân, bảng món hàng, tổng tiền, phương thức thanh toán) gọi thẳng `window.print()`.
  - ❌ Không làm chế độ bán hàng ngoại tuyến hoàn toàn (Offline IndexedDB sync) khi mất kết nối mạng LAN tới máy chủ.

#### Feature 8: Thanh toán Đa phương thức (Tiền mặt & Cổng QR Động Sandbox Tự đối soát)
- **Story:** Là **nhân viên thu ngân**, tôi muốn **thu tiền mặt (tự tính tiền thừa) hoặc sinh mã QR động cho từng hóa đơn và nhận thông báo thanh toán thành công tự động từ cổng thanh toán**, để **không phải kiểm tra ảnh chụp màn hình chuyển khoản thủ công**.
- **Done khi:**
  - ✅ **Tiền mặt**: Nhập tiền khách đưa (hoặc bấm mệnh giá nhanh), kiểm tra `tiền khách đưa >= tổng phải thu`, hiển thị tiền thừa, ghi hóa đơn `PAID` và trừ tồn kho bằng [`InventoryService.decreaseStock`](file:///home/antigravity/trungbui551/web_java/code/backend/src/main/java/com/supermarket/service/InventoryService.java) trong cùng 1 transaction CSDL.
  - ✅ **Chuyển khoản QR Sandbox (PayOS / VNPay Sandbox + Trình giả lập Webhook cho môi trường chấm bài local)**: Tạo bản ghi `payment_attempts` với mã đơn duy nhất ngoài transaction kho, sinh mã QR động hiển thị số tiền chính xác tại quầy; khi nhận IPN/Webhook hợp lệ chữ ký HMAC và đúng số tiền, chuyển hóa đơn sang `PAID` (đảm bảo idempotent nếu callback gọi lặp) và trừ tồn kho.
  - ✅ Có nút **Giả lập khách đã quét thành công (Sandbox Dev Trigger)** ở chế độ local/Docker khi không mở tunnel ra internet công cộng để giảng viên/người chấm kiểm thử trọn luồng webhook.
  - ❌ Tuyệt đối không đánh dấu hóa đơn `PAID` chỉ dựa trên redirect trình duyệt phía client nếu chưa xác thực chữ ký callback trên backend.

---

### 🔵 SHOULD (nên có, không gấp)

#### Feature 9: Khách hàng Thành viên, Tích điểm, Chiết khấu & Thuế GTGT (VAT)
- **Story:** Là **nhân viên thu ngân**, tôi muốn **tra cứu hoặc tạo nhanh khách hàng bằng số điện thoại ngay tại quầy, áp dụng chiết khấu/khuyến mãi, tính thuế VAT và cộng điểm tích lũy**, để **khuyến khích khách quay lại mua sắm tại chuỗi Market Chain**.
- **Done khi:**
  - ✅ Nhập số điện thoại tại quầy POS để gắn khách hàng (hoặc thêm nhanh `full_name` + `phone` nếu khách mới); tự cộng điểm theo tỷ lệ cấu hình (ví dụ `10.000 ₫ = 1 điểm`) và cho phép đổi điểm giảm trừ trực tiếp trên hóa đơn tiếp theo.
  - ✅ Hỗ trợ mã giảm giá / chiết khấu phần trăm trên hóa đơn và tách dòng thuế GTGT (`0%`, `8%`, `10%`) rõ ràng trên chi tiết hóa đơn.
  - ❌ Không làm hệ thống chiến dịch phức tạp kiểu "mua 2 tặng 1 chéo nhiều ngành hàng theo khung giờ vàng".

#### Feature 10: Dashboard Thống kê Doanh thu theo Ngày / Ca / Chi nhánh & Phương thức
- **Story:** Là **Quản lý hoặc Admin**, tôi muốn **xem bảng tổng hợp và biểu đồ doanh thu theo khoảng thời gian, chi nhánh, thu ngân và tỷ trọng Tiền mặt so với QR**, để **nắm bắt hiệu quả kinh doanh mà không cần cộng sổ thủ công**.
- **Done khi:**
  - ✅ Trang Dashboard hiển thị tổng doanh thu thuần, số lượng hóa đơn `PAID`, giá trị trung bình mỗi đơn, cơ cấu Tiền mặt / Chuyển khoản QR, và Top 10 SKU bán chạy nhất; cho phép xuất bảng báo cáo ra tệp CSV.
  - ❌ Không nhúng công cụ BI thương mại bên ngoài (PowerBI / Tableau).

#### Feature 11: Nhật ký Kiểm toán Hệ thống (`Audit Log`)
- **Story:** Là **Quản trị viên**, tôi muốn **xem lại lịch sử các thay đổi nhạy cảm trên hệ thống (đổi giá SKU, nhập/chuyển kho, tạo/khóa tài khoản, duyệt đổi mật khẩu)**, để **truy vết chính xác người thực hiện khi cần kiểm tra nội bộ**.
- **Done khi:**
  - ✅ Backend tự ghi nhận `actor_account`, `action_type`, `target_entity`, dữ liệu tóm tắt trước/sau và `created_at` vào bảng `audit_logs`; màn hình Admin cho phép lọc theo ngày, tài khoản và loại hành động.
  - ❌ Không lưu log cho các thao tác chỉ đọc dữ liệu (`GET`).

#### Feature 12: Trợ lý AI Nội bộ Dự báo Đứt hàng & Tự động Đề xuất Điều chuyển Kho
- **Story:** Là **Quản lý cửa hàng hoặc Admin**, tôi muốn **ngay khi mở màn hình Kho hàng hoặc bấm vào khung Trợ lý AI tích hợp sẵn trong web Market Chain, hệ thống tự động phân tích tốc độ bán và hiển thị sẵn đề xuất điều chuyển hàng hóa**, để **xử lý nhập/chuyển kho khép kín ngay trên phần mềm mà không cần dùng công cụ bên ngoài**.
- **Done khi:**
  - ✅ Tích hợp **bảng Đề xuất thông minh & khung Chat trợ lý quản trị** nằm trực tiếp bên trong giao diện web `Market Chain` (cùng tông Phong cách A).
  - ✅ Backend tự động chạy mô hình dự báo chuỗi thời gian (Exponential Smoothing / vận tốc bán 7-14 ngày trên `invoice_lines`) kết hợp LLM nội bộ (`Ollama`) để chỉ rõ SKU nào sắp đứt hàng ở chi nhánh nào và điền sẵn nút **Duyệt tạo phiếu điều chuyển 1 chạm**.
  - ✅ Chạy khép kín 100% qua dịch vụ AI nội bộ (`Ollama` trong `compose.yaml` + bộ dự báo Java thuần dự phòng cho máy cấu hình yếu), không cần đăng ký API Key bên ngoài và không bao giờ dính lỗi giới hạn lượt gọi (`429`).
  - ❌ AI chỉ khởi tạo phiếu nháp và gợi ý trên giao diện, không tự ý trừ/cộng tồn kho thật nếu Quản lý chưa bấm xác nhận.

#### Feature 13: Tự động Phát hiện, Đọc & Phân tích Ảnh Phiếu Giao hàng Không chạm (`Zero-Touch Receipt Ingestion`)
- **Story:** Là **Quản lý kho**, tôi muốn **ngay khi máy scan hoặc điện thoại nhân viên dưới kho chụp phiếu giao hàng đồng bộ vào thư mục nhận chứng từ, hệ thống tự động bắt lấy ảnh, bóc tách mặt hàng, phân tích biến động giá nhập và bật thông báo phiếu nhập kho nháp lên màn hình của tôi**, để **kiểm duyệt tức thì mà không phải tự tay kéo thả từng tệp ảnh**.
- **Done khi:**
  - ✅ Dịch vụ ngầm trong Spring Boot (`Java WatchService` theo dõi thư mục `incoming-receipts/` kèm cổng Webhook nhận ảnh nội bộ) tự động phát hiện tệp ảnh mới phát sinh (`PNG`, `JPG`, `WEBP`), kiểm tra mã băm SHA-256 tránh xử lý trùng lặp và chuyển tệp đã đọc sang `processed-receipts/`.
  - ✅ Mô hình thị giác nội bộ **`Qwen2.5-VL` (`qwen2.5vl:3b` qua `Ollama`, có `PaddleOCR`/`Tesseract` dự phòng cho máy chỉ chạy CPU)** tự động bóc tách bảng hàng hóa, kiểm tra chéo phép nhân `số lượng * đơn giá = thành tiền` trên tờ giấy, đối chiếu mức chênh lệch đơn giá so với lịch sử giá của `skus` và tạo sẵn **Phiếu nhập kho nháp**.
  - ✅ Đẩy thông báo thời gian thực qua **Server-Sent Events (`SSE`)** lên thẳng giao diện web `Market Chain` của Quản lý kèm báo cáo tóm tắt (số dòng khớp chuẩn, dòng cảnh báo lệch giá hoặc chưa rõ mã SKU tô vàng) để Quản lý chỉ việc xem lại và bấm **Duyệt nhập kho** (vẫn giữ thêm nút tải ảnh thủ công khi cần).
  - ❌ Không tự động cộng vào tồn kho chính thức (`inventory.quantity`) nếu Quản lý chưa bấm nút xác nhận trên phiếu nháp.

---

### 🟠 NICE TO HAVE (sau này thêm)

- **Trả hàng & Hoàn tiền sau thanh toán (`Return & Refund`):** Xử lý khách mang hóa đơn `PAID` quay lại đổi/trả một phần hoặc toàn bộ mặt hàng kèm nhập ngược lại tồn kho và xuất phiếu chi hoàn tiền.
- **Quản lý Hạn sử dụng theo Lô (`Batch/Lot FEFO`):** Theo dõi ngày hết hạn của từng lô hàng thực phẩm tươi sống/sữa và cảnh báo hàng cận date trước 15 ngày.
- **Ứng dụng Mobile Kiểm kho bằng Camera:** Dùng camera điện thoại quét mã vạch kiểm kê thực tế trên kệ.
- **Kết nối Hóa đơn Điện tử Cơ quan Thuế:** Phát hành hóa đơn điện tử có mã của cơ quan thuế khởi tạo từ máy tính tiền.

---

## ④ Tech Stack

| Layer | Tech | Lý do chọn |
| :--- | :--- | :--- |
| **Frontend** | Vue 3.5 (Composition API) + Vite 6 + Plain Scoped CSS + EventSource (SSE) | Nhẹ, tốc độ tải nhanh, kiểm soát trọn vẹn giao diện Phong cách A (`Market Chain` `#0059FD` / `#091E3A`) và nhận thông báo phân tích chứng từ thời gian thực qua SSE. |
| **Backend** | Java 17/21 + Spring Boot 3 REST + Spring Data JPA (Hibernate) + Flyway + NIO WatchService | Đáp ứng đầy đủ `@Transactional`, `@Version` chống âm kho, quản lý migration `V1`/`V2` và theo dõi thư mục ảnh phát sinh theo sự kiện hệ điều hành. |
| **Database** | PostgreSQL 17 (H2 ở chế độ PostgreSQL cho Isolated Test) | CSDL quan hệ chuẩn mực, thực thi nghiêm ngặt khóa ngoại, `UNIQUE`, và `CHECK (quantity >= 0, unit_price >= 0)`. |
| **Auth** | Spring Security 6 OAuth2 Resource Server (HS256 JWT) + BCrypt | Stateless kết hợp kiểm tra trạng thái tài khoản (`enabled`, `version`) và bảng `revoked_tokens` trên PostgreSQL; tự duy trì phiên ngầm trọn ca (12 tiếng) kèm chính sách khóa màn hình chờ tùy chỉnh theo từng cửa hàng (`30p` / `60p` / `Tắt`). |
| **In-App AI Engine** | Ollama Container nội bộ (`qwen2.5vl:3b`) + PaddleOCR/Tesseract + Java Time-Series Forecasting | Mô hình thị giác mã nguồn mở đọc hóa đơn tiếng Việt và bảng biểu hàng đầu hiện nay, chạy 100% nội bộ không cần API Key, không lo lỗi `429`, có lớp dự phòng CPU cho máy cấu hình thấp. |
| **Hosting** | Local Launcher (`Start-Supermarket.cmd` / PowerShell) + Docker Compose | Phù hợp mục tiêu đồ án / dự án mẫu chạy ổn định một chạm trên máy cá nhân hoặc môi trường Docker đồng nhất khi bảo vệ/demo. |

---

## ⑤ Integration Points

### 1. Cổng Thanh toán QR Động Sandbox (VNPay / PayOS Sandbox + Local Webhook Simulator)
1. Khi thu ngân chọn **Chuyển khoản QR**, frontend gọi `POST /api/pos/invoices/{id}/qr-payment`.
2. Backend tạo bản ghi `payment_attempts` (`PENDING`, mã `merchant_order_ref` duy nhất, `amount`), gọi API Sandbox bên ngoài phạm vi transaction giữ khóa kho để lấy chuỗi dữ liệu VietQR / URL thanh toán và trả về hiển thị mã QR trên màn hình quầy.
3. Khi khách quét thanh toán (hoặc người chấm bài bấm nút **Giả lập thanh toán Sandbox** khi chạy offline không có public URL), hệ thống gửi callback ký HMAC-SHA256 vào `POST /api/payments/webhook`.
4. Backend kiểm tra chữ ký HMAC, đối chiếu khớp `amount`, khóa bản ghi thanh toán để xử lý idempotent, trừ tồn kho qua `InventoryService.decreaseStock` và cập nhật hóa đơn sang `PAID`; frontend nhận trạng thái mới (qua polling ngắn 2 giây hoặc SSE) và bật nút in hóa đơn.
- ❌ **Không xử lý:** Không tự động hoàn tiền ngược qua API ngân hàng (Refund API) và không xử lý chia thanh toán nhiều thẻ/nhiều tài khoản ngân hàng cho cùng một hóa đơn.

### 2. Dịch vụ Gửi Email OTP Khôi phục Mật khẩu (Spring Mail SMTP / MailHog Docker)
1. Người dùng đã có `email` trên hồ sơ nhân sự chọn nhận OTP tại màn hình **Quên mật khẩu** (`POST /api/auth/password-otp/send`).
2. Backend sinh mã số 6 ký tự ngẫu nhiên (`SecureRandom`), lưu bản băm BCrypt của mã vào bảng `password_otps` với hạn 5 phút và đẩy email qua cấu hình SMTP (mặc định trỏ vào container **MailHog** trong `compose.yaml` để xem hộp thư web ngay tại `localhost:8025` khi demo không cần tài khoản Gmail thật, hoặc điền SMTP thật qua biến môi trường).
3. Người dùng nhập OTP + mật khẩu mới tại `POST /api/auth/password-otp/verify`; backend kiểm tra hạn và số lần thử trước khi đổi mật khẩu và tăng `accounts.version`.
- ❌ **Không xử lý:** Không gửi tin nhắn SMS/Zalo ZNS và không xây dựng hàng đợi gửi lại email phức tạp (chỉ cho phép bấm gửi lại sau 60 giây).

### 3. Luồng AI Tự động Bắt Ảnh Chứng từ & Dự báo Kho Nội bộ (`WatchService` + `Qwen2.5-VL` + `SSE`)
1. **Tự động thu nhận ảnh phát sinh:** Ngay khi máy scan kho hoặc điện thoại đồng bộ lưu tệp ảnh mới vào thư mục `incoming-receipts/` (hoặc gọi vào webhook nhận hàng), `ReceiptFolderWatcher` của Spring Boot đợi tệp ghi xong hoàn chỉnh, băm SHA-256 chống trùng lặp và đưa vào hàng đợi xử lý bất đồng bộ (`@Async`).
2. **Đọc ảnh và phân tích chéo:** Backend gửi ảnh sang `Qwen2.5-VL` tại `http://localhost:11434` để trích xuất JSON danh sách mặt hàng, đối chiếu mờ (`Fuzzy Match`) với bảng `skus`, kiểm tra sai số cộng tiền trên hóa đơn giấy và so sánh biến động giá; đồng thời chạy thuật toán dự báo chuỗi thời gian trên `invoice_lines` cho tính năng điều chuyển kho.
3. **Đẩy kết quả tức thì lên màn hình Quản lý:** Khi phân tích xong, Spring Boot lưu bản ghi Phiếu nhập nháp và phát sự kiện qua kênh `GET /api/management/events` (SSE) để trình duyệt của Quản lý tự hiển thị thông báo kèm kết quả phân tích mà không cần tải lại trang hay bấm upload; nếu máy không bật `Ollama`, hệ thống tự chuyển sang `PaddleOCR`/`Tesseract` + bộ phân tích Java thuần.
- ❌ **Không xử lý:** Không dùng thư viện lách luật gửi tin nhắn ngầm (cookie scraping) vào trang web `chatgpt.com`/`gemini.google.com` và không đọc các tệp video/âm thanh.

---

## ⑥ Non-Functional Requirements

- **Performance:** Tải trang lần đầu `< 1.5s` trên mạng nội bộ; phản hồi API quét mã SKU tại quầy `< 150ms` để theo kịp tốc độ bóp cò súng quét mã vạch liên tục; các API danh sách và báo cáo `< 500ms`.
- **Security:** Mật khẩu băm BCrypt (độ dài 12-72 ký tự ASCII); tham số hóa toàn bộ truy vấn qua JPA/Hibernate chống SQL Injection; JWT chỉ giữ trong RAM trình duyệt kèm kiểm tra thu hồi và `accountVersion` trên CSDL; phân quyền chặt theo tiền tố `/api/pos/**`, `/api/management/**`, `/api/admin/**`; xác thực chữ ký HMAC cho mọi callback thanh toán.
- **Responsive:** Tối ưu chính cho Desktop và màn hình cảm ứng quầy thu ngân (`1024px - 1920px`), đồng thời hiển thị gọn gàng không vỡ bảng trên Tablet/Mobile (`>= 360px`).
- **Concurrency:** Hỗ trợ ổn định 20-50 quầy thu ngân và nhân viên kho thao tác đồng thời; xử lý an toàn trường hợp 2 quầy cùng chốt hóa đơn cho 1 đơn vị tồn kho cuối cùng (chỉ 1 giao dịch thành công, giao dịch còn lại nhận HTTP `409 Conflict` kèm số tồn mới nhất).
- **Uptime:** Hoạt động ổn định liên tục suốt các ca bán hàng trong ngày khi chạy qua Launcher hoặc Docker Compose; có dữ liệu mẫu khởi tạo sẵn (Seed Data) để chạy thử ngay sau khi bật máy chủ.

---

## ⑦ Edge Cases & Error States

| Tình huống | Hành vi mong muốn |
| :--- | :--- |
| **User nhập sai form** | Hiển thị lỗi tiếng Việt cụ thể ngay dưới biểu mẫu (ví dụ: tên tài khoản sai định dạng 3-64 ký tự, mật khẩu dưới 12 ký tự, tiền mặt khách đưa nhỏ hơn tổng hóa đơn); giữ nguyên dữ liệu hợp lệ người dùng vừa gõ, không xóa trắng form. |
| **Mất mạng giữa chừng** | Hiển thị thông báo không kết nối được máy chủ; khóa nút gửi lặp (`busy = true`) khi request đang chạy; giữ nguyên toàn bộ giỏ hàng hiện tại trên màn hình POS để thu ngân bấm thử lại ngay khi mạng có lại, không tự động gửi lặp lệnh thanh toán. |
| **Ảnh phát sinh quá lớn, bị mờ hoặc không phải hóa đơn** | Nếu tệp trong `incoming-receipts/` vượt `5MB`, sai định dạng ảnh hoặc AI không nhận diện được dòng hàng hóa nào: chuyển tệp sang thư mục `failed-receipts/` và gửi cảnh báo rõ tên tệp lỗi lên màn hình Quản lý thay vì treo tiến trình ngầm. |
| **Copy trùng 1 ảnh hóa đơn 2 lần vào thư mục** | Backend đối chiếu mã băm `SHA-256` của tệp ảnh với các phiếu đã xử lý; nếu trùng khớp thì bỏ qua tạo phiếu lặp và báo cho Quản lý biết chứng từ này đã được phân tích trước đó. |
| **Quầy vắng khách lâu / Session hết hạn** | Phiên làm việc tự làm mới ngầm suốt ca (tối đa 12 tiếng). Nếu cửa hàng đặt chế độ `Tắt tự khóa trong ca`: quầy luôn sẵn sàng quét hàng ngay dù 30-60 phút mới có khách. Nếu cửa hàng đặt `30 phút` hoặc `60 phút`: màn hình hiện lớp khóa chờ (giữ nguyên giỏ hàng) để mở lại nhanh bằng PIN 4 số hoặc mật khẩu. Chỉ khi quá 12 tiếng liên tục mới yêu cầu đăng nhập lại từ đầu. |
| **Dịch vụ bên ngoài / Mô hình AI không bật** | Nếu `Ollama` chưa bật trên máy: backend tự động chuyển sang `Tesseract`/`PaddleOCR` + thuật toán dự báo thống kê bằng Java thuần mà không báo lỗi làm gián đoạn người dùng. Nếu cổng QR Sandbox lỗi (> 5s): giữ đơn `DRAFT` để thử lại hoặc chuyển sang thu **Tiền mặt**. Nếu SMTP chưa cấu hình: hướng dẫn gửi yêu cầu để Quản lý/Admin duyệt nội bộ. |
| **Hai quầy bán trùng món hàng cuối cùng (Race Condition)** | Hibernate phát hiện lệch `@Version` hoặc vi phạm `quantity >= 0`; backend rollback toàn bộ hóa đơn, trả HTTP `409 Conflict` chỉ rõ tên SKU bị thiếu và số lượng thực còn trên kệ để thu ngân điều chỉnh giỏ hàng. |
| **Quét mã vạch không tồn tại hoặc ngừng bán** | Phát âm báo nhẹ / hiển thị cảnh báo đỏ rõ ràng mã vừa quét không có trong danh mục (hoặc đã ngừng kinh doanh), tự bôi đen ô quét mã để thu ngân quét món tiếp theo ngay mà không cần dùng chuột xóa. |
| **Webhook thanh toán gọi trùng nhiều lần** | Bảng `payment_attempts` kiểm tra trạng thái đã xử lý theo `merchant_order_ref`; lần gọi thứ 2 trở đi trả ngay HTTP `200 OK` nhưng không trừ tồn kho lần hai và không tạo hóa đơn trùng. |
| **Tài khoản bị khóa khi đang mở phiên** | Ngay ở thao tác bấm nút tiếp theo trên quầy, bộ lọc JWT đối chiếu `accounts.enabled = false` hoặc lệch `version`, trả HTTP `401` và đưa người dùng ra màn hình Đăng nhập ngay lập tức. |

---

## ⑧ Success Metrics

- **Tuần 1 (Hoàn thiện Nền tảng, Tài khoản & Danh mục Kho):**
  - Chạy xanh 100% bộ kiểm thử tự động (`mvn test` và `npm run build`) bao gồm migration Flyway mới, phân quyền tạo tài khoản/duyệt mật khẩu giữa `MANAGER` và `ADMIN`, cùng CRUD sản phẩm/kho có dữ liệu mẫu.
- **Tháng 1 (Hoàn thiện Quầy POS, Ca trực & Thanh toán QR Sandbox):**
  - Thực hiện trọn vẹn kịch bản demo thực tế từ Mở ca -> Quét 5 mặt hàng -> Giữ đơn tạm -> Thu tiền khách khác -> Gọi lại đơn tạm -> Thanh toán QR Sandbox nhận webhook -> In hóa đơn 80mm -> Kết ca kiểm quỹ với thời gian trung bình `< 45 giây / hóa đơn` và tồn kho khớp tuyệt đối 100%.
- **Tháng 3 (Hoàn thiện Chuyên nghiệp: Hội viên, AI Tự động Hóa Kho & Bảo vệ Đồ án):**
  - Hoàn tất toàn bộ các tính năng nhóm `MUST` và `SHOULD` (Tích điểm hội viên, VAT, Dashboard doanh thu, Audit Log, Dự báo điều chuyển kho và Tự động phát hiện + phân tích ảnh phiếu giao hàng qua `WatchService` + `Qwen2.5-VL` + `SSE`), vượt qua bài kiểm thử xung đột 2 luồng mua hàng đồng thời và bài kiểm thử rút mạng offline.

---

## ⑨ Constraints & Assumptions

### Giới hạn (Constraints)
- **Budget:** `0 VNĐ` chi phí hạ tầng và dịch vụ bên thứ 3 (chỉ sử dụng phần mềm mã nguồn mở, cổng thanh toán chế độ Sandbox miễn phí, MailHog nội bộ và mô hình `Qwen2.5-VL` trên `Ollama` / `Tesseract` không tốn phí API Key).
- **Timeline:** Triển khai cuốn chiếu theo từng phân hệ để luôn có bản chạy ổn định phục vụ kiểm tra tiến độ và bảo vệ đồ án.
- **Team size:** Phát triển tập trung quy mô nhỏ (1 lập trình viên chính kết hợp trợ lý AI pair-programming).
- **Tech constraints:**
  - Tuân thủ nghiêm ngặt ngăn xếp công nghệ đã quy định: Vue 3 + Vite, Java 17+ Spring Boot REST, Spring Security JWT, Spring Data JPA/Hibernate, PostgreSQL 17 và Flyway.
  - Không chỉnh sửa tệp migration gốc [V1__supermarket.sql](file:///home/antigravity/trungbui551/web_java/code/backend/src/main/resources/db/migration/V1__supermarket.sql); mọi bảng và cột mở rộng phải viết trong `V2__...sql` trở đi và khớp 100% với thực thể JPA (`ddl-auto=validate`).
  - Thống nhất ngôn ngữ thiết kế giao diện **Phong cách A** với bộ nhận diện thương hiệu **Market Chain** (Xanh `#0059FD` và Navy `#091E3A`).

### Giả định (Assumptions)
- Thiết bị quầy thu ngân chạy trình duyệt hiện đại (Chrome/Edge) trong cùng mạng nội bộ với máy chủ Spring Boot và có kết nối máy in hóa đơn qua hộp thoại in tiêu chuẩn của hệ điều hành.
- Súng quét mã vạch tại siêu thị hoạt động ở chế độ giả lập bàn phím (HID Keyboard Wedge): tự gõ dãy số mã SKU và gửi ký tự `Enter` ở cuối.
- Mỗi mã vạch sản phẩm trên kệ tương ứng duy nhất với một bản ghi `skus.code`; giá lưu trong CSDL là VNĐ nguyên dương hoặc tối đa 2 chữ số thập phân.

---

## Changelog

| Ngày | Thay đổi | Người cập nhật |
| :--- | :--- | :--- |
| 05/12/2026 | v1 - Bản đặc tả chi tiết đầu tiên tổng hợp từ 11 sơ đồ Use Case, lược đồ `V1__supermarket.sql`, giao diện mẫu Phong cách A (`Market Chain`) và các lựa chọn nghiệp vụ thực tế của chủ dự án | Antigravity & Chủ dự án |
| 05/12/2026 | v1.1 - Cập nhật cơ chế phiên ca trực liên tục 12 tiếng kết hợp cấu hình thời gian chờ tự khóa màn hình (`30 phút` / `60 phút` / `Tắt tự khóa trong ca`) theo từng cửa hàng để giải quyết bài toán quầy vắng khách | Antigravity & Chủ dự án |
| 05/12/2026 | v1.2 - Bổ sung Feature 12 (Trợ lý AI dự báo đứt hàng & đề xuất điều chuyển kho) và Feature 13 (OCR ảnh phiếu giao hàng tạo phiếu nhập kho) tích hợp 100% khép kín ngay trong web | Antigravity & Chủ dự án |
| 05/12/2026 | v1.3 - Nâng cấp Feature 13 thành cơ chế không chạm (`Zero-Touch Receipt Ingestion`): dùng `Java WatchService` tự bắt ảnh mới phát sinh tại thư mục kho, phân tích bằng `Qwen2.5-VL` nội bộ và đẩy thông báo thời gian thực (`SSE`) kèm phiếu nhập nháp lên màn hình Quản lý | Antigravity & Chủ dự án |
