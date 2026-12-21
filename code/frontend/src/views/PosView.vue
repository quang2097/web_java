<script setup>
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue';
import { apiFetch, formatDateTime, formatVnd, isImeComposing } from '../api/http';
import { useAuthStore } from '../stores/auth';
import { useWorkspaceStore } from '../stores/workspace';

const auth = useAuthStore();
const workspace = useWorkspaceStore();

const retailWarehouses = ref([]);
const skus = ref([]);
const drafts = ref([]);
const recommendations = ref([]);
const paymentConfig = ref({
  qrEnabled: true,
  sandboxEnabled: true,
  earnUnitVnd: 100000,
  redeemPointVnd: 1000,
  maxDiscountPercent: 100,
  maxCashChangeVnd: 5000000,
  bankId: 'MB',
  accountNo: '',
  accountName: '',
});

const scanQuery = ref('');
const paymentMethod = ref('CASH'); // 'CASH' | 'QR'
const cashReceived = ref(0);
const activeQrAttempt = ref(null);
const busy = ref(false);
const notice = ref('');
const isError = ref(false);

// Panel Mở / Kết ca & Kiểm quỹ tiền mặt
const showShiftPanel = ref(false);
const shiftOpenForm = reactive({ warehouseId: null, openingCash: 2000000, note: '' });
const shiftCloseForm = reactive({ closingCashActual: 0, note: '' });

// Đăng ký nhanh hội viên tại quầy
const showQuickMember = ref(false);
const quickMember = reactive({ fullName: '', phone: '' });

// Nhận diện ảnh sản phẩm bằng AI khi mờ mã vạch
const aiRecognizing = ref(false);
const aiExplain = ref('');

let qrPollTimer = null;

const activeWarehouseId = computed(
  () => workspace.activeShift?.warehouseId || auth.user?.warehouseId || retailWarehouses.value[0]?.id || null
);

const activeStoreLabel = computed(() => {
  if (workspace.activeShift) {
    return `${workspace.activeShift.warehouseCode} - ${workspace.activeShift.warehouseName}`;
  }
  const found = retailWarehouses.value.find((w) => w.id === activeWarehouseId.value);
  return found ? `${found.code} - ${found.name}` : 'Cửa hàng bán lẻ mặc định';
});

// Tính tiền giỏ hàng khớp công thức TDD 5.1 (subtotal -> discount % + điểm -> phân bổ VAT dòng hàng -> total)
const subtotal = computed(() =>
  workspace.cart.reduce((sum, item) => sum + Number(item.unitPrice || 0) * Number(item.quantity || 0), 0)
);

// Thu ngân bị giới hạn mức chiết khấu; máy chủ trả mức tối đa theo vai trò trong payment-config.
const maxDiscountPercent = computed(() => Number(paymentConfig.value.maxDiscountPercent ?? 100));
const effectiveDiscountPercent = computed(() =>
  Math.min(maxDiscountPercent.value, Math.max(0, Number(workspace.discountPercent || 0)))
);

const percentDiscount = computed(() => {
  const pct = effectiveDiscountPercent.value;
  return Math.round((subtotal.value * pct) / 100);
});

const pointsRedeemed = computed(() => {
  if (!workspace.redeemPoints || !workspace.matchedCustomer) return 0;
  const remaining = Math.max(0, subtotal.value - percentDiscount.value);
  const unit = Math.max(1, Number(paymentConfig.value.redeemPointVnd || 1000));
  const maxByBill = Math.floor(remaining / unit);
  return Math.min(Number(workspace.matchedCustomer.points || 0), maxByBill);
});

const discountAmount = computed(() => {
  const unit = Math.max(1, Number(paymentConfig.value.redeemPointVnd || 1000));
  return Math.min(subtotal.value, percentDiscount.value + pointsRedeemed.value * unit);
});

const netSubtotal = computed(() => Math.max(0, subtotal.value - discountAmount.value));

const vatAmount = computed(() => {
  if (subtotal.value <= 0 || netSubtotal.value <= 0) return 0;
  return workspace.cart.reduce((sum, item) => {
    const rate = Number(item.vatRate || 0);
    if (rate <= 0) return sum;
    const lineGross = Number(item.unitPrice || 0) * Number(item.quantity || 0);
    const lineNet = (lineGross * netSubtotal.value) / subtotal.value;
    return sum + Math.round((lineNet * rate) / 100);
  }, 0);
});

const grandTotal = computed(() => netSubtotal.value + vatAmount.value);

const pointsEarnedPreview = computed(() => {
  if (!workspace.matchedCustomer && !workspace.customerPhone.trim()) return 0;
  const unit = Math.max(1, Number(paymentConfig.value.earnUnitVnd || 100000));
  return Math.floor(grandTotal.value / unit);
});

const changeAmount = computed(() => Number(cashReceived.value || 0) - grandTotal.value);

const cashDrawerDifference = computed(() => {
  if (!workspace.activeShift) return 0;
  return Number(shiftCloseForm.closingCashActual || 0) - Number(workspace.activeShift.expectedCash || 0);
});

watch(grandTotal, (total) => {
  if (Number(cashReceived.value || 0) < total) {
    cashReceived.value = total;
  }
});

onMounted(async () => {
  await loadPosData();
});

onUnmounted(() => {
  stopQrPolling();
});

async function loadPosData() {
  try {
    const [whs, cfg, curShift] = await Promise.all([
      apiFetch('/api/pos/warehouses'),
      apiFetch('/api/pos/payment-config'),
      apiFetch('/api/pos/shifts/current'),
    ]);
    retailWarehouses.value = Array.isArray(whs) ? whs : [];
    if (cfg) paymentConfig.value = cfg;
    workspace.activeShift = curShift || null;
    if (!shiftOpenForm.warehouseId && retailWarehouses.value.length > 0) {
      shiftOpenForm.warehouseId = auth.user?.warehouseId || retailWarehouses.value[0].id;
    }
    if (workspace.activeShift) {
      shiftCloseForm.closingCashActual = Number(workspace.activeShift.expectedCash || 0);
    }
    await Promise.all([searchCatalog(), loadDrafts()]);
  } catch (err) {
    setNotice(err.message, true);
  }
}

function setNotice(msg, err = false) {
  notice.value = msg;
  isError.value = err;
}

async function searchCatalog() {
  const q = scanQuery.value.trim();
  const whParam = activeWarehouseId.value ? `&warehouseId=${activeWarehouseId.value}` : '';
  const list = await apiFetch(`/api/pos/skus?q=${encodeURIComponent(q)}${whParam}`);
  skus.value = Array.isArray(list) ? list : [];
}

async function loadDrafts() {
  const list = await apiFetch('/api/pos/invoices/drafts');
  drafts.value = Array.isArray(list) ? list : [];
}

async function refreshRecommendations() {
  const ids = workspace.cart.map((c) => c.skuId);
  if (ids.length === 0) {
    recommendations.value = [];
    return;
  }
  try {
    const res = await apiFetch(`/api/pos/recommendations?skuIds=${ids.join(',')}`);
    recommendations.value = Array.isArray(res) ? res : [];
  } catch {
    recommendations.value = [];
  }
}

async function handleScanSubmit() {
  const q = scanQuery.value.trim();
  if (!q) {
    await searchCatalog();
    return;
  }
  try {
    const whParam = activeWarehouseId.value ? `?warehouseId=${activeWarehouseId.value}` : '';
    const exact = await apiFetch(`/api/pos/skus/by-code/${encodeURIComponent(q)}${whParam}`);
    if (exact) {
      addSkuToCart(exact);
      scanQuery.value = '';
      await searchCatalog();
      return;
    }
  } catch {
    // nếu không phải mã vạch chính xác thì lọc theo tên sản phẩm
  }
  await searchCatalog();
}

function onScanKeydown(event) {
  if (event.key === 'Enter') {
    event.preventDefault();
    if (isImeComposing(event)) return;
    handleScanSubmit();
  }
}

function addSkuToCart(sku) {
  stopQrPolling();
  activeQrAttempt.value = null;
  const available = Number(sku.stock ?? 0);
  const existing = workspace.cart.find((c) => c.skuId === sku.id);
  const nextQty = (existing ? existing.quantity : 0) + 1;
  if (nextQty > available) {
    setNotice(`Tồn kệ của "${sku.productName}" chỉ còn ${available} ${sku.unit}.`, true);
    return;
  }
  if (existing) {
    existing.quantity = nextQty;
    existing.stock = available;
  } else {
    workspace.cart.push({
      skuId: sku.id,
      code: sku.code,
      name: sku.productName,
      variant: sku.variant,
      unit: sku.unit,
      unitPrice: Number(sku.unitPrice),
      vatRate: Number(sku.vatRate ?? 0),
      stock: available,
      quantity: 1,
    });
  }
  setNotice('');
  refreshRecommendations();
}

function changeQty(item, delta) {
  stopQrPolling();
  activeQrAttempt.value = null;
  const next = item.quantity + delta;
  if (next <= 0) {
    workspace.cart = workspace.cart.filter((c) => c.skuId !== item.skuId);
  } else if (next > item.stock) {
    setNotice(`Tồn kệ của "${item.name}" chỉ còn ${item.stock} ${item.unit}.`, true);
    return;
  } else {
    item.quantity = next;
  }
  refreshRecommendations();
}

async function addRecommendedSku(rec) {
  try {
    const whParam = activeWarehouseId.value ? `?warehouseId=${activeWarehouseId.value}` : '';
    const sku = await apiFetch(`/api/pos/skus/by-code/${encodeURIComponent(rec.code)}${whParam}`);
    if (sku) addSkuToCart(sku);
  } catch (err) {
    setNotice(err.message, true);
  }
}

// Nhận diện ảnh sản phẩm:
// Bước 1: Quét mã vạch cục bộ ngay trên trình duyệt (BarcodeDetector - <30ms, offline, không tốn API).
// Bước 2: Nếu ảnh không có mã vạch (tem rách nát / hàng tươi sống), nén ảnh <= 860px rồi gửi lên Mistral Pixtral / Ollama.
async function detectBarcodeLocally(file) {
  if (typeof window === 'undefined' || !('BarcodeDetector' in window) || typeof createImageBitmap !== 'function') {
    return null;
  }
  let bitmap = null;
  try {
    let detector;
    try {
      detector = new window.BarcodeDetector({
        formats: ['ean_13', 'ean_8', 'code_128', 'code_39', 'upc_a', 'upc_e', 'qr_code'],
      });
    } catch {
      detector = new window.BarcodeDetector();
    }
    bitmap = await createImageBitmap(file);
    const barcodes = await detector.detect(bitmap);
    const hit = Array.isArray(barcodes) ? barcodes.find((b) => b?.rawValue?.trim()) : null;
    return hit ? hit.rawValue.trim() : null;
  } catch {
    return null;
  } finally {
    if (bitmap && typeof bitmap.close === 'function') bitmap.close();
  }
}

async function compressImageForAi(file, maxEdge = 860, quality = 0.82) {
  if (typeof document === 'undefined' || typeof createImageBitmap !== 'function') return file;
  if (file.size <= 160 * 1024) return file;
  let bitmap = null;
  try {
    bitmap = await createImageBitmap(file);
    const { width, height } = bitmap;
    const scale = Math.min(1, maxEdge / Math.max(width, height, 1));
    const targetW = Math.max(1, Math.round(width * scale));
    const targetH = Math.max(1, Math.round(height * scale));
    const canvas = document.createElement('canvas');
    canvas.width = targetW;
    canvas.height = targetH;
    const ctx = canvas.getContext('2d');
    if (!ctx) return file;
    ctx.drawImage(bitmap, 0, 0, targetW, targetH);
    const blob = await new Promise((resolve) => canvas.toBlob(resolve, 'image/jpeg', quality));
    if (!blob || blob.size >= file.size) return file;
    const baseName = (file.name || 'capture').replace(/\.[^.]+$/, '');
    return new File([blob], `${baseName}.jpg`, { type: 'image/jpeg' });
  } catch {
    return file;
  } finally {
    if (bitmap && typeof bitmap.close === 'function') bitmap.close();
  }
}

async function onRecognizeImage(event) {
  const file = event.target.files?.[0];
  event.target.value = '';
  if (!file) return;
  aiRecognizing.value = true;
  aiExplain.value = '';
  try {
    const detectedCode = await detectBarcodeLocally(file);
    if (detectedCode) {
      const whParam = activeWarehouseId.value ? `?warehouseId=${activeWarehouseId.value}` : '';
      try {
        const exact = await apiFetch(`/api/pos/skus/by-code/${encodeURIComponent(detectedCode)}${whParam}`);
        if (exact) {
          skus.value = [exact];
          aiExplain.value = `Đã giải mã trực tiếp mã vạch ${detectedCode} ngay trên trình duyệt (không cần gọi AI).`;
          if (Number(exact.stock ?? 0) > 0) {
            addSkuToCart(exact);
            setNotice(`Đã quét mã ${detectedCode} và thêm "${exact.productName}" vào giỏ.`);
          } else {
            setNotice(`Đã nhận mã ${detectedCode} ("${exact.productName}") nhưng tồn kệ chi nhánh đang bằng 0.`, true);
          }
          return;
        }
      } catch {
        // Mã vạch trên ảnh không nằm trong danh mục -> tiếp tục nhận diện hình ảnh qua AI
      }
    }

    const optimizedFile = await compressImageForAi(file);
    const fd = new FormData();
    fd.append('image', optimizedFile);
    if (activeWarehouseId.value) {
      fd.append('warehouseId', String(activeWarehouseId.value));
    }
    const res = await apiFetch('/api/pos/ai/recognize-product', { method: 'POST', body: fd });
    const providerTag = res?.provider ? ` [${res.provider}]` : '';
    aiExplain.value = (res?.rawExplanation || '') + providerTag;
    if (Array.isArray(res?.matches) && res.matches.length > 0) {
      skus.value = res.matches;
      setNotice(`Đã tìm thấy ${res.matches.length} sản phẩm tương ứng từ ảnh chụp${providerTag}.`);
    } else {
      setNotice(res?.rawExplanation || 'Không tìm thấy mặt hàng khớp ảnh.', true);
    }
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    aiRecognizing.value = false;
  }
}

// Tra cứu & tạo nhanh hội viên tại quầy
async function lookupMember() {
  const q = workspace.customerPhone.trim();
  if (!q) {
    workspace.matchedCustomer = null;
    workspace.redeemPoints = false;
    return;
  }
  try {
    const list = await apiFetch(`/api/pos/customers?q=${encodeURIComponent(q)}`);
    const exact = Array.isArray(list)
      ? list.find((c) => c.phone === q) || list[0] || null
      : null;
    workspace.matchedCustomer = exact;
    if (exact) {
      workspace.customerName = exact.fullName;
      workspace.customerPhone = exact.phone;
    } else {
      workspace.redeemPoints = false;
    }
  } catch {
    workspace.matchedCustomer = null;
  }
}

async function createQuickMember() {
  if (busy.value) return;
  busy.value = true;
  try {
    const created = await apiFetch('/api/pos/customers', {
      method: 'POST',
      body: {
        fullName: quickMember.fullName.trim(),
        phone: quickMember.phone.trim(),
      },
    });
    workspace.matchedCustomer = created;
    workspace.customerPhone = created.phone;
    workspace.customerName = created.fullName;
    quickMember.fullName = '';
    quickMember.phone = '';
    showQuickMember.value = false;
    setNotice(`Đã mở thẻ hội viên cho ${created.fullName} (${created.phone}).`);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

// Mở / Kết ca thu ngân
async function openPosShift() {
  if (busy.value) return;
  busy.value = true;
  try {
    const s = await apiFetch('/api/pos/shifts/open', {
      method: 'POST',
      body: {
        warehouseId: shiftOpenForm.warehouseId,
        openingCash: Number(shiftOpenForm.openingCash || 0),
        note: shiftOpenForm.note.trim(),
      },
    });
    workspace.activeShift = s;
    shiftCloseForm.closingCashActual = Number(s.expectedCash || 0);
    await auth.refreshProfile();
    await Promise.all([searchCatalog(), loadDrafts()]);
    showShiftPanel.value = false;
    setNotice(`Đã mở ca ${s.code} tại ${s.warehouseCode} với quỹ đầu ca ${formatVnd(s.openingCash)}.`);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

async function closePosShift() {
  if (busy.value || !workspace.activeShift) return;
  busy.value = true;
  try {
    const closed = await apiFetch(`/api/pos/shifts/${workspace.activeShift.id}/close`, {
      method: 'POST',
      body: {
        closingCashActual: Number(shiftCloseForm.closingCashActual || 0),
        note: shiftCloseForm.note.trim(),
      },
    });
    workspace.activeShift = null;
    await auth.refreshProfile();
    showShiftPanel.value = false;
    setNotice(
      `Đã kết ca ${closed.code}. Tiền mặt lý thuyết: ${formatVnd(closed.expectedCash)}, thực đếm: ${formatVnd(closed.closingCashActual)}, chênh lệch: ${formatVnd(closed.cashDifference)}.`
    );
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

// Lưu / Gọi lại / Hủy đơn nháp (Hold Bill)
function buildInvoicePayload() {
  return {
    lines: workspace.cart.map((c) => ({ skuId: c.skuId, quantity: Number(c.quantity) })),
    customerName: workspace.customerName.trim() || null,
    customerPhone: workspace.customerPhone.trim() || null,
    discountPercent: effectiveDiscountPercent.value,
    redeemPoints: pointsRedeemed.value,
  };
}

async function saveOrUpdateDraft() {
  if (workspace.cart.length === 0) {
    setNotice('Giỏ hàng đang trống.', true);
    return null;
  }
  const payload = buildInvoicePayload();
  if (workspace.editingDraftId) {
    return apiFetch(`/api/pos/invoices/${workspace.editingDraftId}`, {
      method: 'PUT',
      body: payload,
    });
  }
  return apiFetch('/api/pos/invoices', {
    method: 'POST',
    body: payload,
  });
}

async function holdCurrentBill() {
  if (busy.value || workspace.cart.length === 0) return;
  busy.value = true;
  try {
    const saved = await saveOrUpdateDraft();
    workspace.resetCart();
    stopQrPolling();
    activeQrAttempt.value = null;
    await loadDrafts();
    setNotice(`Đã giữ đơn nháp ${saved.code} tại quầy.`);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

async function recallDraft(draft) {
  stopQrPolling();
  activeQrAttempt.value = null;
  workspace.editingDraftId = draft.id;
  workspace.customerName = draft.customerName || '';
  workspace.customerPhone = draft.customerPhone || '';
  workspace.discountPercent = draft.discountPercent || 0;
  workspace.redeemPoints = Number(draft.pointsRedeemed || 0) > 0;
  workspace.cart = (draft.lines || []).map((l) => {
    const found = skus.value.find((s) => s.id === l.skuId);
    return {
      skuId: l.skuId,
      code: l.code,
      name: l.name,
      variant: '',
      unit: l.unit,
      unitPrice: Number(l.unitPrice),
      vatRate: Number(l.vatRate ?? 0),
      stock: found ? Number(found.stock) : Math.max(99, l.quantity),
      quantity: l.quantity,
    };
  });
  if (workspace.customerPhone) {
    await lookupMember();
  }
  setNotice(`Đã gọi lại đơn nháp ${draft.code} lên quầy để sửa hoặc thu tiền.`);
}

async function cancelDraft(draft) {
  if (busy.value) return;
  busy.value = true;
  try {
    await apiFetch(`/api/pos/invoices/${draft.id}/cancel`, { method: 'POST' });
    if (workspace.editingDraftId === draft.id) {
      workspace.resetCart();
    }
    await loadDrafts();
    setNotice(`Đã hủy đơn nháp ${draft.code}.`);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

// Chốt thanh toán Tiền mặt
async function settleCash() {
  if (busy.value || workspace.cart.length === 0) return;
  if (Number(cashReceived.value || 0) < grandTotal.value) {
    setNotice('Số tiền mặt khách đưa chưa đủ tổng thanh toán.', true);
    return;
  }
  if (changeAmount.value > Number(paymentConfig.value.maxCashChangeVnd || 5000000)) {
    setNotice(`Tiền thừa ${formatVnd(changeAmount.value)} vượt mức cho phép. Kiểm tra lại số tiền khách đưa.`, true);
    return;
  }
  busy.value = true;
  try {
    const draft = await saveOrUpdateDraft();
    const paid = await apiFetch(`/api/pos/invoices/${draft.id}/pay`, {
      method: 'POST',
      body: {
        method: 'CASH',
        received: Number(cashReceived.value || grandTotal.value),
      },
    });
    await afterInvoiceSettled(paid);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

// Tạo lượt thanh toán QR động & Lắng nghe đối soát Webhook tự động
async function generateDynamicQr() {
  if (busy.value || workspace.cart.length === 0) return;
  busy.value = true;
  stopQrPolling();
  try {
    const draft = await saveOrUpdateDraft();
    workspace.editingDraftId = draft.id;
    const attempt = await apiFetch(`/api/pos/invoices/${draft.id}/qr-attempt`, {
      method: 'POST',
    });
    activeQrAttempt.value = attempt;
    await loadDrafts();
    startQrPolling(draft.id);
    setNotice(`Đã sinh mã QR động ${attempt.merchantOrderRef}. Hệ thống đang chờ đối soát tự động.`);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

function startQrPolling(invoiceId) {
  stopQrPolling();
  qrPollTimer = setInterval(async () => {
    try {
      const inv = await apiFetch(`/api/pos/invoices/${invoiceId}`);
      if (inv?.status === 'PAID') {
        stopQrPolling();
        await afterInvoiceSettled(inv);
      }
    } catch {
      // chờ chu kỳ tiếp theo
    }
  }, 2000);
}

function stopQrPolling() {
  if (qrPollTimer) {
    clearInterval(qrPollTimer);
    qrPollTimer = null;
  }
}

async function simulateQrWebhook() {
  if (busy.value || !activeQrAttempt.value) return;
  busy.value = true;
  try {
    await apiFetch(
      `/api/pos/payment-attempts/${encodeURIComponent(activeQrAttempt.value.merchantOrderRef)}/simulate-webhook`,
      { method: 'POST' }
    );
    stopQrPolling();
    const paid = await apiFetch(`/api/pos/invoices/${activeQrAttempt.value.invoiceId}`);
    await afterInvoiceSettled(paid);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

async function afterInvoiceSettled(paidInvoice) {
  activeQrAttempt.value = null;
  workspace.resetCart();
  await Promise.all([searchCatalog(), loadDrafts(), workspace.refreshBadges()]);
  if (workspace.activeShift) {
    shiftCloseForm.closingCashActual = Number(workspace.activeShift.expectedCash || 0);
  }
  workspace.openReceiptModal(paidInvoice);
  setNotice(`Đã thanh toán thành công hóa đơn ${paidInvoice.code} (${formatVnd(paidInvoice.total)}).`);
}
</script>

<template>
  <div class="pos-root">
    <!-- Thanh trạng thái Ca làm việc Thu ngân & Kiểm quỹ -->
    <section class="mc-panel pos-shift-bar">
      <div class="pos-shift-info">
        <div>
          <span :class="['mc-badge', workspace.activeShift ? 'mc-badge-green' : 'mc-badge-amber']">
            {{ workspace.activeShift ? `Ca đang mở: ${workspace.activeShift.code}` : 'Chưa mở ca kiểm quỹ' }}
          </span>
          <strong class="pos-store-name">{{ activeStoreLabel }}</strong>
        </div>

        <div v-if="workspace.activeShift" class="pos-shift-metrics mc-tabular">
          <span>Đầu ca: <strong>{{ formatVnd(workspace.activeShift.openingCash) }}</strong></span>
          <span>Thu tiền mặt: <strong>{{ formatVnd(workspace.activeShift.cashSales) }}</strong></span>
          <span>Thu QR: <strong>{{ formatVnd(workspace.activeShift.transferSales) }}</strong></span>
          <span>Tiền két lý thuyết: <strong class="pos-blue">{{ formatVnd(workspace.activeShift.expectedCash) }}</strong></span>
        </div>
        <p v-else class="pos-shift-hint">
          Bạn vẫn có thể bán hàng trên cửa hàng mặc định, hoặc bấm Mở ca thu ngân để theo dõi và kiểm quỹ tiền mặt cuối ca.
        </p>
      </div>

      <button type="button" class="mc-btn mc-btn-navy" @click="showShiftPanel = !showShiftPanel">
        {{ showShiftPanel ? 'Thu gọn kiểm quỹ' : workspace.activeShift ? 'Kiểm quỹ & Kết ca' : 'Mở ca thu ngân' }}
      </button>
    </section>

    <!-- Khung Mở ca hoặc Đối soát kết ca -->
    <section v-if="showShiftPanel" class="mc-panel pos-shift-drawer">
      <form v-if="!workspace.activeShift" class="mc-form-row" @submit.prevent="openPosShift">
        <div class="mc-field">
          <label for="sh-wh">Cửa hàng bán lẻ (RETAIL)</label>
          <select id="sh-wh" v-model="shiftOpenForm.warehouseId" required>
            <option v-for="w in retailWarehouses" :key="w.id" :value="w.id">
              {{ w.code }} - {{ w.name }}
            </option>
          </select>
        </div>
        <div class="mc-field">
          <label for="sh-cash">Tiền mặt đầu ca (VNĐ)</label>
          <input
            id="sh-cash"
            v-model.number="shiftOpenForm.openingCash"
            type="number"
            min="0"
            step="10000"
            class="mc-tabular"
            required
          />
        </div>
        <div class="mc-field">
          <label for="sh-note">Ghi chú đầu ca</label>
          <input id="sh-note" v-model="shiftOpenForm.note" type="text" placeholder="Ví dụ: Đủ tiền lẻ mệnh giá nhỏ" />
        </div>
        <button type="submit" class="mc-btn mc-btn-primary" :disabled="busy">
          Xác nhận mở ca
        </button>
      </form>

      <form v-else class="mc-form-row" @submit.prevent="closePosShift">
        <div class="mc-field">
          <label>Quỹ tiền mặt lý thuyết</label>
          <input :value="formatVnd(workspace.activeShift.expectedCash)" type="text" readonly class="mc-tabular" />
        </div>
        <div class="mc-field">
          <label for="sh-actual">Tiền mặt kiểm đếm thực tế (VNĐ)</label>
          <input
            id="sh-actual"
            v-model.number="shiftCloseForm.closingCashActual"
            type="number"
            min="0"
            step="1000"
            class="mc-tabular"
            required
          />
        </div>
        <div class="mc-field">
          <label>Chênh lệch két tiền</label>
          <input
            :value="formatVnd(cashDrawerDifference)"
            type="text"
            readonly
            class="mc-tabular"
          />
        </div>
        <div class="mc-field">
          <label for="sh-close-note">Ghi chú bàn giao</label>
          <input id="sh-close-note" v-model="shiftCloseForm.note" type="text" placeholder="Lý do lệch quỹ (nếu có)" />
        </div>
        <button type="submit" class="mc-btn mc-btn-danger" :disabled="busy">
          Chốt quỹ &amp; Kết ca
        </button>
      </form>
    </section>

    <div v-if="notice" :class="['mc-alert', isError ? 'mc-alert-error' : 'mc-alert-success']" role="status">
      {{ notice }}
    </div>

    <div class="pos-grid">
      <!-- Cột trái: Quét mã vạch, Kệ hàng chi nhánh & Đơn nháp đang giữ -->
      <div class="pos-left">
        <section class="mc-panel">
          <div class="mc-panel-head">
            <div>
              <h2>Quét mã vạch &amp; Kệ hàng tại điểm bán</h2>
              <p>Nhập mã vạch nhấn Enter để thêm thẳng vào giỏ, hoặc tìm theo tên mặt hàng.</p>
            </div>
            <label class="mc-btn mc-btn-sm">
              <span>{{ aiRecognizing ? 'Đang quét ảnh...' : 'Quét ảnh / Tem mờ' }}</span>
              <input
                type="file"
                accept="image/jpeg,image/png,image/webp"
                hidden
                :disabled="aiRecognizing"
                @change="onRecognizeImage"
              />
            </label>
          </div>

          <div class="pos-scan-row">
            <input
              v-model="scanQuery"
              type="search"
              enterkeyhint="search"
              placeholder="Quét mã Barcode (VD: 8934673100113) hoặc gõ tên hàng..."
              aria-label="Quét mã vạch hoặc tìm tên hàng"
              autofocus
              @keydown="onScanKeydown"
              @input="searchCatalog"
            />
            <button type="button" class="mc-btn mc-btn-primary" @click="handleScanSubmit">
              Quét / Tìm
            </button>
          </div>

          <p v-if="aiExplain" class="mc-field-hint" style="margin-top: 8px">{{ aiExplain }}</p>

          <div
            tabindex="0"
            role="region"
            aria-label="Danh sách mặt hàng tại quầy"
            class="mc-table-wrap"
            style="margin-top: 14px; max-block-size: 380px"
          >
            <table class="mc-table">
              <thead>
                <tr>
                  <th>Mã SKU</th>
                  <th>Mặt hàng</th>
                  <th class="mc-text-right">Đơn giá</th>
                  <th class="mc-text-right">VAT</th>
                  <th class="mc-text-right">Tồn kệ</th>
                  <th class="mc-text-right">Thao tác</th>
                </tr>
              </thead>
              <tbody>
                <tr v-if="skus.length === 0">
                  <td colspan="6" class="mc-empty">Không có mặt hàng nào khớp từ khóa.</td>
                </tr>
                <tr v-for="s in skus" :key="s.id">
                  <td class="mc-tabular"><strong>{{ s.code }}</strong></td>
                  <td>
                    <div class="pos-prod-name">{{ s.productName }}</div>
                    <small class="pos-prod-sub">{{ s.variant }} ({{ s.unit }})</small>
                  </td>
                  <td class="mc-text-right mc-tabular">{{ formatVnd(s.unitPrice) }}</td>
                  <td class="mc-text-right mc-tabular">{{ s.vatRate ?? 0 }}%</td>
                  <td class="mc-text-right mc-tabular">
                    <span :class="['mc-badge', s.stock > 0 ? 'mc-badge-green' : 'mc-badge-red']">
                      {{ s.stock }}
                    </span>
                  </td>
                  <td class="mc-text-right">
                    <button
                      type="button"
                      class="mc-btn mc-btn-primary mc-btn-sm"
                      :disabled="s.stock <= 0"
                      @click="addSkuToCart(s)"
                    >
                      Thêm
                    </button>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>

          <!-- Gợi ý mua kèm từ lịch sử giỏ hàng -->
          <div v-if="recommendations.length > 0" class="pos-recs">
            <span class="pos-rec-label">Khách thường mua kèm:</span>
            <button
              v-for="r in recommendations"
              :key="r.skuId"
              type="button"
              class="mc-btn mc-btn-sm"
              @click="addRecommendedSku(r)"
            >
              + {{ r.name }} ({{ formatVnd(r.revenue) }})
            </button>
          </div>
        </section>

        <!-- Danh sách Đơn nháp đang giữ (Hold Bill) -->
        <section class="mc-panel">
          <div class="mc-panel-head">
            <div>
              <h2>Đơn nháp đang giữ tại quầy ({{ drafts.length }})</h2>
              <p>Gọi lại đơn khách đang lấy thêm đồ mà không làm kẹt hàng chờ thanh toán.</p>
            </div>
          </div>

          <div v-if="drafts.length === 0" class="mc-empty">Chưa có hóa đơn nháp nào đang giữ.</div>
          <div v-else class="pos-draft-list">
            <div v-for="d in drafts" :key="d.id" class="pos-draft-card">
              <div>
                <strong class="mc-tabular">{{ d.code }}</strong>
                <span> - {{ d.customerName || 'Khách lẻ' }} ({{ d.lines?.length || 0 }} món)</span>
                <div class="pos-prod-sub mc-tabular">
                  {{ formatDateTime(d.createdAt) }} | Tổng: {{ formatVnd(d.total) }}
                </div>
              </div>
              <div class="pos-draft-btns">
                <button type="button" class="mc-btn mc-btn-primary mc-btn-sm" @click="recallDraft(d)">
                  Gọi lại đơn
                </button>
                <button type="button" class="mc-btn mc-btn-danger mc-btn-sm" @click="cancelDraft(d)">
                  Hủy
                </button>
              </div>
            </div>
          </div>
        </section>
      </div>

      <!-- Cột phải: Giỏ hàng hiện tại, Hội viên, Chiết khấu, VAT & Thanh toán -->
      <section class="mc-panel pos-cart-pane">
        <div class="mc-panel-head">
          <div>
            <h2>
              Giỏ hàng thu ngân
              <span v-if="workspace.editingDraftId" class="mc-badge mc-badge-blue">
                Đang sửa đơn #{{ workspace.editingDraftId }}
              </span>
            </h2>
            <p class="mc-tabular">{{ workspace.cartItemCount }} sản phẩm trong giỏ</p>
          </div>
          <div style="display: flex; gap: 6px">
            <button
              type="button"
              class="mc-btn mc-btn-sm"
              :disabled="busy || workspace.cart.length === 0"
              @click="holdCurrentBill"
            >
              Giữ đơn nháp
            </button>
            <button
              type="button"
              class="mc-btn mc-btn-danger mc-btn-sm"
              :disabled="busy || workspace.cart.length === 0"
              @click="workspace.resetCart(); activeQrAttempt = null; stopQrPolling()"
            >
              Xóa giỏ
            </button>
          </div>
        </div>

        <div v-if="workspace.cart.length === 0" class="mc-empty">
          Quét mã vạch hoặc bấm Thêm từ kệ hàng bên trái để bắt đầu lập hóa đơn.
        </div>

        <div v-else class="pos-cart-lines">
          <div v-for="item in workspace.cart" :key="item.skuId" class="pos-line">
            <div class="pos-line-info">
              <strong>{{ item.name }}</strong>
              <small class="mc-tabular">
                {{ item.code }} | {{ formatVnd(item.unitPrice) }} | VAT {{ item.vatRate }}%
              </small>
            </div>
            <div class="pos-qty-ctrl mc-tabular">
              <button type="button" aria-label="Giảm số lượng" @click="changeQty(item, -1)">-</button>
              <span>{{ item.quantity }}</span>
              <button type="button" aria-label="Tăng số lượng" @click="changeQty(item, 1)">+</button>
            </div>
            <div class="pos-line-amt mc-tabular">
              {{ formatVnd(item.unitPrice * item.quantity) }}
            </div>
          </div>
        </div>

        <!-- Hội viên tích điểm & Chiết khấu -->
        <div class="pos-member-box">
          <div class="pos-member-head">
            <label for="pos-cust-phone">Khách hàng hội viên (SĐT)</label>
            <button type="button" class="pos-link-btn" @click="showQuickMember = !showQuickMember">
              {{ showQuickMember ? 'Đóng tạo thẻ' : '+ Mở thẻ hội viên nhanh' }}
            </button>
          </div>

          <div class="pos-scan-row">
            <input
              id="pos-cust-phone"
              v-model="workspace.customerPhone"
              type="tel"
              placeholder="Nhập SĐT hội viên (VD: 0903128456)"
              class="mc-tabular"
              @change="lookupMember"
            />
            <button type="button" class="mc-btn mc-btn-sm" @click="lookupMember">Tra điểm</button>
          </div>

          <div v-if="workspace.matchedCustomer" class="pos-member-found mc-tabular">
            <span>
              Hội viên: <strong>{{ workspace.matchedCustomer.fullName }}</strong>
              (Hiện có <strong>{{ workspace.matchedCustomer.points }}</strong> điểm)
            </span>
            <label v-if="workspace.matchedCustomer.points > 0" class="pos-redeem-chk">
              <input
                v-model="workspace.redeemPoints"
                type="checkbox"
                style="min-height: auto; width: 15px; height: 15px"
              />
              <span>Dùng {{ pointsRedeemed }} điểm (-{{ formatVnd(pointsRedeemed * paymentConfig.redeemPointVnd) }})</span>
            </label>
          </div>

          <form v-if="showQuickMember" class="pos-quick-member" @submit.prevent="createQuickMember">
            <input v-model="quickMember.fullName" type="text" placeholder="Họ tên khách hàng" required />
            <input v-model="quickMember.phone" type="tel" placeholder="Số điện thoại" class="mc-tabular" required />
            <button type="submit" class="mc-btn mc-btn-navy mc-btn-sm" :disabled="busy">Lưu thẻ</button>
          </form>

          <div class="pos-discount-row">
            <label for="pos-disc-pct">Chiết khấu hóa đơn (%)</label>
            <input
              id="pos-disc-pct"
              v-model.number="workspace.discountPercent"
              type="number"
              min="0"
              :max="maxDiscountPercent"
              :title="`Tối đa ${maxDiscountPercent}%`"
              class="mc-tabular"
            />
          </div>
        </div>

        <!-- Bảng tổng hợp tiền & VAT -->
        <dl class="pos-totals mc-tabular">
          <div>
            <dt>Tạm tính hàng hóa</dt>
            <dd>{{ formatVnd(subtotal) }}</dd>
          </div>
          <div v-if="discountAmount > 0">
            <dt>Chiết khấu &amp; Đổi điểm</dt>
            <dd class="pos-discount-val">-{{ formatVnd(discountAmount) }}</dd>
          </div>
          <div>
            <dt>Thuế GTGT (VAT 0% / 8% / 10%)</dt>
            <dd>{{ formatVnd(vatAmount) }}</dd>
          </div>
          <div class="pos-grand-row">
            <dt>Khách cần thanh toán</dt>
            <dd>{{ formatVnd(grandTotal) }}</dd>
          </div>
          <div v-if="pointsEarnedPreview > 0" class="pos-earn-row">
            <dt>Điểm tích lũy dự kiến</dt>
            <dd>+{{ pointsEarnedPreview }} điểm</dd>
          </div>
        </dl>

        <!-- Phương thức thu tiền: Tiền mặt vs QR Động -->
        <div class="mc-tabs pos-pay-tabs">
          <button
            type="button"
            :class="['mc-tab', { 'mc-tab-active': paymentMethod === 'CASH' }]"
            @click="paymentMethod = 'CASH'; stopQrPolling(); activeQrAttempt = null"
          >
            Tiền mặt tại quầy
          </button>
          <button
            type="button"
            :class="['mc-tab', { 'mc-tab-active': paymentMethod === 'QR' }]"
            @click="paymentMethod = 'QR'"
          >
            Chuyển khoản QR động
          </button>
        </div>

        <div v-if="paymentMethod === 'CASH'" class="pos-cash-box">
          <div class="mc-grid-2">
            <div class="mc-field">
              <label for="pos-cash-in">Tiền khách đưa (VNĐ)</label>
              <input
                id="pos-cash-in"
                v-model.number="cashReceived"
                type="number"
                min="0"
                @focus="$event.target.select()"
                step="1000"
                class="mc-tabular"
              />
            </div>
            <div class="mc-field">
              <label>Tiền thừa trả khách</label>
              <input
                :value="changeAmount >= 0 ? formatVnd(changeAmount) : 'Chưa đủ tiền'"
                type="text"
                readonly
                class="mc-tabular"
              />
            </div>
          </div>

          <button
            type="button"
            class="mc-btn mc-btn-primary pos-pay-btn"
            :disabled="busy || workspace.cart.length === 0 || changeAmount < 0"
            @click="settleCash"
          >
            {{ busy ? 'Đang chốt đơn...' : `Thu tiền mặt & In phiếu (${formatVnd(grandTotal)})` }}
          </button>
        </div>

        <div v-else class="pos-qr-box">
          <button
            v-if="!activeQrAttempt"
            type="button"
            class="mc-btn mc-btn-primary pos-pay-btn"
            :disabled="busy || workspace.cart.length === 0"
            @click="generateDynamicQr"
          >
            {{ busy ? 'Đang tạo mã QR...' : `Sinh mã VietQR động (${formatVnd(grandTotal)})` }}
          </button>

          <div v-else class="pos-qr-card">
            <div class="pos-qr-meta mc-tabular">
              <span class="mc-badge mc-badge-blue">Đang chờ đối soát Webhook</span>
              <strong>Mã đơn: {{ activeQrAttempt.merchantOrderRef }}</strong>
              <span>Số tiền: {{ formatVnd(activeQrAttempt.amount) }}</span>
            </div>

            <img
              v-if="activeQrAttempt.qrImageUrl"
              :src="activeQrAttempt.qrImageUrl"
              alt="Mã VietQR thanh toán hóa đơn"
              class="pos-qr-img"
            />
            <code v-else class="pos-qr-raw">{{ activeQrAttempt.qrPayload }}</code>

            <div class="pos-qr-actions">
              <button
                v-if="activeQrAttempt.sandboxEnabled || paymentConfig.sandboxEnabled"
                type="button"
                class="mc-btn mc-btn-success"
                :disabled="busy"
                @click="simulateQrWebhook"
              >
                {{ busy ? 'Đang đối soát...' : 'Mô phỏng Webhook đã nhận tiền (Sandbox)' }}
              </button>
              <button type="button" class="mc-btn mc-btn-sm" :disabled="busy" @click="generateDynamicQr">
                Tạo lại mã QR mới
              </button>
            </div>
          </div>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.pos-root {
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.pos-shift-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 14px;
  padding: 14px 18px;
}
.pos-shift-info {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.pos-store-name {
  margin-left: 10px;
  font-size: 14px;
}
.pos-shift-metrics {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  font-size: 13px;
  color: var(--mc-muted);
}
.pos-blue {
  color: var(--mc-primary);
}
.pos-shift-hint {
  margin: 0;
  font-size: 12.5px;
  color: var(--mc-muted);
}
.pos-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.32fr) minmax(340px, 1fr);
  gap: 18px;
  align-items: start;
}
.pos-left {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}
.pos-scan-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  gap: 8px;
}
.pos-prod-name {
  font-weight: 600;
  color: var(--mc-ink);
}
.pos-prod-sub {
  font-size: 12px;
  color: var(--mc-subtle);
}
.pos-recs {
  margin-top: 12px;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}
.pos-rec-label {
  font-size: 12px;
  font-weight: 700;
  color: var(--mc-muted);
}
.pos-draft-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.pos-draft-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
  padding: 10px 12px;
  border: 1px solid var(--mc-rule);
  border-radius: 7px;
  background: var(--mc-canvas);
}
.pos-draft-btns {
  display: flex;
  gap: 6px;
}
.pos-cart-pane {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.pos-cart-lines {
  display: flex;
  flex-direction: column;
  gap: 8px;
  max-height: 280px;
  overflow-y: auto;
  padding-right: 2px;
}
.pos-line {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto auto;
  align-items: center;
  gap: 10px;
  padding: 8px 10px;
  border: 1px solid var(--mc-rule);
  border-radius: 7px;
  background: var(--mc-canvas);
}
.pos-line-info strong {
  display: block;
  font-size: 13px;
}
.pos-line-info small {
  color: var(--mc-subtle);
  font-size: 11.5px;
}
.pos-qty-ctrl {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.pos-qty-ctrl button {
  width: 28px;
  height: 28px;
  border-radius: 6px;
  border: 1px solid var(--mc-border);
  background: var(--mc-surface);
  font-weight: 700;
}
.pos-qty-ctrl span {
  min-width: 22px;
  text-align: center;
  font-weight: 700;
}
.pos-line-amt {
  font-weight: 700;
  font-size: 13px;
}
.pos-member-box {
  padding: 12px;
  border: 1px solid var(--mc-rule);
  border-radius: 8px;
  background: var(--mc-canvas);
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.pos-member-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.pos-member-head label {
  font-size: 12.5px;
  font-weight: 700;
}
.pos-link-btn {
  border: 0;
  background: none;
  color: var(--mc-primary);
  font-size: 12px;
  font-weight: 700;
}
.pos-member-found {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 8px 10px;
  border-radius: 6px;
  background: var(--mc-primary-tint);
  border: 1px solid #93c5fd;
  font-size: 12.5px;
}
.pos-redeem-chk {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-weight: 600;
  color: var(--mc-primary);
  cursor: pointer;
}
.pos-quick-member {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) auto;
  gap: 6px;
}
.pos-discount-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.pos-discount-row label {
  font-size: 12.5px;
  font-weight: 600;
}
.pos-discount-row input {
  width: 96px;
  text-align: right;
}
.pos-totals {
  margin: 0;
  padding-top: 8px;
  border-top: 1px solid var(--mc-rule);
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 13px;
}
.pos-totals div {
  display: flex;
  justify-content: space-between;
  gap: 10px;
}
.pos-totals dt {
  color: var(--mc-muted);
}
.pos-totals dd {
  margin: 0;
  font-weight: 600;
}
.pos-discount-val {
  color: var(--mc-success);
}
.pos-grand-row {
  padding-top: 8px;
  border-top: 1px solid var(--mc-border);
  font-size: 17px;
  font-weight: 800;
}
.pos-grand-row dt,
.pos-grand-row dd {
  color: var(--mc-ink);
  font-weight: 800;
}
.pos-earn-row {
  font-size: 12px;
  color: var(--mc-primary);
}
.pos-pay-tabs {
  width: 100%;
  display: grid;
  grid-template-columns: 1fr 1fr;
}
.pos-cash-box,
.pos-qr-box {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.pos-pay-btn {
  width: 100%;
  min-height: 44px;
  font-size: 14px;
}
.pos-qr-card {
  border: 1px solid #93c5fd;
  background: var(--mc-primary-tint);
  border-radius: 8px;
  padding: 14px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  text-align: center;
}
.pos-qr-meta {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  font-size: 12.5px;
}
.pos-qr-img {
  width: 210px;
  height: auto;
  border-radius: 8px;
  border: 1px solid var(--mc-border);
  background: #ffffff;
  padding: 6px;
}
.pos-qr-raw {
  font-size: 11.5px;
  word-break: break-all;
  background: #ffffff;
  padding: 8px;
  border-radius: 6px;
}
.pos-qr-actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 8px;
  width: 100%;
}

@media (max-width: 1120px) {
  .pos-grid {
    grid-template-columns: 1fr;
  }
}
</style>
