# Bộ sơ đồ phân tích & thiết kế Supermarket

Lập ngày **07/12/2026**, đối chiếu mã nguồn đang có trong dự án, các controller/service/repository, Vue và Flyway **V1–V5**. Nội dung sơ đồ dùng tiếng Việt; tên lớp, bảng và API giữ đúng định danh trong code.

**52 tệp `.drawio`, 86 trang sơ đồ**, có **86 SVG và 86 PNG** để xem nhanh hoặc đưa vào báo cáo. Toàn bộ 44 endpoint REST được đối chiếu trong [api-coverage.csv](api-coverage.csv).

Mở [mục lục trực quan](index.html) để chọn sơ đồ theo loại và nhóm chức năng.

## Cấu trúc thư mục

| Thư mục | Nội dung | Tệp draw.io | Trang |
| --- | --- | ---: | ---: |
| [01-bieu-do-hoat-dong-tong-quat](01-bieu-do-hoat-dong-tong-quat/) | Luồng tổng thể hệ thống và lựa chọn tác vụ từng nhóm | 10 | 10 |
| [02-bieu-do-hoat-dong-chi-tiet](02-bieu-do-hoat-dong-chi-tiet/) | 35 quy trình, phân làn, điều kiện, nhánh thay thế và lỗi | 9 | 35 |
| [03-bieu-do-mien](03-bieu-do-mien/) | Khái niệm nghiệp vụ, thuộc tính và lực lượng quan hệ | 10 | 10 |
| [04-thiet-ke-co-so-du-lieu](04-thiet-ke-co-so-du-lieu/) | 16 bảng, 17 FK, kiểu dữ liệu, NULL, PK/UQ và ràng buộc | 10 | 10 |
| [05-bieu-do-lop](05-bieu-do-lop/) | Controller, service, repository, entity, DTO, enum và frontend | 13 | 21 |

Mỗi nhóm chức năng có cùng tên tệp ở cả năm thư mục:

1. `01-xac-thuc`: đăng nhập, JWT/phân quyền, đăng xuất và hết hạn.
2. `02-tai-khoan-mat-khau`: tài khoản, khoá/mở khoá, đổi mật khẩu, gửi/duyệt/từ chối yêu cầu cấp lại.
3. `03-danh-muc-san-pham`: danh mục, sản phẩm, trạng thái kinh doanh, SKU và giá.
4. `04-kho-nhap-hang`: kho, nhà cung cấp, tồn/cảnh báo và phiếu nhập.
5. `05-ban-hang-pos`: tra cứu/quét mã, giỏ hàng, thông tin khách và lập nháp.
6. `06-hoa-don-thanh-toan`: tiền mặt, VietQR, huỷ, khôi phục, lịch sử và in.
7. `07-bao-cao-du-bao`: KPI, doanh thu theo ngày, top hàng, WMA và mua kèm.
8. `08-tro-ly-ai`: trạng thái AI, nhận diện ảnh, chat Gemini và dự phòng LOCAL.
9. `09-cau-hinh-khoi-tao`: launcher Windows, cấu hình DB, bootstrap, reset admin và tìm mật khẩu DB đã lưu.

Tệp `00-*` bổ sung góc nhìn toàn hệ thống, các thực thể JPA, enum, frontend và xử lý lỗi chung.

## Mở và chỉnh sửa bằng draw.io

1. Mở draw.io Desktop hoặc diagrams.net.
2. Chọn **File → Open from → Device**, rồi chọn tệp `.drawio`.
3. Với tệp nhiều trang, chuyển trang bằng các tab phía dưới. Ví dụ `01-xac-thuc.drawio` trong thư mục chi tiết có ba trang.
4. Nếu đang có một bản vẽ và muốn nhập thêm, chọn **File → Import from → Device**.
5. Dùng zoom để xem bản toàn hệ thống; bản theo module có ít quan hệ hơn và phù hợp đưa vào báo cáo.

Các bản vẽ dùng ô và đường nối **native của draw.io**, không nhúng ảnh raster làm nội dung sơ đồ: General rounded rectangle/rhombus/ellipse/note, UML activity initial/final, swimlane, lớp chia ngăn, association, dependency và nhãn lực lượng. Có thể sửa chữ, đổi kích thước, di chuyển từng ô, đổi hướng đường nối và thêm trang.

SVG giữ vector, phù hợp phóng to/in. PNG là bản xem nhanh được render từ cùng bố cục SVG; không chứa dữ liệu chỉnh sửa của draw.io. Muốn xuất lại theo giao diện draw.io, dùng **File → Export as → SVG/PNG**.

## Quy ước và phạm vi chính xác

- **Hoạt động tổng quát:** nhánh từ hình thoi là lựa chọn tác vụ, không phải fork chạy song song. Sau tác vụ, người dùng có thể chọn tiếp hoặc kết thúc.
- **Hoạt động chi tiết:** màu xanh là xử lý; hình thoi vàng là điều kiện; nhánh đỏ là lỗi hoặc kết quả thay thế được ghi rõ. LOCAL của AI là nhánh thành công dự phòng và hội tụ về cùng phản hồi.
- **Miền:** tên nghiệp vụ + tên entity, không đưa controller/repository vào miền. Vai trò là enum `Role`, không tạo ba lớp con ADMIN/MANAGER/STAFF. Mỗi hoá đơn/phiếu nhập hợp lệ có ít nhất một dòng theo dịch vụ.
- **CSDL:** `PK` = khoá chính; `FK` = khoá ngoại; `NN` = NOT NULL; `UQ` = UNIQUE. Lực lượng của sơ đồ vật lý phản ánh ràng buộc FK/UNIQUE, không giả định DB tự bảo đảm một header có ít nhất một dòng. `revoked_tokens` không có FK tới tài khoản.
- **Lớp:** các public operation được trích từ lớp Java tương ứng; phương thức trong record lồng không gán nhầm cho lớp ngoài. Các query riêng của repository được liệt kê, còn CRUD kế thừa từ `JpaRepository` ghi trong chú thích. Sơ đồ theo module không vẽ lại mọi phụ thuộc bên ngoài module; các thuộc tính phụ thuộc vẫn được giữ.
- Giỏ hàng, JWT phía client, summary, forecast, top products, prompt/ảnh và lịch sử AI chat **không có bảng lưu riêng** trong phiên bản hiện tại.
- POS và dự báo dùng **kho được tạo đầu tiên**; không có chuyển kho. Tạo nháp không trừ/giữ chỗ kho. Thu tiền thành công mới commit đồng thời kho + payment + invoice.
- VietQR chỉ tạo ảnh và yêu cầu thu ngân kiểm tra tiền đã vào tài khoản; không có webhook/đối soát tự động. Không mô tả hoàn tiền, email/SMS reset, đăng ký công khai hoặc chức năng chưa triển khai.
- `APP_ADMIN_PASSWORD` không ghi đè mật khẩu một tài khoản đã tồn tại khi khởi động thường. Reset là thao tác riêng, bảo toàn `enabled` và không nâng STAFF/MANAGER lên ADMIN.
- Các sơ đồ mô tả trạng thái mã nguồn đang có, không phải cam kết rằng mọi luồng đã được triển khai trên một máy chủ đang chạy.

## Đối chiếu nguồn và tái tạo

- [manifest.json](manifest.json): tệp, trang, kích thước và đường dẫn nguồn cho từng sơ đồ.
- [coverage.json](coverage.json): 35 quy trình chi tiết và mã trang.
- [api-coverage.csv](api-coverage.csv): đủ 44 route REST và trang hoạt động liên quan.
- [data-dictionary.json](04-thiet-ke-co-so-du-lieu/data-dictionary.json): định nghĩa đầy đủ các cột/FK từ V1–V5, gồm CHECK và DEFAULT.

Từ thư mục gốc dự án:

```powershell
python scripts/generate-diagrams.py
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/render-diagram-previews.ps1 -All
```

Python chỉ dùng standard library; render PNG dùng `System.Drawing` sẵn có trên Windows. Bộ tạo chỉ đọc mã nguồn/migration; không đọc `.env`, mật khẩu, API key, log đăng nhập hoặc kết nối vào CSDL.

## Kiểm tra đã thực hiện

- Parse lại toàn bộ 52 tệp draw.io và 86 SVG; kiểm tra ID, parent, source/target, geometry và khung trang.
- Đối chiếu 16 bảng/17 FK với migrations; mọi entity JPA có bảng tương ứng.
- Đối chiếu đủ 44 endpoint của bảy controller với trang hoạt động; không có route bị bỏ qua.
- Có liên kết nguồn cho toàn bộ tệp Java nghiệp vụ trong `backend/src/main/java`.
- Nhập tệp xác thực ba trang vào diagrams.net thành công; app nhận các ô/đường nối có thể chỉnh sửa. Kiểm tra trực quan hoạt động đăng nhập, tổng quát hệ thống, mô hình miền, CSDL, lớp thanh toán và hai nhánh AI.
- Bản vẽ CSDL/lớp được kiểm tra qua XML và preview cùng bố cục; không khẳng định đã mở thủ công từng trang bằng draw.io.
