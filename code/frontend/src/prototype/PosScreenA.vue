<!-- PROTOTYPE (throwaway): Screen 3 in Style A - Shift Cash Reconciliation, POS Barcode Scan, Hold Bill, Loyalty Points, VAT & QR Webhook Sandbox -->
<script setup>
import { computed, reactive, ref } from 'vue';
import AppShellA from './AppShellA.vue';
import {
  addAuditLog,
  adjustInventory,
  currentStore,
  formatVnd,
  getWarehouseStock,
  nowStamp,
  protoState,
} from './store';

defineProps({
  remainingText: { type: String, required: true },
});
const emit = defineEmits(['logout']);

const scanInput = ref('');
const customerPhone = ref('');
const discountPercent = ref(0);
const redeemPoints = ref(false);
const paymentMethod = ref('CASH'); // 'CASH' | 'QR'
const cashGiven = ref(150000);
const qrOrderCode = ref('MC-QR-8821');
const qrWebhookStatus = ref('PENDING'); // 'PENDING' | 'PAID'
const posNotice = ref('');
const posError = ref(false);

// Panel Mở / Kết ca & Kiểm quỹ tiền mặt (Feature 8)
const showShiftPanel = ref(false);
const actualCashCounted = ref(2485000);
const newShiftOpeningCash = ref(2000000);

// Tạo nhanh hội viên tại quầy (Feature 7)
const showQuickMember = ref(false);
const quickMember = reactive({ fullName: '', phone: '' });

const activeWhId = computed(() => protoState.activeShift.warehouseId || 2);

const matchedCustomer = computed(() => {
  const q = customerPhone.value.trim();
  if (!q) return null;
  return (
    protoState.customers.find(
      (c) => c.phone.includes(q) || c.fullName.toLowerCase().includes(q.toLowerCase())
    ) || null
  );
});

const cartLines = computed(() =>
  protoState.cart
    .map((item) => {
      const sku = protoState.skus.find((s) => s.id === item.skuId);
      if (!sku) return null;
      const stock = getWarehouseStock(activeWhId.value, item.skuId);
      const lineSub = sku.unitPrice * item.quantity;
      const lineVat = Math.round((lineSub * (sku.vatRate || 8)) / 100);
      return {
        skuId: item.skuId,
        code: sku.code,
        name: sku.productName,
        variant: sku.variant,
        unit: sku.unit,
        vatRate: sku.vatRate || 8,
        unitPrice: sku.unitPrice,
        quantity: item.quantity,
        stock,
        lineTotal: lineSub,
        lineVat,
      };
    })
    .filter(Boolean)
);

const totalItems = computed(() => cartLines.value.reduce((s, l) => s + l.quantity, 0));
const subtotal = computed(() => cartLines.value.reduce((s, l) => s + l.lineTotal, 0));
const vatAmount = computed(() => cartLines.value.reduce((s, l) => s + l.lineVat, 0));

const pointsUsed = computed(() => {
  if (!redeemPoints.value || !matchedCustomer.value) return 0;
  return Math.min(matchedCustomer.value.points, Math.floor(subtotal.value / 1000));
});

const discountAmount = computed(() => {
  const pct = Math.min(50, Math.max(0, Number(discountPercent.value || 0)));
  const pctVal = Math.round((subtotal.value * pct) / 100);
  return pctVal + pointsUsed.value * 1000;
});

const grandTotal = computed(() =>
  Math.max(0, subtotal.value - discountAmount.value + vatAmount.value)
);

const changeAmount = computed(() => Number(cashGiven.value || 0) - grandTotal.value);

const theoreticalDrawerCash = computed(
  () => protoState.activeShift.openingCash + protoState.activeShift.cashSales
);
const drawerDiff = computed(
  () => Number(actualCashCounted.value || 0) - theoreticalDrawerCash.value
);

function addSkuToCart(sku) {
  posNotice.value = '';
  posError.value = false;
  if (!sku.active) {
    posError.value = true;
    posNotice.value = `Mã hàng "${sku.productName}" đang tạm ngừng kinh doanh.`;
    return;
  }
  const stock = getWarehouseStock(activeWhId.value, sku.id);
  const existing = protoState.cart.find((c) => c.skuId === sku.id);
  const currentQty = existing ? existing.quantity : 0;
  if (currentQty + 1 > stock) {
    posError.value = true;
    posNotice.value = `Tồn tại ${currentStore.value.code} của "${sku.productName}" chỉ còn ${stock} ${sku.unit.toLowerCase()}.`;
    return;
  }
  if (existing) existing.quantity += 1;
  else protoState.cart.push({ skuId: sku.id, quantity: 1 });
  qrWebhookStatus.value = 'PENDING';
  protoState.lastActionNote = `Quét mã ${sku.code} (+1)`;
}

function handleScanSubmit() {
  const q = scanInput.value.trim().toLowerCase();
  if (!q) return;
  const found = protoState.skus.find(
    (s) =>
      s.code.toLowerCase() === q ||
      s.code.includes(q) ||
      s.productName.toLowerCase().includes(q)
  );
  if (!found) {
    posError.value = true;
    posNotice.value = `Không nhận diện được mã hàng "${scanInput.value.trim()}".`;
    return;
  }
  addSkuToCart(found);
  scanInput.value = '';
}

function changeQty(skuId, delta) {
  posNotice.value = '';
  posError.value = false;
  const idx = protoState.cart.findIndex((c) => c.skuId === skuId);
  if (idx === -1) return;
  const next = protoState.cart[idx].quantity + delta;
  if (next <= 0) {
    protoState.cart.splice(idx, 1);
    return;
  }
  const stock = getWarehouseStock(activeWhId.value, skuId);
  if (next > stock) {
    posError.value = true;
    posNotice.value = `Số lượng vượt quá tồn kho tại quầy (${stock}).`;
    return;
  }
  protoState.cart[idx].quantity = next;
  qrWebhookStatus.value = 'PENDING';
}

function removeLine(skuId) {
  const idx = protoState.cart.findIndex((c) => c.skuId === skuId);
  if (idx !== -1) protoState.cart.splice(idx, 1);
}

// Giữ đơn tạm & gọi lại đơn nháp (Feature 6)
function holdCurrentBill() {
  if (!protoState.cart.length) {
    posError.value = true;
    posNotice.value = 'Giỏ hàng đang trống, không thể lưu đơn tạm.';
    return;
  }
  const now = new Date();
  const hhmm = `${String(now.getHours()).padStart(2, '0')}:${String(now.getMinutes()).padStart(2, '0')}`;
  protoState.heldBills.unshift({
    id: Date.now(),
    label: `Đơn tạm #${protoState.heldBills.length + 1} (${matchedCustomer.value ? matchedCustomer.value.fullName : 'Khách lẻ'})`,
    savedAt: hhmm,
    customerPhone: customerPhone.value,
    items: protoState.cart.map((x) => ({ ...x })),
  });
  protoState.cart.splice(0, protoState.cart.length);
  customerPhone.value = '';
  posError.value = false;
  posNotice.value = 'Đã cất đơn hàng tạm để phục vụ khách kế tiếp.';
  protoState.lastActionNote = 'Đã lưu đơn tạm (Hold Bill)';
}

function recallHeldBill(bill) {
  protoState.cart.splice(0, protoState.cart.length, ...bill.items.map((x) => ({ ...x })));
  customerPhone.value = bill.customerPhone || '';
  const idx = protoState.heldBills.findIndex((b) => b.id === bill.id);
  if (idx !== -1) protoState.heldBills.splice(idx, 1);
  posError.value = false;
  posNotice.value = `Đã gọi lại ${bill.label}.`;
  protoState.lastActionNote = `Gọi lại ${bill.label}`;
}

function createQuickCustomer() {
  const name = quickMember.fullName.trim();
  const phone = quickMember.phone.trim();
  if (!name || phone.length < 9) {
    posError.value = true;
    posNotice.value = 'Nhập họ tên và số điện thoại hợp lệ (từ 9 chữ số) để đăng ký hội viên.';
    return;
  }
  if (protoState.customers.some((c) => c.phone === phone)) {
    customerPhone.value = phone;
    showQuickMember.value = false;
    return;
  }
  protoState.customers.unshift({
    id: Date.now(),
    fullName: name,
    phone,
    points: 0,
    totalSpent: 0,
  });
  customerPhone.value = phone;
  quickMember.fullName = '';
  quickMember.phone = '';
  showQuickMember.value = false;
  posError.value = false;
  posNotice.value = `Đã tạo thẻ hội viên cho ${name} (${phone}).`;
}

function selectMethod(method) {
  paymentMethod.value = method;
  posNotice.value = '';
  posError.value = false;
  if (method === 'QR') {
    generateQr();
  }
}

function generateQr() {
  const suffix = String(Math.floor(1000 + Math.random() * 9000));
  qrOrderCode.value = `MC-QR-${suffix}`;
  qrWebhookStatus.value = 'PENDING';
  protoState.lastActionNote = `Tạo mã VietQR động ${qrOrderCode.value}`;
}

function simulateQrWebhookPaid() {
  if (!cartLines.value.length) {
    posError.value = true;
    posNotice.value = 'Chưa có mặt hàng nào trong hóa đơn.';
    return;
  }
  qrWebhookStatus.value = 'PAID';
  completeCheckout(true);
}

function completeCheckout(fromWebhook = false) {
  if (protoState.activeShift.status !== 'OPEN') {
    posError.value = true;
    posNotice.value = 'Ca làm việc đang đóng. Vui lòng mở ca mới trước khi xuất hóa đơn.';
    return;
  }
  if (!cartLines.value.length) {
    posError.value = true;
    posNotice.value = 'Chưa có mặt hàng nào trong hóa đơn.';
    return;
  }
  if (paymentMethod.value === 'CASH' && changeAmount.value < 0) {
    posError.value = true;
    posNotice.value = 'Tiền khách đưa chưa đủ tổng thanh toán.';
    return;
  }

  for (const line of cartLines.value) {
    adjustInventory(activeWhId.value, line.skuId, -line.quantity);
  }

  const paidTotal = grandTotal.value;
  const earnedPoints = Math.floor(paidTotal / 100000);
  if (matchedCustomer.value) {
    matchedCustomer.value.points = Math.max(0, matchedCustomer.value.points - pointsUsed.value) + earnedPoints;
    matchedCustomer.value.totalSpent += paidTotal;
  }

  if (paymentMethod.value === 'QR') {
    protoState.activeShift.qrSales += paidTotal;
  } else {
    protoState.activeShift.cashSales += paidTotal;
  }

  const nextNum = 43 + protoState.invoices.length;
  const invCode = `HD-20261205-0${nextNum}`;
  const methodLabel =
    paymentMethod.value === 'QR'
      ? `Chuyển khoản QR (${qrOrderCode.value})`
      : 'Tiền mặt';

  const newInvoice = {
    id: 1000 + nextNum,
    code: invCode,
    warehouseCode: currentStore.value.code,
    employeeName: protoState.currentUser.fullName,
    customerName: matchedCustomer.value ? matchedCustomer.value.fullName : 'Khách lẻ',
    customerPhone: matchedCustomer.value ? matchedCustomer.value.phone : '',
    createdAt: nowStamp(),
    method: methodLabel,
    status: 'PAID',
    subtotal: subtotal.value,
    discountAmount: discountAmount.value,
    pointsRedeemed: pointsUsed.value,
    vatAmount: vatAmount.value,
    total: paidTotal,
    lines: cartLines.value.map((l) => ({
      name: `${l.name} (${l.unit})`,
      qty: l.quantity,
      unitPrice: l.unitPrice,
      lineTotal: l.lineTotal,
    })),
  };

  protoState.invoices.unshift(newInvoice);
  protoState.receiptModalInvoice = newInvoice;
  addAuditLog('INVOICE_PAID', invCode, `Thanh toán ${methodLabel} tổng ${formatVnd(paidTotal)} tại ${currentStore.value.code}`);

  protoState.cart.splice(0, protoState.cart.length);
  discountPercent.value = 0;
  redeemPoints.value = false;
  customerPhone.value = '';
  qrWebhookStatus.value = 'PENDING';
  posError.value = false;
  posNotice.value = fromWebhook
    ? `Ngân hàng báo đã nhận đủ ${formatVnd(paidTotal)} cho mã ${qrOrderCode.value}. Đã mở phiếu in 80mm.`
    : `Đã chốt hóa đơn ${invCode} (${formatVnd(paidTotal)}) và mở phiếu in nhiệt 80mm.`;
  protoState.lastActionNote = `Hoàn tất ${invCode} (${formatVnd(paidTotal)})`;
}

// Đóng ca & mở ca mới (Feature 8)
function closeCurrentShift() {
  const closed = {
    code: protoState.activeShift.code,
    warehouseCode: currentStore.value.code,
    cashierName: protoState.currentUser.fullName,
    closedAt: nowStamp(),
    openingCash: protoState.activeShift.openingCash,
    cashSales: protoState.activeShift.cashSales,
    qrSales: protoState.activeShift.qrSales,
    actualCash: Number(actualCashCounted.value || 0),
    diff: drawerDiff.value,
  };
  protoState.shiftHistory.unshift(closed);
  protoState.activeShift.status = 'CLOSED';
  addAuditLog(
    'SHIFT_CLOSE',
    closed.code,
    `Kết ca tại ${closed.warehouseCode}: Lý thuyết ${formatVnd(theoreticalDrawerCash.value)}, thực đếm ${formatVnd(closed.actualCash)}, chênh lệch ${formatVnd(closed.diff)}`
  );
  posError.value = false;
  posNotice.value = `Đã chốt sổ kết ca ${closed.code} (chênh lệch két: ${formatVnd(closed.diff)}).`;
  protoState.lastActionNote = `Đã kết ca ${closed.code}`;
}

function openNewShift() {
  const suffix = Math.floor(10 + Math.random() * 89);
  protoState.activeShift.code = `CA-20261205-S${suffix}`;
  protoState.activeShift.cashierName = protoState.currentUser.fullName;
  protoState.activeShift.openedAt = nowStamp();
  protoState.activeShift.openingCash = Number(newShiftOpeningCash.value || 2000000);
  protoState.activeShift.cashSales = 0;
  protoState.activeShift.qrSales = 0;
  protoState.activeShift.status = 'OPEN';
  actualCashCounted.value = protoState.activeShift.openingCash;
  addAuditLog('SHIFT_OPEN', protoState.activeShift.code, `Mở ca mới tại ${currentStore.value.code}, tiền đầu ca ${formatVnd(protoState.activeShift.openingCash)}`);
  showShiftPanel.value = false;
  posNotice.value = `Đã mở ca mới ${protoState.activeShift.code}.`;
}

const qrCells = computed(() => {
  const seed = qrOrderCode.value || 'MC-QR-0000';
  const cells = [];
  for (let r = 0; r < 11; r++) {
    for (let c = 0; c < 11; c++) {
      const isCorner = (r < 3 && c < 3) || (r < 3 && c > 7) || (r > 7 && c < 3);
      const codeChar = seed.charCodeAt((r * 11 + c) % seed.length);
      const filled = isCorner || (codeChar + r * 7 + c * 13) % 3 === 0;
      cells.push({ key: `${r}-${c}`, x: c * 10, y: r * 10, filled });
    }
  }
  return cells;
});
</script>

<template>
  <AppShellA
    title="Ca trực &amp; Bán hàng tại quầy (POS)"
    subtitle="Quét mã vạch SKU, giữ đơn tạm, tích điểm hội viên, nhận báo có QR tự động và kiểm quỹ tiền mặt cuối ca."
    :remaining-text="remainingText"
    @logout="emit('logout')"
  >
    <template #actions>
      <select
        v-model.number="protoState.activeShift.warehouseId"
        class="pos-wh-select"
        aria-label="Chọn cửa hàng đang đứng quầy"
      >
        <option
          v-for="w in protoState.warehouses.filter((x) => x.type === 'RETAIL')"
          :key="w.id"
          :value="w.id"
        >
          Quầy: {{ w.code }} ({{ w.name }})
        </option>
      </select>
      <button type="button" class="pos-shift-btn" @click="showShiftPanel = !showShiftPanel">
        {{ showShiftPanel ? 'Ẩn bảng kiểm quỹ ca' : `Kiểm quỹ & Kết ca (${protoState.activeShift.code})` }}
      </button>
    </template>

    <!-- Bảng Mở ca / Kết ca & Kiểm quỹ tiền mặt (Feature 8) -->
    <section v-if="showShiftPanel" class="pos-shift-panel" aria-label="Đối soát két tiền mặt theo ca">
      <div class="pos-shift-kpis pos-tabular">
        <div>
          <span>Mã ca &amp; Trạng thái</span>
          <strong>{{ protoState.activeShift.code }} ({{ protoState.activeShift.status === 'OPEN' ? 'Đang mở' : 'Đã chốt' }})</strong>
        </div>
        <div>
          <span>Tiền mặt đầu ca</span>
          <strong>{{ formatVnd(protoState.activeShift.openingCash) }}</strong>
        </div>
        <div>
          <span>Thu tiền mặt trong ca</span>
          <strong>{{ formatVnd(protoState.activeShift.cashSales) }}</strong>
        </div>
        <div>
          <span>Doanh thu QR trong ca</span>
          <strong>{{ formatVnd(protoState.activeShift.qrSales) }}</strong>
        </div>
        <div>
          <span>Tiền mặt lý thuyết tại két</span>
          <strong class="pos-blue">{{ formatVnd(theoreticalDrawerCash) }}</strong>
        </div>
      </div>

      <div v-if="protoState.activeShift.status === 'OPEN'" class="pos-shift-close-row">
        <div class="pos-field-inline">
          <label for="sh-counted">Tiền mặt thực đếm cuối ca (VNĐ)</label>
          <input id="sh-counted" v-model.number="actualCashCounted" type="number" step="1000" class="pos-tabular" />
        </div>
        <div class="pos-diff-readout pos-tabular">
          Chênh lệch:
          <strong :class="drawerDiff === 0 ? 'pos-ok-txt' : 'pos-neg'">
            {{ drawerDiff > 0 ? '+' : '' }}{{ formatVnd(drawerDiff) }}
          </strong>
        </div>
        <button type="button" class="pos-scan-btn" @click="closeCurrentShift">Chốt sổ &amp; Kết ca</button>
      </div>

      <div v-else class="pos-shift-close-row">
        <div class="pos-field-inline">
          <label for="sh-open-cash">Tiền mặt đầu ca mới (VNĐ)</label>
          <input id="sh-open-cash" v-model.number="newShiftOpeningCash" type="number" step="50000" class="pos-tabular" />
        </div>
        <button type="button" class="pos-scan-btn" @click="openNewShift">Mở ca bán hàng mới</button>
      </div>
    </section>

    <div class="pos-grid">
      <!-- Cột trái: Quét mã hàng, Giữ đơn tạm & Bảng giỏ hàng -->
      <section class="pos-scan-col" aria-label="Quét mã hàng và giỏ hàng">
        <form class="pos-scan-bar" @submit.prevent="handleScanSubmit">
          <input
            v-model="scanInput"
            type="text"
            placeholder="Quét mã vạch SKU hoặc nhập tên hàng (ví dụ: 8934588012112)"
            aria-label="Mã vạch hoặc tên mặt hàng"
          />
          <button type="submit" class="pos-scan-btn">Nhận diện mã</button>
          <button type="button" class="pos-hold-btn" @click="holdCurrentBill">Giữ đơn tạm</button>
        </form>

        <div v-if="protoState.heldBills.length" class="pos-held-bar">
          <span>Đơn nháp đang giữ ({{ protoState.heldBills.length }}):</span>
          <button
            v-for="hb in protoState.heldBills"
            :key="hb.id"
            type="button"
            class="pos-held-pill"
            @click="recallHeldBill(hb)"
          >
            Gọi lại {{ hb.label }} - {{ hb.savedAt }}
          </button>
        </div>

        <div class="pos-quick-picks">
          <span class="pos-quick-label">Chọn nhanh mặt hàng tại kệ ({{ currentStore.code }}):</span>
          <div class="pos-quick-list">
            <button
              v-for="sku in protoState.skus.filter((s) => s.active)"
              :key="sku.id"
              type="button"
              class="pos-sku-pill"
              @click="addSkuToCart(sku)"
            >
              <span>{{ sku.productName }}</span>
              <strong class="pos-tabular">{{ formatVnd(sku.unitPrice) }}</strong>
            </button>
          </div>
        </div>

        <p v-if="posNotice" role="status" :class="['pos-alert', posError ? 'pos-alert-err' : 'pos-alert-ok']">
          {{ posNotice }}
        </p>

        <div class="pos-table-wrap">
          <table class="pos-table">
            <thead>
              <tr>
                <th>Mặt hàng &amp; mã SKU</th>
                <th class="pos-right">Đơn giá</th>
                <th class="pos-center">VAT</th>
                <th class="pos-center">Số lượng</th>
                <th class="pos-right">Thành tiền</th>
                <th class="pos-center">Xóa</th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="!cartLines.length">
                <td colspan="6" class="pos-empty">
                  Chưa có mặt hàng nào. Quét mã SKU ở ô phía trên hoặc chọn mặt hàng mẫu để lập hóa đơn.
                </td>
              </tr>
              <tr v-for="line in cartLines" :key="line.skuId">
                <td>
                  <div class="pos-item-name">{{ line.name }}</div>
                  <div class="pos-item-meta pos-tabular">
                    SKU: {{ line.code }} | {{ line.variant }} (Tồn quầy: {{ line.stock }})
                  </div>
                </td>
                <td class="pos-right pos-tabular">{{ formatVnd(line.unitPrice) }}</td>
                <td class="pos-center pos-tabular">{{ line.vatRate }}%</td>
                <td class="pos-center">
                  <div class="pos-qty-ctrl">
                    <button type="button" aria-label="Giảm số lượng" @click="changeQty(line.skuId, -1)">-</button>
                    <span class="pos-tabular">{{ line.quantity }}</span>
                    <button type="button" aria-label="Tăng số lượng" @click="changeQty(line.skuId, 1)">+</button>
                  </div>
                </td>
                <td class="pos-right pos-line-total pos-tabular">{{ formatVnd(line.lineTotal) }}</td>
                <td class="pos-center">
                  <button type="button" class="pos-del-btn" @click="removeLine(line.skuId)">Bỏ</button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <!-- Cột phải: Hội viên, VAT, Chiết khấu & Thanh toán -->
      <aside class="pos-pay-col" aria-label="Thanh toán hóa đơn">
        <div class="pos-field">
          <div class="pos-lbl-row">
            <label for="pos-cust">Khách hàng hội viên</label>
            <button type="button" class="pos-text-btn" @click="showQuickMember = !showQuickMember">
              {{ showQuickMember ? 'Đóng tạo mới' : '+ Tạo hội viên nhanh' }}
            </button>
          </div>
          <input
            id="pos-cust"
            v-model="customerPhone"
            type="text"
            placeholder="Nhập SĐT (thử: 0903128456) hoặc tên khách"
          />
          <div class="pos-cust-match">
            <template v-if="matchedCustomer">
              Hội viên: <strong>{{ matchedCustomer.fullName }}</strong> (Đang có
              <strong class="pos-tabular">{{ matchedCustomer.points }} điểm</strong>)
            </template>
            <template v-else>Mặc định: Khách lẻ tại quầy (100.000 ₫ = +1 điểm khi có thẻ)</template>
          </div>
        </div>

        <form v-if="showQuickMember" class="pos-quick-member" @submit.prevent="createQuickCustomer">
          <input v-model="quickMember.fullName" placeholder="Họ tên khách hàng" required />
          <input v-model="quickMember.phone" placeholder="Số điện thoại" required class="pos-tabular" />
          <button type="submit">Lưu thẻ</button>
        </form>

        <div class="pos-discount-grid">
          <div class="pos-field">
            <label for="pos-disc">Chiết khấu hóa đơn (%)</label>
            <input id="pos-disc" v-model.number="discountPercent" type="number" min="0" max="50" class="pos-tabular" />
          </div>
          <div class="pos-points-toggle">
            <label>
              <input v-model="redeemPoints" type="checkbox" :disabled="!matchedCustomer || !matchedCustomer.points" />
              <span>Đổi điểm (1 điểm = 1.000 ₫)</span>
            </label>
          </div>
        </div>

        <dl class="pos-totals pos-tabular">
          <div class="pos-total-row">
            <dt>Tạm tính ({{ totalItems }} đơn vị)</dt>
            <dd>{{ formatVnd(subtotal) }}</dd>
          </div>
          <div v-if="discountAmount > 0" class="pos-total-row">
            <dt>Chiết khấu &amp; Đổi điểm</dt>
            <dd class="pos-neg">-{{ formatVnd(discountAmount) }}</dd>
          </div>
          <div class="pos-total-row">
            <dt>Thuế GTGT (VAT 8% / 10%)</dt>
            <dd>{{ formatVnd(vatAmount) }}</dd>
          </div>
          <div class="pos-total-row pos-grand-row">
            <dt>Tổng thanh toán</dt>
            <dd>{{ formatVnd(grandTotal) }}</dd>
          </div>
        </dl>

        <div class="pos-method-tabs" role="tablist" aria-label="Hình thức thanh toán">
          <button
            type="button"
            role="tab"
            :aria-selected="paymentMethod === 'CASH'"
            :class="['pos-m-tab', { 'pos-m-active': paymentMethod === 'CASH' }]"
            @click="selectMethod('CASH')"
          >
            Tiền mặt
          </button>
          <button
            type="button"
            role="tab"
            :aria-selected="paymentMethod === 'QR'"
            :class="['pos-m-tab', { 'pos-m-active': paymentMethod === 'QR' }]"
            @click="selectMethod('QR')"
          >
            Chuyển khoản VietQR
          </button>
        </div>

        <!-- Tiền mặt -->
        <div v-if="paymentMethod === 'CASH'" class="pos-pay-box">
          <div class="pos-field">
            <label for="pos-cash">Tiền khách đưa (VNĐ)</label>
            <input id="pos-cash" v-model.number="cashGiven" type="number" step="1000" min="0" class="pos-tabular" />
          </div>

          <div class="pos-denoms">
            <button type="button" @click="cashGiven = grandTotal">Đủ tiền</button>
            <button type="button" class="pos-tabular" @click="cashGiven = 100000">100.000</button>
            <button type="button" class="pos-tabular" @click="cashGiven = 200000">200.000</button>
            <button type="button" class="pos-tabular" @click="cashGiven = 500000">500.000</button>
          </div>

          <div class="pos-change-row">
            <span>{{ changeAmount >= 0 ? 'Tiền thừa trả khách' : 'Khách đưa còn thiếu' }}</span>
            <strong :class="['pos-tabular', changeAmount < 0 ? 'pos-neg' : 'pos-pos']">
              {{ formatVnd(Math.abs(changeAmount)) }}
            </strong>
          </div>

          <button type="button" class="pos-confirm-btn" @click="completeCheckout(false)">
            Hoàn tất thu tiền &amp; In phiếu 80mm
          </button>
        </div>

        <!-- Chuyển khoản QR -->
        <div v-else class="pos-pay-box">
          <div class="pos-qr-panel">
            <svg viewBox="0 0 110 110" class="pos-qr-svg" role="img" aria-label="Mã QR thanh toán">
              <rect width="110" height="110" fill="#ffffff" />
              <rect
                v-for="cell in qrCells"
                v-show="cell.filled"
                :key="cell.key"
                :x="cell.x"
                :y="cell.y"
                width="8.5"
                height="8.5"
                fill="#01183f"
              />
            </svg>
            <div class="pos-qr-meta">
              <div class="pos-qr-code pos-tabular">{{ qrOrderCode }} ({{ qrWebhookStatus === 'PAID' ? 'Đã nhận tiền' : 'Chờ khách quét' }})</div>
              <div class="pos-qr-amt pos-tabular">{{ formatVnd(grandTotal) }}</div>
              <p>Hóa đơn tự động chốt ngay khi ngân hàng báo nhận đủ tiền.</p>
              <button type="button" class="pos-regen-btn" @click="generateQr">Đổi mã QR mới</button>
            </div>
          </div>

          <button type="button" class="pos-confirm-btn" @click="simulateQrWebhookPaid">
            Thử nghiệm: Báo khách đã chuyển khoản
          </button>
        </div>
      </aside>
    </div>
  </AppShellA>
</template>

<style scoped>
.pos-tabular { font-variant-numeric: tabular-nums; }
.pos-wh-select {
  height: 38px;
  padding: 0 12px;
  border: 1px solid #cbd5e1;
  border-radius: 7px;
  background: #ffffff !important;
  color: #01183f !important;
  font-size: 12px;
  font-weight: 600;
}
.pos-shift-btn {
  height: 38px;
  padding: 0 13px;
  border: 1px solid #cbd5e1;
  border-radius: 7px;
  background: #f8fafc;
  color: #01183f;
  font-size: 12px;
  font-weight: 600;
}
.pos-shift-btn:hover { border-color: #0059fd; color: #0059fd; }
.pos-shift-panel {
  margin-bottom: 22px;
  padding: 16px 18px;
  border: 1px solid #cbd5e1;
  border-radius: 8px;
  background: #f8fafc;
}
.pos-shift-kpis {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(160px, 1fr));
  gap: 12px;
  padding-bottom: 14px;
  border-bottom: 1px solid #e2e8f0;
}
.pos-shift-kpis span { display: block; font-size: 12px; color: #475569; }
.pos-shift-kpis strong { display: block; margin-top: 3px; font-size: 14px; color: #01183f; }
.pos-blue { color: #0059fd !important; }
.pos-ok-txt { color: #047857; }
.pos-shift-close-row {
  margin-top: 14px;
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  gap: 14px;
}
.pos-field-inline label { display: block; font-size: 12px; font-weight: 600; margin-bottom: 5px; }
.pos-field-inline input {
  height: 40px;
  width: 210px;
  padding: 0 12px;
  border: 1px solid #cbd5e1;
  border-radius: 7px;
  background: #ffffff !important;
  color: #01183f !important;
  font-size: 13px;
}
.pos-diff-readout { font-size: 13px; padding-bottom: 10px; }

.pos-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.55fr) minmax(310px, 1fr);
  gap: 28px;
  align-items: start;
}
.pos-scan-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.pos-scan-bar input {
  flex: 1;
  min-width: 220px;
  height: 44px;
  padding: 0 14px;
  border: 1px solid #cbd5e1;
  border-radius: 8px;
  font-size: 14px;
  background: #ffffff !important;
  color: #01183f !important;
}
.pos-scan-btn {
  height: 44px;
  padding: 0 16px;
  border: 0;
  border-radius: 8px;
  background: #0059fd;
  color: #ffffff;
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
}
.pos-scan-btn:hover { background: #0047cc; }
.pos-hold-btn {
  height: 44px;
  padding: 0 14px;
  border: 1px solid #cbd5e1;
  border-radius: 8px;
  background: #ffffff;
  color: #01183f;
  font-size: 13px;
  font-weight: 600;
}
.pos-hold-btn:hover { border-color: #0059fd; color: #0059fd; }
.pos-held-bar {
  margin-top: 10px;
  padding: 9px 12px;
  border-radius: 7px;
  background: #eff6ff;
  border: 1px solid #bfdbfe;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  font-size: 12px;
}
.pos-held-pill {
  border: 1px solid #0059fd;
  background: #ffffff;
  color: #0059fd;
  border-radius: 6px;
  padding: 4px 10px;
  font-size: 12px;
  font-weight: 600;
}
.pos-quick-picks { margin-top: 12px; }
.pos-quick-label { display: block; font-size: 12px; color: #475569; margin-bottom: 7px; }
.pos-quick-list { display: flex; flex-wrap: wrap; gap: 6px; }
.pos-sku-pill {
  border: 1px solid #cbd5e1;
  background: #f8fafc;
  color: #01183f;
  padding: 6px 10px;
  border-radius: 7px;
  font-size: 12px;
  display: inline-flex;
  align-items: center;
  gap: 8px;
}
.pos-sku-pill:hover { border-color: #0059fd; background: #eff6ff; }
.pos-sku-pill strong { color: #0059fd; }
.pos-alert {
  margin: 12px 0 0;
  padding: 10px 13px;
  border-radius: 8px;
  font-size: 12px;
}
.pos-alert-err { background: #fef2f2; border: 1px solid #fecaca; color: #991b1b; }
.pos-alert-ok { background: #eff6ff; border: 1px solid #bfdbfe; color: #1e3a8a; }
.pos-table-wrap {
  margin-top: 14px;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  overflow-x: auto;
}
.pos-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
  text-align: left;
}
.pos-table th {
  background: #f8fafc;
  color: #091e3a;
  font-size: 12px;
  font-weight: 600;
  padding: 10px 12px;
  border-bottom: 1px solid #e2e8f0;
}
.pos-table td {
  padding: 11px 12px;
  border-bottom: 1px solid #f1f5f9;
  vertical-align: middle;
}
.pos-table tbody tr:last-child td { border-bottom: 0; }
.pos-empty { text-align: center; padding: 30px 16px !important; color: #64748b; font-size: 13px; }
.pos-item-name { font-weight: 600; color: #01183f; }
.pos-item-meta { font-size: 12px; color: #64748b; margin-top: 2px; }
.pos-right { text-align: right; }
.pos-center { text-align: center; }
.pos-line-total { font-weight: 700; color: #01183f; }
.pos-qty-ctrl {
  display: inline-flex;
  align-items: center;
  border: 1px solid #cbd5e1;
  border-radius: 6px;
  overflow: hidden;
}
.pos-qty-ctrl button {
  width: 27px;
  height: 27px;
  border: 0;
  background: #f8fafc;
  font-weight: 700;
  color: #01183f;
}
.pos-qty-ctrl span { min-width: 28px; text-align: center; font-weight: 600; font-size: 13px; }
.pos-del-btn { border: 0; background: none; color: #b91c1c; font-size: 12px; font-weight: 600; }

.pos-pay-col { border-left: 1px solid #e2e8f0; padding-left: 24px; min-width: 0; }
.pos-lbl-row { display: flex; justify-content: space-between; align-items: center; margin-bottom: 5px; }
.pos-lbl-row label { margin-bottom: 0 !important; }
.pos-text-btn { border: 0; background: none; padding: 0; font-size: 12px; font-weight: 600; color: #0059fd; }
.pos-field label { display: block; font-size: 12px; font-weight: 600; color: #01183f; margin-bottom: 5px; }
.pos-field input[type="text"],
.pos-field input[type="number"] {
  width: 100%;
  min-width: 0;
  height: 40px;
  padding: 0 12px;
  border: 1px solid #cbd5e1;
  border-radius: 7px;
  font-size: 13px;
  background: #ffffff !important;
  color: #01183f !important;
}
.pos-cust-match { margin-top: 5px; font-size: 12px; color: #475569; }
.pos-quick-member {
  margin-top: 8px;
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) auto;
  gap: 6px;
}
.pos-quick-member input {
  width: 100%;
  min-width: 0;
  height: 36px;
  padding: 0 9px;
  border: 1px solid #cbd5e1;
  border-radius: 6px;
  font-size: 12px;
  background: #ffffff !important;
  color: #01183f !important;
}
.pos-quick-member button {
  height: 36px;
  padding: 0 10px;
  border: 0;
  border-radius: 6px;
  background: #0059fd;
  color: #ffffff;
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
}
.pos-discount-grid {
  margin-top: 12px;
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
  align-items: end;
}
.pos-points-toggle label {
  display: flex;
  align-items: center;
  gap: 7px;
  height: 40px;
  font-size: 12px;
  font-weight: 600;
  color: #01183f;
}
.pos-points-toggle input[type="checkbox"] {
  width: 16px;
  height: 16px;
  accent-color: #0059fd;
}
.pos-totals {
  margin: 14px 0;
  padding: 12px 0;
  border-top: 1px solid #e2e8f0;
  border-bottom: 1px solid #e2e8f0;
}
.pos-total-row {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  font-size: 13px;
  padding: 3px 0;
}
.pos-total-row dt { color: #475569; }
.pos-total-row dd { margin: 0; font-weight: 600; }
.pos-grand-row { margin-top: 6px; font-size: 16px; }
.pos-grand-row dt { font-weight: 700; color: #01183f; }
.pos-grand-row dd { font-size: 20px; font-weight: 700; color: #0059fd; }
.pos-method-tabs {
  display: grid;
  grid-template-columns: 1fr 1fr;
  border: 1px solid #cbd5e1;
  border-radius: 8px;
  padding: 3px;
  background: #f8fafc;
}
.pos-m-tab {
  border: 0;
  background: transparent;
  padding: 8px 10px;
  border-radius: 6px;
  font-size: 12px;
  font-weight: 600;
  color: #475569;
}
.pos-m-active {
  background: #ffffff;
  color: #0059fd;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.08);
}
.pos-pay-box { margin-top: 14px; }
.pos-denoms {
  margin-top: 8px;
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 6px;
}
.pos-denoms button {
  border: 1px solid #cbd5e1;
  background: #ffffff;
  border-radius: 6px;
  padding: 6px 4px;
  font-size: 12px;
  font-weight: 600;
  color: #01183f;
}
.pos-denoms button:hover { border-color: #0059fd; color: #0059fd; }
.pos-change-row {
  margin-top: 12px;
  padding: 10px 0;
  border-top: 1px solid #e2e8f0;
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  font-size: 13px;
}
.pos-pos { color: #091e3a; font-size: 16px; }
.pos-neg { color: #b91c1c; font-weight: 700; }
.pos-qr-panel {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 12px;
  border: 1px solid #bfdbfe;
  background: #eff6ff;
  border-radius: 8px;
}
.pos-qr-svg {
  width: 92px;
  height: 92px;
  padding: 6px;
  background: #ffffff;
  border: 1px solid #93c5fd;
  border-radius: 6px;
  flex-shrink: 0;
}
.pos-qr-meta { min-width: 0; }
.pos-qr-code { font-size: 12px; font-weight: 700; color: #091e3a; }
.pos-qr-amt { font-size: 15px; font-weight: 700; color: #0059fd; margin-top: 2px; }
.pos-qr-meta p { margin: 4px 0 6px; font-size: 12px; line-height: 1.4; color: #475569; }
.pos-regen-btn { border: 0; background: none; padding: 0; font-size: 12px; font-weight: 600; color: #0059fd; }
.pos-confirm-btn {
  margin-top: 12px;
  width: 100%;
  height: 44px;
  border: 0;
  border-radius: 8px;
  background: #0059fd;
  color: #ffffff;
  font-size: 13px;
  font-weight: 600;
}
.pos-confirm-btn:hover { background: #0047cc; }
@media (max-width: 1060px) {
  .pos-grid { grid-template-columns: 1fr; }
  .pos-pay-col {
    border-left: 0;
    border-top: 1px solid #e2e8f0;
    padding-left: 0;
    padding-top: 22px;
  }
}
</style>
