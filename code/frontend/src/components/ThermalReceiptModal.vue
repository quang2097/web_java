<script setup>
import { computed, nextTick, onMounted, ref, watch } from 'vue';
import { formatDateTime, formatVnd } from '../api/http';
import { useWorkspaceStore } from '../stores/workspace';

const workspace = useWorkspaceStore();
const dialogRef = ref(null);
let pressedOutside = false;

const inv = computed(() => workspace.receiptModalInvoice);

const paymentLabel = computed(() => {
  if (!inv.value) return '';
  const p = inv.value.payment;
  if (!p) return inv.value.status === 'DRAFT' ? 'Đơn nháp (Chưa thu tiền)' : 'Đã thanh toán';
  if (p.method === 'CASH') return 'Tiền mặt tại quầy';
  return p.transferRef ? `Chuyển khoản QR (${p.transferRef})` : 'Chuyển khoản QR';
});

watch(
  inv,
  async (val) => {
    await nextTick();
    const el = dialogRef.value;
    if (!el) return;
    if (val) {
      if (!el.open) el.showModal();
    } else if (el.open) {
      el.close();
    }
  },
  { immediate: true }
);

function onDialogClose() {
  if (dialogRef.value) {
    dialogRef.value.returnValue = '';
  }
  workspace.closeReceiptModal();
}

function isOutsideDialog(event, el) {
  const r = el.getBoundingClientRect();
  return (
    event.clientX < r.left ||
    event.clientX > r.right ||
    event.clientY < r.top ||
    event.clientY > r.bottom
  );
}

// Modern Web Guidance fallback cho trình duyệt chưa hỗ trợ thuộc tính closedby="any"
onMounted(() => {
  const el = dialogRef.value;
  if (!el || 'closedBy' in HTMLDialogElement.prototype) return;
  el.addEventListener('pointerdown', (e) => {
    pressedOutside = isOutsideDialog(e, el);
  });
  el.addEventListener('pointerup', (e) => {
    if (pressedOutside && isOutsideDialog(e, el)) {
      el.close();
    }
  });
});

function printThermal() {
  window.print();
}
</script>

<template>
  <dialog
    ref="dialogRef"
    closedby="any"
    aria-labelledby="thermal-receipt-title"
    class="rc-dialog"
    @close="onDialogClose"
  >
    <div v-if="inv" class="rc-shell">
      <div id="thermal-receipt-print" class="rc-paper">
        <div class="rc-head">
          <img src="/logo-marketchain.png" alt="Market Chain" class="rc-logo" width="128" height="38" />
          <div class="rc-store">
            {{ inv.warehouseCode || 'MAIN' }} - {{ inv.warehouseName || 'Chuỗi Siêu thị Market Chain' }}
          </div>
        </div>

        <div class="rc-divider"></div>
        <h1 id="thermal-receipt-title" class="rc-title">Phiếu thanh toán bán lẻ</h1>

        <dl class="rc-meta mc-tabular">
          <div><dt>Số hóa đơn:</dt><dd>{{ inv.code }}</dd></div>
          <div><dt>Thời gian:</dt><dd>{{ formatDateTime(inv.paidAt || inv.createdAt) }}</dd></div>
          <div><dt>Thu ngân:</dt><dd>{{ inv.cashier }}</dd></div>
          <div v-if="inv.shiftCode"><dt>Ca trực:</dt><dd>{{ inv.shiftCode }}</dd></div>
          <div><dt>Khách hàng:</dt><dd>{{ inv.customerName || 'Khách lẻ' }}</dd></div>
          <div><dt>Thanh toán:</dt><dd>{{ paymentLabel }}</dd></div>
        </dl>

        <div class="rc-divider"></div>

        <table class="rc-table mc-tabular">
          <thead>
            <tr>
              <th>Mặt hàng</th>
              <th class="mc-text-right">SL</th>
              <th class="mc-text-right">Thành tiền</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="ln in inv.lines || []" :key="ln.skuId">
              <td>
                <div class="rc-item-name">{{ ln.name }}</div>
                <small>{{ formatVnd(ln.unitPrice) }} (VAT {{ ln.vatRate ?? 0 }}%)</small>
              </td>
              <td class="mc-text-right">{{ ln.quantity }}</td>
              <td class="mc-text-right">{{ formatVnd(ln.amount) }}</td>
            </tr>
          </tbody>
        </table>

        <div class="rc-divider"></div>

        <dl class="rc-sum mc-tabular">
          <div>
            <dt>Tạm tính:</dt>
            <dd>{{ formatVnd(inv.subtotal ?? inv.total) }}</dd>
          </div>
          <div v-if="Number(inv.discountAmount || 0) > 0">
            <dt>Chiết khấu / Đổi điểm:</dt>
            <dd>-{{ formatVnd(inv.discountAmount) }}</dd>
          </div>
          <div v-if="Number(inv.vatAmount || 0) > 0">
            <dt>Thuế GTGT (VAT):</dt>
            <dd>{{ formatVnd(inv.vatAmount) }}</dd>
          </div>
          <div class="rc-grand">
            <dt>Tổng thanh toán:</dt>
            <dd>{{ formatVnd(inv.total) }}</dd>
          </div>
          <div v-if="inv.payment && inv.payment.method === 'CASH'">
            <dt>Tiền khách đưa:</dt>
            <dd>{{ formatVnd(inv.payment.received) }}</dd>
          </div>
          <div v-if="inv.payment && inv.payment.method === 'CASH'">
            <dt>Tiền thừa trả khách:</dt>
            <dd>{{ formatVnd(inv.payment.changeAmount) }}</dd>
          </div>
          <div v-if="Number(inv.pointsEarned || 0) > 0">
            <dt>Điểm cộng ca này:</dt>
            <dd>+{{ inv.pointsEarned }} điểm</dd>
          </div>
        </dl>

        <div class="rc-foot">
          Cảm ơn Quý khách đã mua sắm tại Market Chain!
          <span>Quý khách vui lòng kiểm tra hàng và phiếu trước khi rời quầy.</span>
        </div>
      </div>

      <form method="dialog" class="rc-actions">
        <button type="button" class="mc-btn mc-btn-primary" autofocus @click="printThermal">
          In hóa đơn nhiệt (80mm)
        </button>
        <button value="close" class="mc-btn">Đóng phiếu</button>
      </form>
    </div>
  </dialog>
</template>

<style scoped>
.rc-dialog {
  border: 1px solid var(--mc-border);
  border-radius: 10px;
  padding: 18px;
  background: var(--mc-canvas);
  color: var(--mc-ink);
  width: min(380px, calc(100vw - 24px));
  box-shadow: 0 24px 48px rgba(1, 24, 63, 0.32);
}
.rc-shell {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.rc-paper {
  background: #ffffff;
  border: 1px dashed #94a3b8;
  border-radius: 6px;
  padding: 16px 14px;
  color: #000000;
  font-size: 12.5px;
}
.rc-head {
  text-align: center;
}
.rc-logo {
  height: 32px;
  width: auto;
  margin: 0 auto 4px;
  display: block;
}
.rc-store {
  font-weight: 700;
  font-size: 12px;
}
.rc-divider {
  border-top: 1px dashed #94a3b8;
  margin: 10px 0;
}
.rc-title {
  margin: 0 0 8px;
  text-align: center;
  font-size: 14px;
  font-weight: 800;
}
.rc-meta,
.rc-sum {
  margin: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.rc-meta div,
.rc-sum div {
  display: flex;
  justify-content: space-between;
  gap: 8px;
}
.rc-meta dt,
.rc-sum dt {
  color: #334155;
}
.rc-meta dd,
.rc-sum dd {
  margin: 0;
  font-weight: 600;
  text-align: right;
}
.rc-table {
  width: 100%;
  border-collapse: collapse;
}
.rc-table th {
  text-align: left;
  font-size: 11.5px;
  padding-bottom: 6px;
  border-bottom: 1px solid #cbd5e1;
}
.rc-table td {
  padding: 6px 0;
  vertical-align: top;
}
.rc-item-name {
  font-weight: 600;
}
.rc-table small {
  color: #475569;
  font-size: 11px;
}
.rc-grand {
  margin-top: 4px;
  padding-top: 6px;
  border-top: 1px solid #0f172a;
  font-size: 14px;
  font-weight: 800;
}
.rc-foot {
  margin-top: 12px;
  text-align: center;
  font-size: 11.5px;
  font-weight: 600;
}
.rc-foot span {
  display: block;
  margin-top: 2px;
  font-weight: 400;
  color: #475569;
}
.rc-actions {
  display: grid;
  grid-template-columns: 1fr auto;
  gap: 8px;
}
</style>
