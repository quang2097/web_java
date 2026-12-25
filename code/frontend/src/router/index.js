import { createMemoryHistory, createRouter } from 'vue-router';
import { useAuthStore } from '../stores/auth';
import PosView from '../views/PosView.vue';
import CatalogView from '../views/CatalogView.vue';
import StockView from '../views/StockView.vue';
import InvoicesView from '../views/InvoicesView.vue';
import ReportsView from '../views/ReportsView.vue';
import AccountsView from '../views/AccountsView.vue';
import PasswordView from '../views/PasswordView.vue';

export const NAV_SECTIONS = [
  {
    path: '/pos',
    name: 'pos',
    label: 'Ca trực & Bán hàng POS',
    title: 'Quầy Thu ngân POS & Kiểm quỹ Ca trực',
    subtitle: 'Quét mã vạch, giữ đơn nháp, tích điểm hội viên, tính thuế GTGT và đối soát thanh toán QR tự động.',
    roles: ['ADMIN', 'MANAGER', 'STAFF'],
    component: PosView,
  },
  {
    path: '/catalog',
    name: 'catalog',
    label: 'Ngành hàng & SKU',
    title: 'Danh mục Ngành hàng, Sản phẩm & Thuế suất SKU',
    subtitle: 'Quản lý mã vạch, quy cách đóng gói, giá bán lẻ, thuế GTGT (0%, 8%, 10%) và danh sách nhà cung cấp.',
    roles: ['ADMIN', 'MANAGER'],
    component: CatalogView,
  },
  {
    path: '/stock',
    name: 'stock',
    label: 'Kho hàng & Phiếu nhập',
    title: 'Tồn kho Đa điểm, Điều chuyển & Nhập phiếu AI Không chạm',
    subtitle: 'Giám sát ảnh phiếu giao hàng mới từ máy scan, đối chiếu tăng giá nhập và điều chuyển hàng giữa các kho.',
    roles: ['ADMIN', 'MANAGER'],
    component: StockView,
  },
  {
    path: '/customers',
    alias: '/invoices',
    name: 'customers',
    label: 'Hội viên & Hóa đơn',
    title: 'Thẻ Tích điểm Hội viên & Sổ cái Hóa đơn Bán lẻ',
    subtitle: 'Tra cứu điểm tích lũy theo số điện thoại, đăng ký hội viên mới và in lại phiếu nhiệt 80mm.',
    roles: ['ADMIN', 'MANAGER', 'STAFF'],
    component: InvoicesView,
  },
  {
    path: '/reports',
    name: 'reports',
    label: 'Báo cáo Doanh thu',
    title: 'Phân tích Doanh thu Chuỗi & Dự báo Nhu cầu 7 Ngày',
    subtitle: 'Lọc số liệu theo từng chi nhánh, dự báo sức bán 4 tuần và xuất tệp báo cáo CSV cho Microsoft Excel.',
    roles: ['ADMIN', 'MANAGER'],
    component: ReportsView,
  },
  {
    path: '/accounts',
    name: 'accounts',
    label: 'Nhân sự & Lịch sử',
    title: 'Quản trị Nhân sự, Chính sách Cửa hàng & Nhật ký Bảo mật',
    subtitle: 'Phân quyền tài khoản, duyệt yêu cầu cấp lại mật khẩu, cấu hình khóa màn hình chờ và tra cứu Nhật ký thao tác.',
    roles: ['ADMIN', 'MANAGER'],
    component: AccountsView,
  },
  {
    path: '/password',
    name: 'password',
    label: 'Bảo mật & Mã PIN',
    title: 'Mã PIN 4 số Khóa Màn hình & Mật khẩu Cá nhân',
    subtitle: 'Thiết lập mã PIN khóa tạm tại quầy và chủ động thay đổi mật khẩu đăng nhập (12 đến 72 ký tự).',
    roles: ['ADMIN', 'MANAGER', 'STAFF'],
    component: PasswordView,
  },
];

export const router = createRouter({
  // Memory history giúp ứng dụng đóng gói tĩnh trong JAR Spring Boot không bao giờ gặp lỗi 404 khi điều hướng
  history: createMemoryHistory(),
  routes: [
    { path: '/', redirect: '/pos' },
    ...NAV_SECTIONS.map((s) => ({
      path: s.path,
      ...(s.alias ? { alias: s.alias } : {}),
      name: s.name,
      component: s.component,
      meta: {
        label: s.label,
        title: s.title,
        subtitle: s.subtitle,
        roles: s.roles,
      },
    })),
  ],
});

router.beforeEach((to) => {
  const auth = useAuthStore();
  if (!auth.isAuthenticated) return true;
  const allowed = to.meta?.roles;
  if (allowed && !allowed.includes(auth.role)) {
    return '/pos';
  }
  return true;
});
