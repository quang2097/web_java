import { computed, ref, watch } from 'vue';
import { defineStore } from 'pinia';
import { apiFetch } from '../api/http';
import { useAuthStore } from './auth';

export const useWorkspaceStore = defineStore('workspace', () => {
  const auth = useAuthStore();

  // Giỏ hàng POS giữ nguyên trong RAM khi chuyển tab hoặc khi khóa màn hình bằng mã PIN
  const cart = ref([]); // [{ skuId, code, name, variant, unit, unitPrice, vatRate, stock, quantity }]
  const customerPhone = ref('');
  const customerName = ref('');
  const matchedCustomer = ref(null);
  const discountPercent = ref(0);
  const redeemPoints = ref(false);
  const editingDraftId = ref(null);
  const activeShift = ref(null);

  // Điều phối giao diện toàn cục (SSE, Phiếu in 80mm, Trợ lý AI, Huy hiệu điều hướng)
  const receiptModalInvoice = ref(null);
  const aiDrawerOpen = ref(false);
  const activeStockTab = ref('zero-touch');
  const draftIngestionCount = ref(0);
  const pendingPasswordReqCount = ref(0);
  const sseBanner = ref(null);
  const queuedSseBanners = ref([]);
  const ingestionRevision = ref(0);

  let eventSource = null;
  let reconnectTimer = null;

  const cartItemCount = computed(() =>
    cart.value.reduce((sum, item) => sum + Number(item.quantity || 0), 0)
  );

  function resetCart() {
    cart.value = [];
    customerPhone.value = '';
    customerName.value = '';
    matchedCustomer.value = null;
    discountPercent.value = 0;
    redeemPoints.value = false;
    editingDraftId.value = null;
  }

  function openReceiptModal(invoiceView) {
    receiptModalInvoice.value = invoiceView;
  }

  function closeReceiptModal() {
    receiptModalInvoice.value = null;
  }

  function pushSseBanner(banner) {
    if (auth.pinLocked) {
      queuedSseBanners.value.push(banner);
    } else {
      sseBanner.value = banner;
    }
  }

  // Modern Web Guidance / TDD 6.4: khi mở khóa PIN, hiển thị ngay thông báo SSE đến trong lúc khóa
  watch(
    () => auth.pinLocked,
    (locked) => {
      if (!locked && queuedSseBanners.value.length > 0) {
        sseBanner.value = queuedSseBanners.value.pop();
        queuedSseBanners.value = [];
      }
    }
  );

  async function refreshBadges() {
    if (!auth.isAuthenticated) return;
    try {
      const shift = await apiFetch('/api/pos/shifts/current');
      activeShift.value = shift || null;
    } catch {
      activeShift.value = null;
    }

    if (!auth.isManagerOrAdmin) {
      draftIngestionCount.value = 0;
      pendingPasswordReqCount.value = 0;
      return;
    }

    try {
      const [drafts, reqs] = await Promise.all([
        apiFetch('/api/management/receipt-ingestions?status=DRAFT'),
        apiFetch('/api/management/password-requests'),
      ]);
      draftIngestionCount.value = Array.isArray(drafts) ? drafts.length : 0;
      pendingPasswordReqCount.value = Array.isArray(reqs)
        ? reqs.filter((r) => r.status === 'PENDING').length
        : 0;
    } catch {
      // bỏ qua lỗi tạm thời
    }
  }

  async function connectSse() {
    disconnectSse();
    if (!auth.isAuthenticated || !auth.isManagerOrAdmin) return;
    try {
      const ticketRes = await apiFetch('/api/management/events/ticket', { method: 'POST' });
      if (!ticketRes?.ticket) return;

      const es = new EventSource(`/api/management/events?ticket=${encodeURIComponent(ticketRes.ticket)}`);
      eventSource = es;

      es.addEventListener('RECEIPT_PARSED', (evt) => {
        try {
          const data = JSON.parse(evt.data);
          ingestionRevision.value += 1;
          refreshBadges();
          pushSseBanner({
            kind: 'parsed',
            id: data.id,
            fileName: data.fileName,
            supplier: data.matchedSupplierName || data.supplierNameRaw || 'Nhà cung cấp chưa xác định',
            itemCount: Array.isArray(data.lines) ? data.lines.length : 0,
            warning: data.warningSummary || '',
          });
        } catch {
          refreshBadges();
        }
      });

      es.addEventListener('RECEIPT_DUPLICATE', (evt) => {
        try {
          const data = JSON.parse(evt.data);
          pushSseBanner({
            kind: 'duplicate',
            id: data.id,
            fileName: data.fileName,
            message: data.message || `Ảnh ${data.fileName} trùng lặp với phiếu giao hàng đã tiếp nhận trước đó.`,
          });
        } catch {
          // bỏ qua
        }
      });

      es.addEventListener('RECEIPT_FAILED', (evt) => {
        try {
          const data = JSON.parse(evt.data);
          pushSseBanner({
            kind: 'failed',
            fileName: data.fileName,
            message: data.message || 'Không đọc được tệp ảnh phiếu giao hàng.',
          });
        } catch {
          // bỏ qua
        }
      });

      es.addEventListener('RECEIPT_APPROVED', () => {
        ingestionRevision.value += 1;
        refreshBadges();
      });

      es.onerror = () => {
        es.close();
        if (eventSource === es) eventSource = null;
        clearTimeout(reconnectTimer);
        if (auth.isAuthenticated && auth.isManagerOrAdmin) {
          reconnectTimer = setTimeout(connectSse, 8000);
        }
      };
    } catch {
      // nếu mất kết nối tạm thời sẽ thử lại sau
    }
  }

  function disconnectSse() {
    clearTimeout(reconnectTimer);
    reconnectTimer = null;
    if (eventSource) {
      eventSource.close();
      eventSource = null;
    }
  }

  function clearWorkspace() {
    disconnectSse();
    resetCart();
    activeShift.value = null;
    receiptModalInvoice.value = null;
    aiDrawerOpen.value = false;
    sseBanner.value = null;
    queuedSseBanners.value = [];
    draftIngestionCount.value = 0;
    pendingPasswordReqCount.value = 0;
  }

  return {
    cart,
    customerPhone,
    customerName,
    matchedCustomer,
    discountPercent,
    redeemPoints,
    editingDraftId,
    activeShift,
    receiptModalInvoice,
    aiDrawerOpen,
    activeStockTab,
    draftIngestionCount,
    pendingPasswordReqCount,
    sseBanner,
    ingestionRevision,
    cartItemCount,
    resetCart,
    openReceiptModal,
    closeReceiptModal,
    refreshBadges,
    connectSse,
    disconnectSse,
    clearWorkspace,
  };
});
