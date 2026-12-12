// PROTOTYPE (throwaway): Complete in-memory store covering all 13 features of PRD v1.3
import { computed, reactive } from 'vue';

export const SCREENS = [
  { key: 'login', num: '1', name: 'Đăng nhập' },
  { key: 'password', num: '2', name: 'Quên & Đổi MK' },
  { key: 'pos', num: '3', name: 'Ca trực & POS' },
  { key: 'catalog', num: '4', name: 'Ngành hàng & SKU' },
  { key: 'inventory', num: '5', name: 'Kho hàng & Phiếu nhập' },
  { key: 'customers', num: '6', name: 'Hội viên & Hóa đơn' },
  { key: 'dashboard', num: '7', name: 'Báo cáo Doanh thu' },
  { key: 'admin', num: '8', name: 'Nhân sự & Lịch sử' },
];

export const ROLE_LABELS = {
  STAFF: 'Nhân viên',
  MANAGER: 'Quản lý',
  ADMIN: 'Quản trị viên',
};

const sp = new URLSearchParams(window.location.search);
const initialScreen = SCREENS.some((s) => s.key === sp.get('screen')) ? sp.get('screen') : 'pos';

export function nowStamp() {
  const n = new Date();
  return `${String(n.getDate()).padStart(2, '0')}/${String(n.getMonth() + 1).padStart(2, '0')}/${n.getFullYear()}, ${String(n.getHours()).padStart(2, '0')}:${String(n.getMinutes()).padStart(2, '0')}`;
}

export const protoState = reactive({
  screen: initialScreen,
  passwordTab: 'request', // 'request' | 'otp' | 'change'
  selectedInventoryTab: 'zero-touch', // 'zero-touch' | 'forecast' | 'vouchers'
  shiftRemainingSeconds: 39420,
  pinLocked: false,
  receiptModalInvoice: null,
  aiChatOpen: false,
  sseBanner: null,
  lastActionNote: 'Đã nạp đủ 8 màn hình theo PRD v1.3',

  currentUser: {
    id: 1,
    employeeCode: 'NV001',
    fullName: 'Lê Hoàng Nam',
    accountName: 'admin',
    email: 'nam.admin@marketchain.vn',
    pinCode: '1234',
    warehouseId: 2,
    roles: ['ADMIN'],
  },

  warehouses: [
    { id: 1, code: 'KHO-TONG', name: 'Kho Tổng Thủ Đức', type: 'CENTRAL', idleLockMinutes: 30 },
    { id: 2, code: 'CH-Q1', name: 'Cửa hàng Market Chain Quận 1', type: 'RETAIL', idleLockMinutes: 0 },
    { id: 3, code: 'CH-Q7', name: 'Cửa hàng Market Chain Quận 7', type: 'RETAIL', idleLockMinutes: 30 },
  ],

  categories: [
    { id: 1, code: 'SUA', name: 'Sữa & Chế phẩm sữa', skuCount: 2 },
    { id: 2, code: 'LUONG-THUC', name: 'Gạo, Mì & Thực phẩm khô', skuCount: 2 },
    { id: 3, code: 'GIA-VI', name: 'Dầu ăn & Gia vị bếp', skuCount: 1 },
    { id: 4, code: 'DO-UONG', name: 'Đồ uống & Cà phê', skuCount: 2 },
  ],

  skus: [
    { id: 101, categoryId: 1, code: '8934588012112', productName: 'Sữa tươi tiệt trùng Vinamilk', variant: 'Lốc 4 hộp x 180ml', unit: 'Lốc', unitPrice: 32500, lastImportPrice: 26000, vatRate: 8, minStockLevel: 15, active: true, avgDailySalesQ1: 14 },
    { id: 102, categoryId: 3, code: '8934673572392', productName: 'Dầu ăn thượng hạng Neptune', variant: 'Chai 1 lít', unit: 'Chai', unitPrice: 58000, lastImportPrice: 47000, vatRate: 8, minStockLevel: 12, active: true, avgDailySalesQ1: 6 },
    { id: 103, categoryId: 2, code: '8936017362052', productName: 'Gạo thơm ST25 Ông Cua', variant: 'Túi 5kg', unit: 'Túi', unitPrice: 175000, lastImportPrice: 145000, vatRate: 8, minStockLevel: 10, active: true, avgDailySalesQ1: 5 },
    { id: 104, categoryId: 2, code: '8934563138165', productName: 'Mì Hảo Hảo tôm chua cay', variant: 'Thùng 30 gói', unit: 'Thùng', unitPrice: 118000, lastImportPrice: 98000, vatRate: 8, minStockLevel: 10, active: true, avgDailySalesQ1: 8 },
    { id: 105, categoryId: 4, code: '8935049501527', productName: 'Nước khoáng La Vie', variant: 'Chai 1.5 lít', unit: 'Chai', unitPrice: 11000, lastImportPrice: 7800, vatRate: 10, minStockLevel: 20, active: true, avgDailySalesQ1: 18 },
    { id: 106, categoryId: 4, code: '8934804025715', productName: 'Cà phê rang xay Trung Nguyên', variant: 'Gói 500g', unit: 'Gói', unitPrice: 94000, lastImportPrice: 76000, vatRate: 10, minStockLevel: 8, active: true, avgDailySalesQ1: 4 },
    { id: 107, categoryId: 1, code: '8935217400128', productName: 'Sữa chua ăn TH true YOGURT', variant: 'Lốc 4 hộp x 100g', unit: 'Lốc', unitPrice: 29000, lastImportPrice: 22500, vatRate: 8, minStockLevel: 12, active: true, avgDailySalesQ1: 11 },
  ],

  inventory: [
    { id: 1, warehouseId: 2, skuId: 101, quantity: 9, version: 3 },
    { id: 2, warehouseId: 2, skuId: 102, quantity: 18, version: 1 },
    { id: 3, warehouseId: 2, skuId: 103, quantity: 7, version: 2 },
    { id: 4, warehouseId: 2, skuId: 104, quantity: 15, version: 0 },
    { id: 5, warehouseId: 2, skuId: 105, quantity: 64, version: 5 },
    { id: 6, warehouseId: 2, skuId: 106, quantity: 21, version: 1 },
    { id: 7, warehouseId: 2, skuId: 107, quantity: 8, version: 2 },
    { id: 8, warehouseId: 1, skuId: 101, quantity: 180, version: 4 },
    { id: 9, warehouseId: 1, skuId: 102, quantity: 90, version: 1 },
    { id: 10, warehouseId: 1, skuId: 103, quantity: 65, version: 2 },
    { id: 11, warehouseId: 1, skuId: 107, quantity: 120, version: 1 },
    { id: 12, warehouseId: 3, skuId: 101, quantity: 26, version: 2 },
    { id: 13, warehouseId: 3, skuId: 103, quantity: 14, version: 1 },
  ],

  activeShift: {
    id: 201,
    code: 'CA-20261205-S1',
    warehouseId: 2,
    cashierName: 'Trần Thanh Hà',
    openedAt: '05/12/2026, 06:00',
    openingCash: 2000000,
    cashSales: 485000,
    qrSales: 642000,
    status: 'OPEN',
  },

  shiftHistory: [
    {
      code: 'CA-20261204-C2',
      warehouseCode: 'CH-Q1',
      cashierName: 'Trần Thanh Hà',
      closedAt: '04/12/2026, 22:05',
      openingCash: 2000000,
      cashSales: 5420000,
      qrSales: 8190000,
      actualCash: 7420000,
      diff: 0,
    },
  ],

  customers: [
    { id: 1, fullName: 'Phạm Thị Mai', phone: '0903128456', points: 48, totalSpent: 4820000 },
    { id: 2, fullName: 'Đặng Quốc Tuấn', phone: '0918445210', points: 19, totalSpent: 1950000 },
    { id: 3, fullName: 'Ngô Bích Ngọc', phone: '0987654321', points: 105, totalSpent: 10540000 },
  ],

  cart: [
    { skuId: 101, quantity: 2 },
    { skuId: 102, quantity: 1 },
  ],

  heldBills: [
    {
      id: 901,
      label: 'Đơn tạm #1 (Khách quên ví)',
      savedAt: '14:42',
      customerPhone: '0918445210',
      items: [
        { skuId: 103, quantity: 1 },
        { skuId: 105, quantity: 2 },
      ],
    },
  ],

  invoices: [
    {
      id: 1043,
      code: 'HD-20261205-043',
      warehouseCode: 'CH-Q1',
      employeeName: 'Trần Thanh Hà',
      customerName: 'Ngô Bích Ngọc',
      customerPhone: '0987654321',
      createdAt: '05/12/2026, 14:48',
      method: 'Chuyển khoản QR (MC-QR-5512)',
      status: 'PAID',
      subtotal: 400000,
      discountAmount: 20000,
      pointsRedeemed: 0,
      vatAmount: 29000,
      total: 409000,
      lines: [
        { name: 'Gạo thơm ST25 Ông Cua (5kg)', qty: 2, unitPrice: 175000, lineTotal: 350000 },
        { name: 'Sữa tươi Vinamilk (Lốc)', qty: 1, unitPrice: 50000, lineTotal: 50000 },
      ],
    },
    {
      id: 1042,
      code: 'HD-20261205-042',
      warehouseCode: 'CH-Q1',
      employeeName: 'Trần Thanh Hà',
      customerName: 'Phạm Thị Mai',
      customerPhone: '0903128456',
      createdAt: '05/12/2026, 14:18',
      method: 'Chuyển khoản QR (MC-QR-3190)',
      status: 'PAID',
      subtotal: 215500,
      discountAmount: 0,
      pointsRedeemed: 0,
      vatAmount: 17500,
      total: 233000,
      lines: [
        { name: 'Mì Hảo Hảo tôm chua cay (Thùng)', qty: 1, unitPrice: 118000, lineTotal: 118000 },
        { name: 'Cà phê Trung Nguyên 500g', qty: 1, unitPrice: 97500, lineTotal: 97500 },
      ],
    },
    {
      id: 1041,
      code: 'HD-20261205-041',
      warehouseCode: 'CH-Q7',
      employeeName: 'Đỗ Thanh Tùng',
      customerName: 'Khách lẻ',
      customerPhone: '',
      createdAt: '05/12/2026, 13:52',
      method: 'Tiền mặt',
      status: 'PAID',
      subtotal: 450000,
      discountAmount: 0,
      pointsRedeemed: 0,
      vatAmount: 35000,
      total: 485000,
      lines: [
        { name: 'Gạo thơm ST25 Ông Cua (5kg)', qty: 2, unitPrice: 175000, lineTotal: 350000 },
        { name: 'Dầu ăn Neptune 1L', qty: 2, unitPrice: 50000, lineTotal: 100000 },
      ],
    },
  ],

  stockVouchers: [
    {
      id: 701,
      code: 'PCK-20261205-01',
      type: 'TRANSFER',
      sourceText: 'KHO-TONG -> CH-Q7',
      summary: 'Sữa tươi Vinamilk (30 Lốc), Gạo ST25 (10 Túi)',
      actor: 'quanly.kho',
      createdAt: '05/12/2026, 09:10',
    },
    {
      id: 700,
      code: 'PNK-20261204-08',
      type: 'IMPORT',
      sourceText: 'Nhà cung cấp Masan -> KHO-TONG',
      summary: 'Mì Hảo Hảo (50 Thùng), Dầu ăn Neptune (40 Chai)',
      actor: 'admin',
      createdAt: '04/12/2026, 16:30',
    },
  ],

  zeroTouchReceipts: [
    {
      id: 801,
      fileName: 'scan_phieu_giao_vinamilk_0512.jpg',
      sha256Short: '9f84c2...d10a',
      supplier: 'Công ty CP Sữa Việt Nam (Vinamilk)',
      detectedAt: '05/12/2026, 15:05',
      engine: 'Qwen2.5-VL (3B Local)',
      targetWarehouseId: 1,
      status: 'DRAFT', // 'DRAFT' | 'APPROVED'
      warningSummary: 'Phát hiện 1 mặt hàng tăng giá nhập +1.500 ₫/lốc so với lần nhập trước; 1 dòng viết tắt cần xác nhận mã SKU.',
      items: [
        { skuId: 101, rawText: 'Sữa tươi TT Vinamilk 180ml x4', qty: 60, importPrice: 27500, prevPrice: 26000, confidence: 'HIGH' },
        { skuId: 107, rawText: 'SC ăn TH True Yogurt có đường', qty: 40, importPrice: 22500, prevPrice: 22500, confidence: 'LOW' },
      ],
    },
  ],

  accounts: [
    { id: 1, employeeCode: 'NV001', fullName: 'Lê Hoàng Nam', email: 'nam.admin@marketchain.vn', accountName: 'admin', role: 'ADMIN', warehouseCode: 'KHO-TONG', pinCode: '1234', enabled: true, version: 1 },
    { id: 2, employeeCode: 'QL012', fullName: 'Nguyễn Minh Anh', email: 'minhanh.ql@marketchain.vn', accountName: 'quanly.kho', role: 'MANAGER', warehouseCode: 'CH-Q1', pinCode: '2468', enabled: true, version: 2 },
    { id: 3, employeeCode: 'NV024', fullName: 'Trần Thanh Hà', email: 'ha.pos1@marketchain.vn', accountName: 'nhanvien.pos1', role: 'STAFF', warehouseCode: 'CH-Q1', pinCode: '1111', enabled: true, version: 0 },
    { id: 4, employeeCode: 'NV031', fullName: 'Đỗ Thanh Tùng', email: 'tung.pos2@marketchain.vn', accountName: 'tung.pos2', role: 'STAFF', warehouseCode: 'CH-Q7', pinCode: '2222', enabled: false, version: 3 },
  ],

  passwordRequests: [
    { id: 501, employeeCode: 'NV024', fullName: 'Trần Thanh Hà', accountName: 'nhanvien.pos1', targetRole: 'STAFF', reason: 'Quên mật khẩu sau kỳ nghỉ phép', createdAt: '05/12/2026, 08:15', status: 'PENDING' },
    { id: 502, employeeCode: 'QL012', fullName: 'Nguyễn Minh Anh', accountName: 'quanly.kho', targetRole: 'MANAGER', reason: 'Cần cấp lại mật khẩu cho thiết bị ca sáng', createdAt: '05/12/2026, 09:40', status: 'PENDING' },
  ],

  mailhogInbox: [],

  auditLogs: [
    { id: 1, time: '05/12/2026, 15:05', actor: 'Hệ thống quét phiếu', action: 'Đọc phiếu giao hàng', target: 'scan_phieu_giao_vinamilk_0512.jpg', detail: 'Tách 2 dòng hàng từ ảnh scan, cảnh báo Sữa tươi Vinamilk tăng giá nhập +1.500 ₫/lốc' },
    { id: 2, time: '05/12/2026, 09:10', actor: 'quanly.kho', action: 'Chuyển kho nội bộ', target: 'PCK-20261205-01', detail: 'Chuyển 30 Lốc Sữa Vinamilk từ KHO-TONG sang CH-Q7' },
    { id: 3, time: '05/12/2026, 08:30', actor: 'admin', action: 'Cấu hình cửa hàng', target: 'CH-Q1', detail: 'Đặt chế độ khóa màn hình chờ: Tắt tự khóa trong ca' },
    { id: 4, time: '05/12/2026, 06:00', actor: 'nhanvien.pos1', action: 'Mở ca thu ngân', target: 'CA-20261205-S1', detail: 'Mở ca bán hàng tại CH-Q1, tiền mặt đầu ca 2.000.000 ₫' },
  ],

  aiMessages: [
    {
      role: 'assistant',
      text: 'CH-Q1 đang có 2 mặt hàng xuống dưới mức tồn an toàn (Sữa tươi Vinamilk còn 9 lốc, Gạo ST25 còn 7 túi) và 1 phiếu giao hàng Vinamilk mới chờ duyệt giá nhập.',
    },
  ],
});

export const activeRole = computed(() => protoState.currentUser?.roles?.[0] || 'STAFF');

export const currentStore = computed(
  () =>
    protoState.warehouses.find((w) => w.id === protoState.activeShift.warehouseId) ||
    protoState.warehouses[1]
);

export function addAuditLog(action, target, detail) {
  protoState.auditLogs.unshift({
    id: Date.now() + Math.random(),
    time: nowStamp(),
    actor: protoState.currentUser?.accountName || 'system',
    action,
    target,
    detail,
  });
}

export function syncScreenUrl() {
  try {
    const next = new URL(window.location.href);
    next.searchParams.set('screen', protoState.screen);
    window.history.replaceState({}, '', next);
  } catch (_) {}
}

export function setScreen(key, note = '') {
  if (!SCREENS.some((s) => s.key === key)) return;
  protoState.screen = key;
  if (note) protoState.lastActionNote = note;
  syncScreenUrl();
}

export function setActorRole(role) {
  const presets = {
    STAFF: { id: 3, employeeCode: 'NV024', fullName: 'Trần Thanh Hà', accountName: 'nhanvien.pos1', email: 'ha.pos1@marketchain.vn', pinCode: '1111', warehouseId: 2, roles: ['STAFF'] },
    MANAGER: { id: 2, employeeCode: 'QL012', fullName: 'Nguyễn Minh Anh', accountName: 'quanly.kho', email: 'minhanh.ql@marketchain.vn', pinCode: '2468', warehouseId: 2, roles: ['MANAGER'] },
    ADMIN: { id: 1, employeeCode: 'NV001', fullName: 'Lê Hoàng Nam', accountName: 'admin', email: 'nam.admin@marketchain.vn', pinCode: '1234', warehouseId: 1, roles: ['ADMIN'] },
  };
  if (presets[role]) {
    protoState.currentUser = { ...presets[role] };
    protoState.lastActionNote = `Đổi vai trò sang ${ROLE_LABELS[role]}`;
  }
}

export function formatVnd(amount) {
  return Number(amount || 0).toLocaleString('vi-VN') + '\u00a0₫';
}

export function getWarehouseStock(warehouseId, skuId) {
  const row = protoState.inventory.find((r) => r.warehouseId === warehouseId && r.skuId === skuId);
  return row ? row.quantity : 0;
}

export function adjustInventory(warehouseId, skuId, delta) {
  let row = protoState.inventory.find((r) => r.warehouseId === warehouseId && r.skuId === skuId);
  if (!row) {
    if (delta < 0) return false;
    row = { id: Date.now() + Math.random(), warehouseId, skuId, quantity: 0, version: 0 };
    protoState.inventory.push(row);
  }
  if (row.quantity + delta < 0) return false;
  row.quantity += delta;
  row.version += 1;
  return true;
}

// Мо phỏng WatchService phát hiện ảnh mới phát sinh trong incoming-receipts/ và bắn SSE
export function triggerZeroTouchReceiptEvent() {
  const codeNum = Math.floor(100 + Math.random() * 899);
  const fileName = `scan_hd_masan_${codeNum}.jpg`;
  const newReceipt = {
    id: Date.now(),
    fileName,
    sha256Short: `${codeNum}a8f...71e2`,
    supplier: 'Công ty CP Hàng tiêu dùng Masan',
    detectedAt: nowStamp(),
    engine: 'Qwen2.5-VL (3B Local)',
    targetWarehouseId: 1,
    status: 'DRAFT',
    warningSummary: 'Khớp tự động 2/2 mã SKU. Cảnh báo: Dầu ăn Neptune giá nhập mới 49.500 ₫ (+2.500 ₫ so với kỳ trước).',
    items: [
      { skuId: 104, rawText: 'Mì Hảo Hảo Tôm Chua Cay (Thùng 30g)', qty: 35, importPrice: 98000, prevPrice: 98000, confidence: 'HIGH' },
      { skuId: 102, rawText: 'Dầu thực vật Neptune Light 1L', qty: 24, importPrice: 49500, prevPrice: 47000, confidence: 'HIGH' },
    ],
  };
  protoState.zeroTouchReceipts.unshift(newReceipt);
  protoState.sseBanner = {
    fileName,
    supplier: newReceipt.supplier,
    itemCount: newReceipt.items.length,
    receiptId: newReceipt.id,
  };
  addAuditLog('Đọc phiếu giao hàng', fileName, 'Tự nhận ảnh phiếu giao hàng mới từ máy scan kho và lập phiếu nhập nháp');
  protoState.lastActionNote = `Phiếu giao hàng mới: ${fileName}`;
}
