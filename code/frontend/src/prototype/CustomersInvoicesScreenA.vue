<!-- PROTOTYPE (throwaway): Screen 6 in Style A - Member Customers Loyalty & Retail Invoices / 80mm Receipt Ledger (Features 7, 8 & 9) -->
<script setup>
import { computed, reactive, ref } from 'vue';
import AppShellA from './AppShellA.vue';
import { addAuditLog, formatVnd, protoState } from './store';

defineProps({
  remainingText: { type: String, required: true },
});
const emit = defineEmits(['logout']);

const searchCust = ref('');
const searchInv = ref('');
const custFeedback = ref('');

const newMember = reactive({
  fullName: '',
  phone: '',
});

const filteredCustomers = computed(() => {
  const q = searchCust.value.trim().toLowerCase();
  return protoState.customers.filter(
    (c) => !q || c.phone.includes(q) || c.fullName.toLowerCase().includes(q)
  );
});

const filteredInvoices = computed(() => {
  const q = searchInv.value.trim().toLowerCase();
  return protoState.invoices.filter(
    (inv) =>
      !q ||
      inv.code.toLowerCase().includes(q) ||
      inv.customerName.toLowerCase().includes(q) ||
      (inv.warehouseCode || '').toLowerCase().includes(q)
  );
});

function registerMember() {
  const name = newMember.fullName.trim();
  const phone = newMember.phone.trim();
  if (!name || phone.length < 9) {
    custFeedback.value = 'Nhập họ tên và số điện thoại hợp lệ (từ 9 chữ số).';
    return;
  }
  if (protoState.customers.some((c) => c.phone === phone)) {
    custFeedback.value = `Số điện thoại ${phone} đã có thẻ hội viên.`;
    return;
  }
  protoState.customers.unshift({
    id: Date.now(),
    fullName: name,
    phone,
    points: 0,
    totalSpent: 0,
  });
  addAuditLog('CUSTOMER_CREATE', phone, `Đăng ký khách hàng hội viên mới: ${name}`);
  custFeedback.value = `Đã cấp thẻ tích điểm hội viên cho ${name} (${phone}).`;
  newMember.fullName = '';
  newMember.phone = '';
}
</script>

<template>
  <AppShellA
    title="Khách hàng Hội viên &amp; Sổ chứng từ Hóa đơn"
    subtitle="Quản lý tích điểm khách hàng thân thiết (100.000 ₫ = 1 điểm), tra cứu lịch sử mua sắm và in lại phiếu nhiệt 80mm."
    :remaining-text="remainingText"
    @logout="emit('logout')"
  >
    <div class="ci-grid">
      <!-- Cột trái: Khách hàng thành viên -->
      <section aria-label="Khách hàng hội viên">
        <h2 class="ci-h2">Đăng ký hội viên tích điểm</h2>
        <form class="ci-form" @submit.prevent="registerMember">
          <input v-model="newMember.fullName" type="text" placeholder="Họ và tên khách hàng" required />
          <input v-model="newMember.phone" type="text" placeholder="Số điện thoại" class="ci-tabular" required />
          <button type="submit" class="ci-primary-btn">Tạo thẻ</button>
        </form>
        <p v-if="custFeedback" class="ci-note">{{ custFeedback }}</p>

        <div class="ci-search-row">
          <input v-model="searchCust" type="text" placeholder="Tìm khách theo SĐT hoặc họ tên..." />
        </div>

        <div class="ci-table-wrap">
          <table class="ci-table">
            <thead>
              <tr>
                <th>Khách hàng &amp; SĐT</th>
                <th class="ci-r">Điểm hiện có</th>
                <th class="ci-r">Tổng chi tiêu</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="c in filteredCustomers" :key="c.id">
                <td>
                  <strong class="ci-strong">{{ c.fullName }}</strong>
                  <span class="ci-sub ci-tabular">{{ c.phone }}</span>
                </td>
                <td class="ci-r ci-tabular"><strong class="ci-blue">{{ c.points }} điểm</strong></td>
                <td class="ci-r ci-tabular">{{ formatVnd(c.totalSpent) }}</td>
              </tr>
            </tbody>
          </table>
        </div>

        <h3 class="ci-h3">Biên bản chốt ca gần nhất ({{ protoState.shiftHistory.length }})</h3>
        <div class="ci-table-wrap">
          <table class="ci-table">
            <thead>
              <tr>
                <th>Mã ca &amp; Quầy</th>
                <th class="ci-r">Tiền mặt thực đếm</th>
                <th class="ci-r">Chênh lệch</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="sh in protoState.shiftHistory" :key="sh.code">
                <td class="ci-tabular">
                  <strong class="ci-strong">{{ sh.code }} ({{ sh.warehouseCode }})</strong>
                  <span class="ci-sub">{{ sh.cashierName }} | {{ sh.closedAt }}</span>
                </td>
                <td class="ci-r ci-tabular">{{ formatVnd(sh.actualCash) }}</td>
                <td class="ci-r ci-tabular">
                  <span :class="sh.diff === 0 ? 'ci-ok' : 'ci-err'">
                    {{ sh.diff > 0 ? '+' : '' }}{{ formatVnd(sh.diff) }}
                  </span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <!-- Cột phải: Sổ chứng từ hóa đơn & Xem phiếu 80mm -->
      <section class="ci-right" aria-label="Sổ chứng từ hóa đơn">
        <div class="ci-head-bar">
          <h2 class="ci-h2">Hóa đơn bán lẻ đã phát hành ({{ filteredInvoices.length }})</h2>
          <input v-model="searchInv" type="text" placeholder="Tìm mã HĐ, khách hàng, cửa hàng..." />
        </div>

        <div class="ci-table-wrap">
          <table class="ci-table">
            <thead>
              <tr>
                <th>Số hóa đơn &amp; Thời gian</th>
                <th>Quầy &amp; Thu ngân</th>
                <th>Khách hàng</th>
                <th>Hình thức thu</th>
                <th class="ci-r">Tổng thanh toán</th>
                <th class="ci-c">Phiếu in 80mm</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="inv in filteredInvoices" :key="inv.id">
                <td class="ci-tabular ci-nowrap">
                  <strong class="ci-strong">{{ inv.code }}</strong>
                  <span class="ci-sub">{{ inv.createdAt }}</span>
                </td>
                <td>
                  <strong class="ci-strong">{{ inv.warehouseCode || 'CH-Q1' }}</strong>
                  <span class="ci-sub">{{ inv.employeeName }}</span>
                </td>
                <td>{{ inv.customerName }}</td>
                <td>{{ inv.method }}</td>
                <td class="ci-r ci-tabular ci-nowrap"><strong class="ci-strong">{{ formatVnd(inv.total) }}</strong></td>
                <td class="ci-c">
                  <button type="button" class="ci-print-btn" @click="protoState.receiptModalInvoice = inv">
                    Xem &amp; In 80mm
                  </button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </div>
  </AppShellA>
</template>

<style scoped>
.ci-tabular { font-variant-numeric: tabular-nums; }
.ci-nowrap { white-space: nowrap; }
.ci-grid {
  display: grid;
  grid-template-columns: minmax(0, 0.92fr) minmax(0, 1.58fr);
  gap: 28px;
  align-items: start;
}
.ci-grid > section { min-width: 0; }
.ci-h2 { margin: 0 0 12px; font-size: 16px; color: #01183f; }
.ci-h3 { margin: 22px 0 10px; font-size: 15px; color: #01183f; }
.ci-form {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  gap: 8px;
}
.ci-form input,
.ci-search-row input,
.ci-head-bar input {
  width: 100%;
  min-width: 0;
  height: 40px;
  padding: 0 12px;
  border: 1px solid #cbd5e1;
  border-radius: 7px;
  background: #ffffff !important;
  color: #01183f !important;
  font-size: 13px;
}
.ci-primary-btn {
  grid-column: 1 / -1;
  height: 40px;
  padding: 0 14px;
  border: 0;
  border-radius: 7px;
  background: #0059fd;
  color: #ffffff;
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
}
.ci-primary-btn:hover { background: #0047cc; }
.ci-note { margin: 8px 0 0; font-size: 12px; color: #0059fd; font-weight: 500; }
.ci-search-row { margin: 12px 0; }

.ci-right { border-left: 1px solid #e2e8f0; padding-left: 24px; min-width: 0; }
.ci-head-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 12px;
}
.ci-head-bar h2 { margin: 0; }
.ci-head-bar input { width: 250px; max-width: 100%; }
.ci-table-wrap { border: 1px solid #e2e8f0; border-radius: 8px; overflow-x: auto; }
.ci-table { width: 100%; border-collapse: collapse; font-size: 12px; text-align: left; }
.ci-table th {
  background: #f8fafc;
  color: #091e3a;
  font-weight: 600;
  padding: 10px 12px;
  border-bottom: 1px solid #e2e8f0;
  white-space: nowrap;
}
.ci-table td { padding: 10px 12px; border-bottom: 1px solid #f1f5f9; vertical-align: middle; }
.ci-table tbody tr:last-child td { border-bottom: 0; }
.ci-strong { display: block; color: #01183f; font-size: 13px; }
.ci-sub { display: block; color: #64748b; margin-top: 2px; }
.ci-blue { color: #0059fd; white-space: nowrap; }
.ci-ok { color: #047857; font-weight: 600; white-space: nowrap; }
.ci-err { color: #b91c1c; font-weight: 700; white-space: nowrap; }
.ci-r { text-align: right; white-space: nowrap; }
.ci-c { text-align: center; }
.ci-print-btn {
  height: 32px;
  padding: 0 10px;
  border: 1px solid #0059fd;
  border-radius: 6px;
  background: #eff6ff;
  color: #0059fd;
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
}
.ci-print-btn:hover { background: #0059fd; color: #ffffff; }
@media (max-width: 1040px) {
  .ci-grid { grid-template-columns: 1fr; }
  .ci-right { border-left: 0; border-top: 1px solid #e2e8f0; padding-left: 0; padding-top: 22px; }
}
</style>
