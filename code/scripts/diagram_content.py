"""Vietnamese diagram scenarios, traced to the implemented Supermarket code."""

MODULES = {
    '01-xac-thuc': ('Xác thực & phiên đăng nhập', ['employees','accounts','revoked_tokens'], ['AuthController','AuthService','SecurityConfig','AuthRateLimitFilter'], ['AccountRepository','RevokedTokenRepository']),
    '02-tai-khoan-mat-khau': ('Tài khoản & mật khẩu', ['employees','accounts','password_requests'], ['AccountController','AccountService'], ['AccountRepository','EmployeeRepository','PasswordRequestRepository']),
    '03-danh-muc-san-pham': ('Danh mục, sản phẩm & SKU', ['categories','products','skus','inventory','warehouses'], ['CatalogController','CatalogService','CatalogViews'], ['CategoryRepository','ProductRepository','SkuRepository','InventoryRepository','SupplierRepository']),
    '04-kho-nhap-hang': ('Kho, nhà cung cấp & nhập hàng', ['suppliers','warehouses','employees','import_receipts','import_lines','skus','inventory','products'], ['StockController','StockService','InventoryService'], ['WarehouseRepository','SupplierRepository','ImportReceiptRepository','ImportLineRepository','InventoryRepository','SkuRepository','AccountRepository']),
    '05-ban-hang-pos': ('Bán hàng tại quầy (POS)', ['categories','products','skus','inventory','warehouses','invoices','invoice_lines','employees','customers'], ['CatalogController','CatalogService','PosController','PosService','ReportController','ReportService'], ['SkuRepository','InventoryRepository','InvoiceRepository','InvoiceLineRepository','CustomerRepository','AccountRepository']),
    '06-hoa-don-thanh-toan': ('Hoá đơn & thanh toán', ['invoices','invoice_lines','payments','inventory','skus','products','employees','customers','warehouses'], ['PosController','PosService','InventoryService','StockService'], ['InvoiceRepository','InvoiceLineRepository','PaymentRepository','InventoryRepository','AccountRepository']),
    '07-bao-cao-du-bao': ('Báo cáo, dự báo & gợi ý mua kèm', ['invoices','invoice_lines','skus','products','inventory','warehouses'], ['ReportController','ReportService','StockService'], ['InvoiceRepository','InvoiceLineRepository','SkuRepository','InventoryRepository']),
    '08-tro-ly-ai': ('Nhận diện ảnh & trợ lý phân tích AI', ['products','skus','categories','invoices','invoice_lines','inventory','warehouses'], ['AiController','AiService','GeminiClient','CatalogService','ReportService'], []),
    '09-cau-hinh-khoi-tao': ('Cấu hình, khởi tạo & vận hành cục bộ', ['employees','accounts','categories','products','skus','warehouses','inventory','invoices','invoice_lines','payments','suppliers'], ['SupermarketApplication','BootstrapAccount','DemoCatalogBootstrap','SecurityConfig'], ['AccountRepository','EmployeeRepository']),
}

# Each step: (responsible partition, activity). Decisions add a third item:
# the actual rejection/alternative outcome, which terminates that branch.
# Partitions: 0 user / Vue or launcher, 1 Spring Boot, 2 persistence/integration.
FLOWS = []
def flow(module, code, title, endpoint, steps, note=''):
    FLOWS.append(dict(module=module, code=code, title=title, endpoint=endpoint, steps=steps, note=note))

flow('01-xac-thuc','AUTH-01','Đăng nhập','POST /api/auth/login',[
    (0,'Nhập tên tài khoản và mật khẩu; gửi yêu cầu'),
    (1,'Còn lượt đăng nhập theo IP?','HTTP 429 + Retry-After; chờ hết cửa sổ 60 giây'),
    (1,'Tên tài khoản / mật khẩu đúng định dạng?','HTTP 400; kiểm tra dữ liệu nhập'),
    (2,'Tìm Account cùng Employee; đối chiếu BCrypt'),
    (1,'Tồn tại, đang hoạt động và đúng mật khẩu?','HTTP 401; dùng cùng thông báo cho sai mật khẩu / tài khoản khoá'),
    (1,'Ký JWT HS256: sub, roles, jti, accountVersion; hạn 900 giây'),
    (0,'Lưu JWT trong bộ nhớ Pinia; bật bộ đếm hết hạn'),
    (0,'Mở POS; hiển thị chức năng theo vai trò'),
], 'JWT không lưu trong localStorage/cookie; tải lại trang cần đăng nhập lại.')

flow('01-xac-thuc','AUTH-02','Kiểm tra phiên & phân quyền','GET /api/auth/me; mọi API được bảo vệ',[
    (0,'Gửi Authorization: Bearer JWT'),
    (1,'Chữ ký, issuer và thời gian JWT hợp lệ?','HTTP 401; xoá phiên hiện tại nếu phản hồi thuộc cùng token'),
    (2,'Đọc Account và kiểm tra jti trong revoked_tokens'),
    (1,'Tài khoản bật, version/roles khớp và token chưa thu hồi?','HTTP 401; yêu cầu đăng nhập lại'),
    (1,'Vai trò được truy cập endpoint?','HTTP 403; từ chối chức năng ngoài quyền'),
    (1,'Thực hiện nghiệp vụ / trả thông tin người dùng'),
    (0,'Hiển thị kết quả theo quyền STAFF / MANAGER / ADMIN'),
], 'POS: cả 3 vai trò. Management: MANAGER hoặc ADMIN. /api/admin là vùng dự phòng, chưa có module nghiệp vụ.')

flow('01-xac-thuc','AUTH-03','Đăng xuất & hết hạn phiên','POST /api/auth/logout',[
    (0,'Bấm Đăng xuất; gửi JWT hiện tại'),
    (1,'JWT còn hợp lệ?','HTTP 401 cũng cho phép client xoá phiên cục bộ'),
    (2,'Ghi jti và expires_at vào revoked_tokens'),
    (1,'Trả HTTP 204'),
    (0,'Xoá token, user và timer; hiển thị đăng nhập'),
    (1,'Tác vụ mỗi giờ dọn các token thu hồi đã hết hạn'),
], 'Đường thay thế: timer 900 giây của frontend tự xoá phiên. Logout lỗi kết nối/5xx giữ phiên để thử lại.')

flow('02-tai-khoan-mat-khau','ACC-01','Xem & tạo tài khoản','GET/POST /api/management/accounts',[
    (0,'Quản lý/Admin mở danh sách; nhập thông tin tài khoản mới'),
    (1,'Vai trò đích nằm trong quyền quản lý?','HTTP 403; MANAGER chỉ quản lý STAFF'),
    (2,'Kiểm tra trùng accountName và employeeCode'),
    (1,'Thông tin chưa trùng và mật khẩu 12–72 ASCII?','HTTP 400 hoặc 409; giữ biểu mẫu để sửa'),
    (1,'BCrypt mật khẩu; tạo Employee và Account trong giao dịch'),
    (2,'Lưu Employee rồi Account; không trả passwordHash'),
    (0,'Xoá dữ liệu nhạy cảm khỏi form; tải lại danh sách'),
], 'ADMIN tạo STAFF/MANAGER/ADMIN; danh sách MANAGER gồm STAFF và chính mình.')

flow('02-tai-khoan-mat-khau','ACC-02','Khoá / mở khoá tài khoản','PUT /api/management/accounts/{id}/enabled',[
    (0,'Chọn tài khoản và thao tác Khoá / Mở khoá'),
    (1,'enabled được gửi và tài khoản đích tồn tại?','HTTP 400/404; không thay đổi trạng thái'),
    (1,'Không tự khoá và có quyền với vai trò đích?','HTTP 400/403; từ chối thao tác'),
    (2,'Cập nhật enabled; @Version tăng khi dữ liệu thay đổi'),
    (1,'Các JWT có version cũ bị từ chối ở yêu cầu sau'),
    (0,'Làm mới trạng thái tài khoản'),
])

flow('02-tai-khoan-mat-khau','ACC-03','Tự đổi mật khẩu','POST /api/auth/change-password',[
    (0,'Nhập mật khẩu hiện tại, mới và xác nhận'),
    (1,'Mật khẩu hiện tại đúng BCrypt?','HTTP 400; mật khẩu hiện tại không đúng'),
    (1,'Mật khẩu mới khớp xác nhận, khác cũ, 12–72 ASCII?','HTTP 400; hiển thị lý do để sửa'),
    (2,'Lưu BCrypt mới; Account.version tăng'),
    (1,'Trả HTTP 204; JWT cũ bị vô hiệu'),
    (0,'Xoá phiên; yêu cầu đăng nhập bằng mật khẩu mới'),
])

flow('02-tai-khoan-mat-khau','ACC-04','Gửi yêu cầu quên mật khẩu','POST /api/auth/password-requests',[
    (0,'Nhập tài khoản, họ tên, mã nhân viên và lý do'),
    (1,'Còn lượt yêu cầu và đúng định dạng?','HTTP 429/400; chờ hoặc sửa dữ liệu'),
    (2,'Tìm tài khoản; so họ tên / mã NV không phân biệt hoa thường'),
    (1,'Thông tin khớp và chưa có PENDING?','Không tạo mới; vẫn trả thông báo chung HTTP 202'),
    (2,'Lưu PasswordRequest PENDING; không đổi mật khẩu'),
    (0,'Nhận thông báo chung; liên hệ Quản lý/Admin nhận kết quả'),
], 'Không tiết lộ tài khoản có tồn tại. Không gửi email/SMS hoặc tự sinh link đặt lại.')

flow('02-tai-khoan-mat-khau','ACC-05','Duyệt yêu cầu cấp lại mật khẩu','GET /api/management/password-requests; POST /{id}/approve',[
    (0,'Quản lý/Admin xem yêu cầu trong phạm vi quyền'),
    (2,'Đọc yêu cầu, tài khoản đích và người xử lý'),
    (1,'Đúng quyền và yêu cầu còn PENDING?','HTTP 403/409; không xử lý lại'),
    (0,'Chọn Duyệt và nhập mật khẩu mới'),
    (1,'Mật khẩu mới 12–72 ASCII hợp lệ?','HTTP 400; yêu cầu vẫn PENDING'),
    (2,'Đổi BCrypt; version của tài khoản tăng'),
    (2,'Lưu APPROVED, handledBy, handledAt; kiểm tra version yêu cầu'),
    (0,'Làm mới danh sách; thông báo kết quả'),
], 'Hai người xử lý đồng thời: optimistic lock trả 409 cho giao dịch thua.')

flow('02-tai-khoan-mat-khau','ACC-06','Từ chối yêu cầu cấp lại mật khẩu','POST /api/management/password-requests/{id}/reject',[
    (0,'Quản lý/Admin chọn Từ chối yêu cầu'),
    (2,'Đọc yêu cầu cùng tài khoản đích'),
    (1,'Có quyền xử lý và trạng thái còn PENDING?','HTTP 403/409; không thay đổi yêu cầu'),
    (2,'Giữ mật khẩu; lưu REJECTED, handledBy và handledAt'),
    (1,'Không xung đột version yêu cầu?','HTTP 409; rollback và làm mới dữ liệu'),
    (0,'Hiển thị đã từ chối; tải lại danh sách'),
])

flow('03-danh-muc-san-pham','CAT-01','Xem / thêm / sửa / xoá danh mục','GET /api/pos/categories; POST/PUT/DELETE /api/management/categories[/{id}]',[
    (0,'Xem danh mục; chọn thêm, đổi tên hoặc xoá'),
    (1,'Đối với ghi: MANAGER/ADMIN và tên hợp lệ?','HTTP 403/400; không ghi dữ liệu'),
    (2,'Kiểm tra tồn tại và trùng tên không phân biệt hoa thường'),
    (1,'Tên chưa trùng; nếu xoá không bị FK sản phẩm chặn?','HTTP 409; danh mục trùng hoặc đang được sử dụng'),
    (2,'Lưu tên hoặc xoá danh mục; flush ràng buộc'),
    (0,'Tải lại danh mục và bảng hàng hoá'),
], 'UI chỉ bật xoá danh mục không có sản phẩm tham chiếu.')

flow('03-danh-muc-san-pham','CAT-02','Tạo sản phẩm và SKU đầu tiên','POST /api/management/products',[
    (0,'Nhập sản phẩm, danh mục, mã SKU, quy cách, đơn vị và giá'),
    (1,'Tên / độ dài / SKU / giá nguyên VNĐ hợp lệ?','HTTP 400; đánh dấu dữ liệu cần sửa'),
    (2,'Tìm danh mục; kiểm tra mã SKU duy nhất'),
    (1,'Danh mục hợp lệ và SKU chưa tồn tại?','HTTP 400/409; rollback toàn bộ'),
    (2,'Lưu Product và từng Sku trong cùng giao dịch'),
    (2,'Bảo đảm Inventory tồn 0 ở kho bán hàng đầu tiên'),
    (0,'Nhận 204; làm mới bảng giá và tồn kho'),
], 'API hỗ trợ nhiều SKU mỗi sản phẩm; UI tạo ban đầu một SKU rồi có thể thêm tiếp.')

flow('03-danh-muc-san-pham','CAT-03','Sửa sản phẩm / ngừng kinh doanh','PUT /api/management/products/{id}',[
    (0,'Chọn Sửa sản phẩm; sửa tên, mô tả, danh mục, active'),
    (1,'Product tồn tại và dữ liệu hợp lệ?','HTTP 404/400; không thay đổi sản phẩm'),
    (2,'Cập nhật Product và tham chiếu Category'),
    (1,'Nếu active=false: loại khỏi tra cứu POS và tập SKU đang bán'),
    (0,'Nhận 204; làm mới danh sách và trạng thái'),
], 'Không xoá lịch sử bán. Hoá đơn giữ ảnh chụp tên/mã/đơn vị và giá; thanh toán nháp kiểm tra lại active.')

flow('03-danh-muc-san-pham','CAT-04','Thêm / sửa SKU và giá bán','POST /api/management/products/{id}/skus; PUT /api/management/skus/{id}',[
    (0,'Mở + SKU hoặc Sửa giá; nhập thông tin SKU'),
    (1,'Mã 3–64 ký tự, đơn vị/quy cách/giá hợp lệ?','HTTP 400; giữ dữ liệu form'),
    (2,'Tìm Product/Sku; kiểm tra mã duy nhất'),
    (1,'Bản ghi tồn tại và mã chưa bị dùng?','HTTP 404/409; không ghi thay đổi'),
    (2,'Lưu Sku; nếu thêm mới tạo tồn 0 tại kho chính'),
    (0,'Đóng form và làm mới bảng giá'),
], 'Giá bán hiện tại không sửa lại đơn giá hoặc mô tả đã chụp trong invoice_lines.')

flow('04-kho-nhap-hang','STK-01','Xem tồn kho & đặt ngưỡng cảnh báo','GET /api/management/inventory[/low-stock]; PUT /inventory/{id}/min-quantity',[
    (0,'Mở kho; xem tồn theo từng cặp kho–SKU'),
    (2,'Đọc Inventory cùng kho, SKU, sản phẩm, danh mục'),
    (1,'Đánh dấu thấp khi quantity <= minQuantity'),
    (0,'Nhập ngưỡng tối thiểu và bấm Lưu'),
    (1,'ID tồn tại và ngưỡng nguyên 0–1.000.000?','HTTP 404/400; giữ ngưỡng cũ'),
    (2,'Cập nhật minQuantity; bảo vệ bằng version tồn kho'),
    (0,'Làm mới cảnh báo và dự báo nhập hàng'),
])

flow('04-kho-nhap-hang','STK-02','Quản lý nhà cung cấp','GET/POST /api/management/suppliers; PUT /suppliers/{id}',[
    (0,'Xem / thêm / chọn sửa nhà cung cấp'),
    (0,'Nhập tên, số điện thoại và địa chỉ'),
    (1,'Tên bắt buộc và độ dài trường hợp lệ?','HTTP 400; sửa thông tin'),
    (2,'Thêm Supplier hoặc tìm và cập nhật Supplier hiện có'),
    (1,'Nếu cập nhật: bản ghi tồn tại?','HTTP 404; không tạo ngầm bản ghi mới'),
    (0,'Làm mới nhà cung cấp; chọn trên phiếu nhập'),
])

flow('04-kho-nhap-hang','STK-03','Tạo kho & chọn kho nhận hàng','GET/POST /api/management/warehouses',[
    (0,'Mở Thêm kho; nhập mã và tên kho'),
    (1,'Mã / tên hợp lệ và có quyền quản lý?','HTTP 400/403; không tạo kho'),
    (2,'Kiểm tra mã kho duy nhất'),
    (1,'Mã chưa tồn tại?','HTTP 409; đổi mã kho'),
    (2,'Lưu Warehouse'),
    (0,'Làm mới danh sách; chọn kho nhận hàng'),
], 'Kho có ID nhỏ nhất là kho bán POS. Không có chức năng chuyển hàng giữa các kho.')

flow('04-kho-nhap-hang','STK-04','Lập phiếu nhập & cộng tồn kho','POST /api/management/imports',[
    (0,'Chọn kho/NCC; thêm, sửa hoặc bỏ từng dòng SKU'),
    (0,'Nếu từ dự báo: nhập giá vốn thực tế; kiểm tra tổng'),
    (1,'Phiếu có dòng; số lượng/giá vốn/tổng tiền hợp lệ?','HTTP 400; không ghi phiếu hay cộng kho'),
    (2,'Tìm Account, kho, NCC và SKU liên quan'),
    (1,'Các tham chiếu đều hợp lệ?','HTTP 400/403; rollback giao dịch'),
    (2,'Lưu ImportReceipt; lặp: lưu ImportLine, tạo/đọc Inventory và cộng quantity'),
    (1,'Không tràn số và không xung đột version?','HTTP 400/409; rollback cả phiếu và tồn kho'),
    (2,'Lưu tổng và commit giao dịch'),
    (0,'Xoá giỏ nhập; tải lại tồn, dự báo và phiếu gần đây'),
], 'GET /api/management/imports trả 50 phiếu gần nhất kèm dòng chi tiết. Không giả định có idempotency key cho nhập hàng.')

flow('05-ban-hang-pos','POS-01','Quét mã / tìm hàng / lọc danh mục','GET /api/pos/skus[?q=...]; GET /skus/by-code/{code}; GET /categories',[
    (0,'Nhập/quét mã hoặc gõ tìm kiếm; chọn danh mục'),
    (0,'Tìm kiếm debounce 250 ms; bỏ phản hồi cũ'),
    (2,'Tìm SKU của sản phẩm active; đọc tồn kho bán hàng'),
    (1,'Quét mã có kết quả và sản phẩm đang kinh doanh?','HTTP 404; báo không tìm thấy / ngừng kinh doanh'),
    (1,'Trả SKU và tồn tại kho đầu tiên; tìm kiếm tối đa 50 SKU'),
    (0,'Lọc danh mục trên kết quả; chọn mặt hàng để thêm giỏ'),
], 'Không cộng tồn các kho khác vào lượng có thể bán ở POS.')

flow('05-ban-hang-pos','POS-02','Thao tác giỏ hàng & khách hàng','Frontend PosView.vue',[
    (0,'Thêm SKU từ quét mã, tìm kiếm, AI hoặc gợi ý mua kèm'),
    (0,'Giỏ chưa khoá bởi tạo/đang có hoá đơn nháp?','Bỏ thao tác thêm/sửa khi checkout đang khoá'),
    (0,'Số lượng mới <= tồn và <= 9999?','Hiển thị lỗi; giữ số lượng trước đó'),
    (0,'Gộp SKU trùng; +/- số lượng; số lượng 0 thì bỏ dòng'),
    (0,'Cập nhật tổng giỏ và gợi ý mua kèm'),
    (0,'Nhập thông tin khách tuỳ chọn; tiến hành thanh toán'),
], 'Giỏ tồn trong bộ nhớ. Tên khách chỉ được lưu thành Customer khi có số điện thoại trong API hiện tại.')

flow('05-ban-hang-pos','POS-03','Tạo hoá đơn nháp từ giỏ','POST /api/pos/invoices',[
    (0,'Khoá giỏ; gửi SKU, quantity và khách hàng, không gửi giá'),
    (1,'Dòng hợp lệ; gộp SKU không vượt 9999?','HTTP 400; mở lại giỏ để sửa'),
    (2,'Đọc SKU, giá hiện tại và tồn tại kho bán hàng'),
    (1,'Sản phẩm active, đủ tồn và tổng trong giới hạn?','HTTP 400/409; rollback hoá đơn mới'),
    (2,'Nếu có phone hợp lệ: tìm/tạo Customer; lưu Invoice DRAFT'),
    (2,'Lưu InvoiceLine: quantity, giá và snapshot mã/tên/đơn vị'),
    (1,'Tính tổng phía server; tạo nội dung CK và QR nếu cấu hình'),
    (0,'Đồng bộ giỏ theo giá server; mở bảng thanh toán'),
], 'Tạo nháp KHÔNG giữ chỗ / trừ tồn kho. Tồn được kiểm tra lại khi thanh toán.')

flow('06-hoa-don-thanh-toan','PAY-01','Thanh toán tiền mặt','POST /api/pos/invoices/{id}/pay — CASH',[
    (0,'Nhập tiền khách đưa; xem tiền thừa; xác nhận đã thu'),
    (2,'Đọc Invoice và Payment nếu đã thanh toán'),
    (1,'Hoá đơn đang DRAFT?','PAID cùng method/received: trả kết quả cũ; khác thông tin hoặc CANCELLED: 409'),
    (1,'received là số nguyên >= tổng hoá đơn?','HTTP 400; chưa đủ tiền / dữ liệu không hợp lệ'),
    (2,'Lặp từng InvoiceLine: kiểm tra active và trừ tồn kho chính'),
    (1,'Đủ hàng và không xung đột version?','HTTP 409; rollback mọi dòng kho và thanh toán'),
    (2,'Lưu Payment CASH, tiền nhận/thừa; Invoice=PAID, paidAt; commit'),
    (0,'Xoá giỏ; hiển thị phiếu thanh toán và nút in'),
], 'Một giao dịch bao phủ toàn bộ kho + payment + invoice. Không trừ kho lần hai khi retry giống nhau.')

flow('06-hoa-don-thanh-toan','PAY-02','Thanh toán chuyển khoản VietQR','POST /api/pos/invoices/{id}/pay — TRANSFER',[
    (0,'Chọn chuyển khoản trên hoá đơn DRAFT'),
    (1,'Đã cấu hình bank-id và account-no?','Không tạo QR; UI tắt chuyển khoản; API trả 400 nếu vẫn gửi'),
    (0,'Hiển thị ảnh VietQR: số tiền + nội dung THANHTOAN HD...'),
    (0,'Khách chuyển tiền; thu ngân kiểm tra tài khoản ngân hàng ngoài hệ thống'),
    (0,'Đã nhận đủ tiền và đánh dấu xác nhận?','Giữ nháp; chưa gửi yêu cầu thanh toán'),
    (0,'Gửi TRANSFER và mã giao dịch tuỳ chọn'),
    (2,'Kiểm tra trạng thái/active/tồn; trừ kho; lưu Payment; Invoice=PAID'),
    (1,'Giao dịch hợp lệ, không xung đột?','HTTP 400/409; rollback; kiểm tra lại trước khi thử'),
    (0,'Hiển thị phiếu thanh toán chuyển khoản'),
], 'img.vietqr.io chỉ sinh ảnh QR; không có webhook hay tự đối soát ngân hàng. received phía server bằng invoice.total.')

flow('06-hoa-don-thanh-toan','PAY-03','Huỷ hoá đơn nháp','POST /api/pos/invoices/{id}/cancel',[
    (0,'Chọn Huỷ hoá đơn ở POS hoặc lịch sử'),
    (2,'Tìm Invoice'),
    (1,'Hoá đơn tồn tại và chưa PAID?','HTTP 404/409; không huỷ hoá đơn đã thu tiền'),
    (2,'DRAFT -> CANCELLED; CANCELLED lặp lại giữ kết quả cũ'),
    (0,'Mở khoá giỏ tại POS / làm mới chi tiết lịch sử'),
], 'Không hoàn kho khi huỷ nháp vì nháp chưa trừ tồn; không có nghiệp vụ hoàn tiền cho PAID.')

flow('06-hoa-don-thanh-toan','INV-01','Lịch sử, mở lại nháp & in hoá đơn','GET /api/pos/invoices[?limit=50]; GET /invoices/{id}',[
    (0,'Mở Hoá đơn; yêu cầu danh sách gần nhất'),
    (2,'Lấy hoá đơn theo createdAt giảm dần; giới hạn API 1–200'),
    (0,'Chọn mã hoá đơn bằng bàn phím/chuột; xem dòng, khách và thanh toán'),
    (0,'Nếu DRAFT: dùng lại bảng thanh toán hoặc huỷ; nếu PAID: chọn In'),
    (0,'Đọc snapshot dòng hàng, đơn giá và thông tin thu tiền'),
    (0,'Mở hộp thoại in trình duyệt; CSS chỉ in phiếu'),
], 'UI lấy 50 hoá đơn. Không mô tả tìm kiếm/phân trang/hoàn tiền vì chưa được triển khai.')

flow('06-hoa-don-thanh-toan','PAY-04','Khôi phục sau mất phản hồi thanh toán','InvoicePayment.vue: pay/cancel -> GET /api/pos/invoices/{id}',[
    (0,'Yêu cầu pay/cancel lỗi mạng hoặc nhận lỗi HTTP'),
    (0,'Giữ ID hoá đơn; truy vấn trạng thái hiện tại'),
    (2,'Đọc trạng thái, dòng hàng và Payment đã commit nếu có'),
    (0,'Đọc được trạng thái PAID/CANCELLED?','DRAFT hoặc chưa đọc được: giữ bảng và lỗi để kiểm tra/thử lại'),
    (0,'PAID: hiển thị kết quả đã thu; CANCELLED: đóng nháp'),
    (1,'Nếu người dùng gửi lại pay giống nhau: trả Payment đã lưu'),
], 'Không tự gửi lặp POST. Retry khác method/received trả 409; không suy đoán bank settlement.')

flow('07-bao-cao-du-bao','RPT-01','Báo cáo doanh thu & top sản phẩm','GET /api/management/reports/summary?days=14',[
    (0,'Quản lý/Admin mở báo cáo; chọn Làm mới'),
    (1,'Chuẩn hoá days trong 7–90; xác định ngày theo Asia/Ho_Chi_Minh'),
    (2,'Đọc Invoice PAID cho hôm nay, 7 ngày, tháng và kỳ báo cáo'),
    (1,'Cộng total; đếm hoá đơn; tạo dãy từng ngày kể cả doanh thu 0'),
    (2,'Đọc dòng PAID; gom theo SKU; lấy tồn kho chính đang hoạt động'),
    (1,'Xếp top theo lượng bán rồi doanh thu; tính SKU chạm ngưỡng'),
    (0,'Hiển thị KPI, Chart.js, top sản phẩm và bảng doanh thu ngày'),
], 'DRAFT/CANCELLED không tính doanh thu. UI dùng 14 ngày; lỗi giữ thông báo và nút thử lại.')

flow('07-bao-cao-du-bao','RPT-02','Dự báo nhu cầu & gợi ý nhập 7 ngày','GET /api/management/reports/forecast',[
    (0,'Mở Kho & Nhập hàng / yêu cầu phân tích tồn kho'),
    (2,'Đọc dòng PAID trong 28 ngày gần nhất và tồn SKU active ở kho đầu tiên'),
    (1,'Chia lượng bán thành W1..W4; W1 là 7 ngày gần nhất'),
    (1,'Forecast = 0,4W1 + 0,3W2 + 0,2W3 + 0,1W4; làm tròn 1 chữ số'),
    (1,'Target = ceil(forecast × 1,2) + minQuantity'),
    (1,'Suggested = max(0, target - currentStock); sắp giảm dần ưu tiên nhập'),
    (0,'Xem dự báo; đưa SKU vào phiếu và tự nhập giá vốn thực tế'),
], 'Dùng cửa sổ 7×24 giờ tính lùi từ Instant.now; dự báo tính khi gọi API, không lưu bảng riêng.')

flow('07-bao-cao-du-bao','RPT-03','Gợi ý sản phẩm mua kèm','GET /api/pos/recommendations?skuIds=...',[
    (0,'Giỏ hàng thay đổi; gửi danh sách SKU hiện có'),
    (1,'Giỏ có SKU?','Trả danh sách rỗng; UI xoá gợi ý cũ'),
    (2,'Đọc dòng hoá đơn PAID trong 60 ngày; nhóm theo Invoice'),
    (1,'Chọn hoá đơn chứa ít nhất một SKU trong giỏ'),
    (1,'Đếm SKU active khác xuất hiện cùng; bỏ SKU đã có trong giỏ'),
    (1,'Sắp theo tần suất; lấy tối đa 4; trả giá bán hiện tại'),
    (0,'Bỏ phản hồi cũ; bấm gợi ý để tra SKU và thêm giỏ'),
], 'Thuật toán đếm đồng xuất hiện; không có mô hình ML được huấn luyện hoặc bảng association riêng.')

flow('08-tro-ly-ai','AI-01','Nhận diện sản phẩm bằng ảnh','GET /api/pos/ai/status; POST /api/pos/ai/recognize-product',[
    (0,'Đọc trạng thái AI; chọn ảnh JPEG/PNG/WEBP <=5MB'),
    (1,'Có API key và ảnh đúng loại/kích thước?','UI tắt khi chưa cấu hình; API 400/413/503 khi không dùng được'),
    (2,'Đọc danh mục SKU active kèm tồn kho bán hàng'),
    (1,'Danh mục có SKU?','Trả matches rỗng và thông báo chưa có sản phẩm'),
    (1,'Tạo prompt danh mục và Base64 ảnh'),
    (2,'Gemini generateContent với inline_data; timeout 25 giây'),
    (1,'Có phản hồi văn bản hợp lệ?','HTTP 502; báo thử lại, không tự chọn sản phẩm'),
    (1,'Đọc mã CODE dòng đầu; đối chiếu danh mục; tối đa 3 SKU duy nhất'),
    (0,'Hiển thị ứng viên và giải thích; thu ngân chọn SKU để thêm giỏ'),
], 'Chỉ đối chiếu SKU đang có; không tự tạo sản phẩm mới. Không lưu ảnh hoặc kết quả vào CSDL.')

flow('08-tro-ly-ai','AI-02','Hỏi đáp dữ liệu kinh doanh','POST /api/management/ai/chat',[
    (0,'Nhập câu hỏi <=1000 ký tự hoặc chọn câu gợi ý'),
    (1,'Vai trò MANAGER/ADMIN và câu hỏi hợp lệ?','HTTP 403/400; báo lỗi trong hội thoại'),
    (2,'ReportService tạo summary 14 ngày + forecast hiện tại'),
    (1,'Đóng gói snapshot số liệu; chỉ cho phép trả lời từ snapshot'),
    (1,'Có key và Gemini trả lời thành công?','Dùng localAnswer; mode=LOCAL, có thể kèm lý do lỗi Gemini'),
    (2,'Gemini generateContent; mode=GEMINI nếu thành công'),
    (0,'Hiển thị câu trả lời và mode; cho gửi câu hỏi tiếp'),
], 'Nhánh LOCAL là kết quả hợp lệ; không chạy SQL do AI tạo, không lưu lịch sử chat vào CSDL.')

flow('09-cau-hinh-khoi-tao','OPS-01','Khởi động ứng dụng Windows','Start-Supermarket.cmd -> scripts/start-supermarket.ps1',[
    (0,'Chạy launcher; kích hoạt Java/Maven cục bộ; chuẩn bị log riêng'),
    (0,'Đọc cấu hình DPAPI; nếu thiếu thì hỏi DB/admin và sinh JWT secret'),
    (0,'Chọn admin theo process env > .env > cấu hình đã lưu'),
    (0,'Có đủ cặp admin và cổng 8080 sẵn sàng?','Nếu đã chạy: báo URL; reset khi đang chạy hoặc cổng khác chiếm: dừng lỗi'),
    (0,'Tuỳ chọn -UseDocker; build frontend rồi chạy Spring Boot'),
    (2,'Kết nối PostgreSQL; Flyway áp dụng V1–V5; Hibernate validate'),
    (1,'BootstrapAccount chạy; demo chỉ chạy khi bật APP_DEMO_ENABLED'),
    (0,'Mở localhost:8080; giữ cửa sổ launcher; Ctrl+C để dừng'),
], 'Mặc định dùng PostgreSQL cục bộ; DB/JWT lấy cấu hình đã lưu, website admin có quy tắc ưu tiên riêng.')

flow('09-cau-hinh-khoi-tao','OPS-02','Khởi tạo admin & bảo toàn mật khẩu hiện có','BootstrapAccount: khởi động thông thường',[
    (0,'Cung cấp cặp APP_ADMIN_USERNAME / APP_ADMIN_PASSWORD'),
    (1,'Cặp hợp lệ: username 3–64 và password 12–72 ASCII?','Cấu hình thiếu/sai: dừng startup; nếu cả hai vắng: bỏ bootstrap'),
    (2,'Tìm tài khoản theo username'),
    (1,'Tài khoản chưa tồn tại?','Giữ nguyên passwordHash/enabled; nếu mật khẩu cấu hình khác thì ghi WARN'),
    (2,'Tạo Employee, BCrypt và Account ADMIN khi chưa có'),
    (0,'Dùng tài khoản vừa tạo để đăng nhập'),
], 'Nhánh tài khoản đã tồn tại KHÔNG đồng bộ mật khẩu từ .env. Reset chủ động được tách ở OPS-04.')

flow('09-cau-hinh-khoi-tao','OPS-03','Tìm mật khẩu PostgreSQL đã lưu','Find-Postgres-Password.cmd -> scripts/find-postgres-password.ps1',[
    (0,'Chạy công cụ tìm mật khẩu đã lưu cho role postgres'),
    (0,'Đọc cấu hình launcher DPAPI và PGPASSFILE / pgpass.conf của người dùng'),
    (0,'Lọc role postgres, localhost và port 5432 (hoặc wildcard)'),
    (0,'Tìm thấy thông tin phù hợp?','Thông báo không tìm thấy; không dò hash hoặc tự reset DB'),
    (0,'Hiển thị mật khẩu che; người dùng có thể bật Show password'),
    (0,'Đóng hộp thoại; xoá giá trị ở ô nhập khỏi form'),
], 'Không kiểm chứng mật khẩu với DB; không thay đổi cấu hình hoặc mật khẩu PostgreSQL / website.')

flow('09-cau-hinh-khoi-tao','OPS-04','Reset mật khẩu admin có chủ đích','Reset-Admin-Password.cmd -> start-supermarket.ps1 -ResetAdminPassword',[
    (0,'Dừng launcher đang chạy; cung cấp cặp admin cấu hình'),
    (0,'Chạy Reset-Admin-Password.cmd; bật APP_ADMIN_RESET_PASSWORD'),
    (0,'Không còn server chiếm cổng 8080?','Từ chối reset khi server đang chạy; yêu cầu dừng đúng launcher'),
    (2,'BootstrapAccount tìm tài khoản theo tên đã cấu hình'),
    (1,'Tài khoản hiện có là ADMIN?','Nếu hiện có là STAFF/MANAGER: dừng; không nâng quyền'),
    (2,'Lưu BCrypt mới; Account.version tăng; giữ nguyên enabled'),
    (0,'Đăng nhập bằng mật khẩu mới; JWT cũ bị vô hiệu'),
], 'Nếu username chưa tồn tại thì đi theo nhánh tạo admin mới của OPS-02. Đổi .env thông thường không reset passwordHash.')

flow('09-cau-hinh-khoi-tao','OPS-05','Lưu cấu hình kết nối PostgreSQL','Configure-Database.cmd -> start-supermarket.ps1 -ConfigureDatabase',[
    (0,'Chạy Configure-Database.cmd'),
    (0,'Nhập role và password PostgreSQL đã tồn tại'),
    (0,'Thông tin được nhập đầy đủ?','Huỷ hoặc thiếu thông tin: không áp dụng cấu hình mới'),
    (0,'Lưu PSCredential mã hoá DPAPI của tài khoản Windows vào launcher-config.xml'),
    (0,'Lần khởi động launcher dùng cấu hình DB đã lưu'),
], 'Không đổi password trên PostgreSQL. DB_URL môi trường chọn địa chỉ DB; mật khẩu website và pgAdmin master là các thông tin khác.')

OVERVIEW = {
    '01-xac-thuc': ['Mở cổng nhân viên','Đăng nhập và xác thực BCrypt','Cấp JWT; hiển thị chức năng theo vai trò','Kiểm tra JWT + accountVersion mỗi API','Đăng xuất / hết hạn -> xoá phiên'],
    '02-tai-khoan-mat-khau': ['Xem tài khoản theo quyền','Tạo / khoá / mở tài khoản được phép','Tự đổi mật khẩu -> đăng nhập lại','Quên mật khẩu -> gửi yêu cầu xác minh','Quản lý/Admin duyệt hoặc từ chối'],
    '03-danh-muc-san-pham': ['Quản lý danh mục','Tạo sản phẩm và SKU đầu tiên','Chỉnh sản phẩm / trạng thái kinh doanh','Thêm SKU / cập nhật mã, đơn vị và giá','Tra cứu bảng giá, tồn kho chính'],
    '04-kho-nhap-hang': ['Xem tồn theo kho và cảnh báo','Quản lý kho / nhà cung cấp','Sửa ngưỡng tối thiểu / đọc dự báo','Lập và kiểm tra phiếu nhập','Commit phiếu + cộng tồn nguyên tử'],
    '05-ban-hang-pos': ['Quét mã / tìm SKU / nhận diện ảnh','Thêm, sửa, bỏ dòng giỏ và gợi ý mua kèm','Nhập khách hàng tuỳ chọn','Server kiểm tra active, giá và tồn','Tạo DRAFT; khoá giỏ và chuyển thanh toán'],
    '06-hoa-don-thanh-toan': ['Mở nháp từ POS hoặc lịch sử','Chọn CASH / TRANSFER / huỷ nháp','Kiểm tra thu tiền và tồn kho','Commit payment + trừ kho + PAID hoặc CANCELLED','Xem lịch sử / khôi phục phản hồi / in phiếu'],
    '07-bao-cao-du-bao': ['Đọc hoá đơn PAID và tồn kho','Tổng hợp KPI, biểu đồ và top bán','Tính WMA 4 tuần -> nhu cầu 7 ngày','Gợi ý nhập / gợi ý mua kèm','Hiển thị số liệu và chuyển SKU vào phiếu nhập'],
    '08-tro-ly-ai': ['Kiểm tra trạng thái cấu hình AI','Ảnh sản phẩm -> Gemini -> SKU ứng viên','Câu hỏi quản lý -> snapshot số liệu','Gemini trả lời hoặc phân tích LOCAL dự phòng','Người dùng xem và quyết định thao tác'],
    '09-cau-hinh-khoi-tao': ['Chuẩn bị toolchain / cấu hình Windows','Nạp DB, JWT và admin theo thứ tự ưu tiên','Build frontend; kết nối DB; migrate V1–V5','Bootstrap admin / reset chủ động / demo opt-in','Chạy server, ghi log; Ctrl+C để dừng'],
}

NOTES = {
    '01-xac-thuc': 'RevokedToken lưu jti, không có FK tới Account. JWT nằm ở client trong bộ nhớ, không có bảng session.',
    '02-tai-khoan-mat-khau': 'PasswordRequest.account là tài khoản cần đặt lại; handledBy là tài khoản duyệt/từ chối, có thể trống khi PENDING.',
    '03-danh-muc-san-pham': 'Product có Category tuỳ chọn. Sku thuộc đúng một Product. Inventory duy nhất theo (warehouse_id, sku_id).',
    '04-kho-nhap-hang': 'Supplier của phiếu nhập là tuỳ chọn; kho và nhân viên bắt buộc. Một SKU có thể có nhiều ImportLine, không có unique(receipt_id, sku_id).',
    '05-ban-hang-pos': 'Giỏ hàng không có bảng riêng. Customer chỉ tạo/tìm khi có phone. Tạo DRAFT không giữ chỗ tồn kho.',
    '06-hoa-don-thanh-toan': 'Invoice có 0..1 Payment; PAID phải đi qua dịch vụ thanh toán. Snapshot V5 giữ tên, mã, đơn vị và giá lịch sử.',
    '07-bao-cao-du-bao': 'Summary, ForecastRow và TopProduct là DTO tính lúc gọi API; không có bảng báo cáo hay dự báo riêng.',
    '08-tro-ly-ai': 'Ảnh, chat, prompt, recognition và snapshot phân tích là dữ liệu tạm; không có bảng AI/chat hoặc lưu ảnh trong phiên bản hiện tại.',
    '09-cau-hinh-khoi-tao': 'Cấu hình launcher DPAPI nằm ngoài CSDL. Demo chỉ tạo dữ liệu mẫu khi được bật và chưa có sản phẩm; không coi demo là doanh thu vận hành.',
}
