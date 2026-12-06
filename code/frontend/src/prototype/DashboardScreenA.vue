<!-- PROTOTYPE (throwaway): Screen 7 in Style A - Chain Revenue Analytics Dashboard & CSV Export (Feature 10) -->
<script setup>
import { computed, ref } from 'vue';
import AppShellA from './AppShellA.vue';
import { activeRole, addAuditLog, formatVnd, protoState, setActorRole } from './store';

defineProps({
  remainingText: { type: String, required: true },
});
const emit = defineEmits(['logout']);

const storeScope = ref('ALL');
const exportNotice = ref('');

const sevenDaySeries = [
  { day: '29/11', q1: 14200000, q7: 9800000 },
  { day: '30/11', q1: 16800000, q7: 11500000 },
  { day: '01/12', q1: 15900000, q7: 10900000 },
  { day: '02/12', q1: 13400000, q7: 9200000 },
  { day: '03/12', q1: 15100000, q7: 10400000 },
  { day: '04/12', q1: 17600000, q7: 12100000 },
  { day: '05/12', q1: 18450000, q7: 12900000 },
];

const chartBars = computed(() => {
  const rows = sevenDaySeries.map((d) => {
    const val =
      storeScope.value === 'CH-Q1'
        ? d.q1
        : storeScope.value === 'CH-Q7'
        ? d.q7
        : d.q1 + d.q7;
    return { day: d.day, value: val };
  });
  const maxVal = Math.max(...rows.map((r) => r.value), 1);
  return rows.map((r) => ({
    ...r,
    heightPct: Math.max(12, Math.round((r.value / maxVal) * 100)),
  }));
});

const totalWeekRevenue = computed(() => chartBars.value.reduce((s, r) => s + r.value, 0));

const todayInvoicesTotal = computed(() =>
  protoState.invoices.reduce((s, inv) => s + inv.total, 0)
);

const qrInvoicesTotal = computed(() =>
  protoState.invoices
    .filter((inv) => inv.method.includes('QR'))
    .reduce((s, inv) => s + inv.total, 0)
);

const qrSharePct = computed(() => {
  if (!todayInvoicesTotal.value) return 58;
  return Math.round((qrInvoicesTotal.value / todayInvoicesTotal.value) * 100);
});

const topSkus = computed(() =>
  [...protoState.skus]
    .sort((a, b) => b.avgDailySalesQ1 * b.unitPrice - a.avgDailySalesQ1 * a.unitPrice)
    .slice(0, 5)
    .map((s, idx) => ({
      rank: idx + 1,
      code: s.code,
      name: s.productName,
      unit: s.unit,
      sold7d: s.avgDailySalesQ1 * 7,
      revenue7d: s.avgDailySalesQ1 * 7 * s.unitPrice,
    }))
);

function downloadCsvReport() {
  const header = ['Ngay', 'DoanhThu_CH_Q1_VND', 'DoanhThu_CH_Q7_VND', 'TongChuoi_VND'];
  const lines = sevenDaySeries.map((r) => [r.day, r.q1, r.q7, r.q1 + r.q7].join(','));
  const csvContent = '\uFEFF' + [header.join(','), ...lines].join('\n');
  const blob = new Blob([csvContent], { type: 'text/csv;charset=utf-8;' });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = 'bao-cao-doanh-thu-market-chain-7ngay.csv';
  document.body.appendChild(a);
  a.click();
  document.body.removeChild(a);
  URL.revokeObjectURL(url);
  addAuditLog('REPORT_EXPORT_CSV', storeScope.value, 'Xuất tệp CSV báo cáo doanh thu 7 ngày');
  exportNotice.value = 'Đã xuất tệp bao-cao-doanh-thu-market-chain-7ngay.csv về máy.';
  protoState.lastActionNote = 'Đã tải xuống báo cáo CSV';
}
</script>

<template>
  <AppShellA
    title="Doanh thu &amp; Sản lượng bán theo cửa hàng"
    subtitle="Theo dõi doanh thu 7 ngày gần nhất, tỷ lệ thu qua VietQR so với tiền mặt và 5 mặt hàng bán chạy nhất."
    :remaining-text="remainingText"
    @logout="emit('logout')"
  >
    <template #actions>
      <select
        v-if="activeRole !== 'STAFF'"
        v-model="storeScope"
        class="db-select"
        aria-label="Phạm vi cửa hàng"
      >
        <option value="ALL">Toàn chuỗi (CH-Q1 + CH-Q7)</option>
        <option value="CH-Q1">Cửa hàng Quận 1 (CH-Q1)</option>
        <option value="CH-Q7">Cửa hàng Quận 7 (CH-Q7)</option>
      </select>
      <button v-if="activeRole !== 'STAFF'" type="button" class="db-export-btn" @click="downloadCsvReport">
        Xuất báo cáo CSV
      </button>
    </template>

    <div v-if="activeRole === 'STAFF'" class="db-restricted">
      <h2>Giới hạn quyền truy cập</h2>
      <p>Báo cáo tổng hợp doanh thu toàn chuỗi dành cho cấp Quản lý cửa hàng và Quản trị viên.</p>
      <div class="db-switch-btns">
        <button type="button" @click="setActorRole('MANAGER')">Xem dưới quyền Quản lý</button>
        <button type="button" class="db-export-btn" @click="setActorRole('ADMIN')">Xem dưới quyền Quản trị viên</button>
      </div>
    </div>

    <div v-else>
      <p v-if="exportNotice" class="db-notice">{{ exportNotice }}</p>

      <!-- Dải chỉ số chính -->
      <div class="db-kpi-strip db-tabular">
        <div class="db-kpi">
          <span>Doanh thu lũy kế 7 ngày</span>
          <strong>{{ formatVnd(totalWeekRevenue) }}</strong>
        </div>
        <div class="db-kpi">
          <span>Hóa đơn ghi nhận trong phiên</span>
          <strong>{{ formatVnd(todayInvoicesTotal) }} ({{ protoState.invoices.length }} đơn)</strong>
        </div>
        <div class="db-kpi">
          <span>Tỷ trọng thanh toán không tiền mặt (QR)</span>
          <strong class="db-blue">{{ qrSharePct }}% QR / {{ 100 - qrSharePct }}% Tiền mặt</strong>
        </div>
        <div class="db-kpi">
          <span>Khách hàng hội viên đang hoạt động</span>
          <strong>{{ protoState.customers.length }} thẻ thành viên</strong>
        </div>
      </div>

      <div class="db-grid">
        <!-- Cột trái: Biểu đồ doanh thu 7 ngày & Tỷ lệ thanh toán -->
        <section aria-label="Biểu đồ doanh thu 7 ngày">
          <h2 class="db-h2">Diễn biến doanh thu 7 ngày gần nhất ({{ storeScope === 'ALL' ? 'Toàn chuỗi' : storeScope }})</h2>
          <div class="db-chart-box db-tabular">
            <div v-for="bar in chartBars" :key="bar.day" class="db-bar-col">
              <span class="db-bar-val">{{ (bar.value / 1000000).toFixed(1) }}tr</span>
              <div class="db-bar-track">
                <div class="db-bar-fill" :style="{ height: bar.heightPct + '%' }"></div>
              </div>
              <span class="db-bar-day">{{ bar.day }}</span>
            </div>
          </div>

          <div class="db-split-pay db-tabular">
            <div class="db-split-labels">
              <span>Chuyển khoản VietQR ({{ qrSharePct }}%)</span>
              <span>Tiền mặt tại két ({{ 100 - qrSharePct }}%)</span>
            </div>
            <div class="db-split-bar">
              <div class="db-split-qr" :style="{ width: qrSharePct + '%' }"></div>
            </div>
          </div>
        </section>

        <!-- Cột phải: Top 5 SKU chủ lực -->
        <section class="db-right" aria-label="Top SKU bán chạy">
          <h2 class="db-h2">Top 5 mặt hàng đóng góp doanh thu cao nhất (7 ngày)</h2>
          <div class="db-table-wrap">
            <table class="db-table">
              <thead>
                <tr>
                  <th>#</th>
                  <th>Mặt hàng &amp; Mã SKU</th>
                  <th class="db-r">Sản lượng 7 ngày</th>
                  <th class="db-r">Doanh thu ước tính</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="item in topSkus" :key="item.code">
                  <td class="db-tabular"><strong>{{ item.rank }}</strong></td>
                  <td>
                    <strong class="db-prod">{{ item.name }}</strong>
                    <span class="db-sub db-tabular">{{ item.code }}</span>
                  </td>
                  <td class="db-r db-tabular">{{ item.sold7d }} {{ item.unit }}</td>
                  <td class="db-r db-tabular"><strong>{{ formatVnd(item.revenue7d) }}</strong></td>
                </tr>
              </tbody>
            </table>
          </div>
        </section>
      </div>
    </div>
  </AppShellA>
</template>

<style scoped>
.db-tabular { font-variant-numeric: tabular-nums; }
.db-select {
  height: 38px;
  padding: 0 12px;
  border: 1px solid #cbd5e1;
  border-radius: 7px;
  background: #ffffff !important;
  color: #01183f !important;
  font-size: 12px;
  font-weight: 600;
}
.db-export-btn {
  height: 38px;
  padding: 0 14px;
  border: 0 !important;
  border-radius: 7px;
  background: #0059fd !important;
  color: #ffffff !important;
  font-size: 12px;
  font-weight: 600;
}
.db-export-btn:hover { background: #0047cc !important; }
.db-restricted { max-width: 520px; padding: 20px 0; }
.db-switch-btns { display: flex; gap: 10px; margin-top: 14px; }
.db-switch-btns button {
  height: 40px;
  padding: 0 14px;
  border: 1px solid #cbd5e1;
  border-radius: 7px;
  background: #ffffff;
  color: #01183f;
  font-size: 13px;
  font-weight: 600;
}
.db-notice {
  margin: 0 0 14px;
  padding: 10px 14px;
  border-radius: 7px;
  background: #eff6ff;
  border: 1px solid #bfdbfe;
  color: #1e3a8a;
  font-size: 12px;
}
.db-kpi-strip {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(210px, 1fr));
  gap: 18px;
  padding-bottom: 22px;
  border-bottom: 1px solid #e2e8f0;
  margin-bottom: 24px;
}
.db-kpi {
  padding-left: 14px;
  border-left: 3px solid #0059fd;
}
.db-kpi span { display: block; font-size: 12px; color: #475569; }
.db-kpi strong { display: block; margin-top: 4px; font-size: 18px; color: #01183f; }
.db-blue { color: #0059fd !important; }

.db-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.15fr) minmax(0, 1fr);
  gap: 28px;
  align-items: start;
}
.db-grid > section { min-width: 0; }
.db-h2 { margin: 0 0 14px; font-size: 16px; color: #01183f; }
.db-chart-box {
  height: 230px;
  padding: 18px 16px 12px;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  background: #f8fafc;
  display: grid;
  grid-template-columns: repeat(7, 1fr);
  gap: 10px;
  align-items: end;
}
.db-bar-col {
  height: 100%;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: flex-end;
  gap: 6px;
}
.db-bar-val { font-size: 12px; font-weight: 600; color: #01183f; }
.db-bar-track {
  width: 100%;
  max-width: 38px;
  flex: 1;
  display: flex;
  align-items: flex-end;
  background: #e2e8f0;
  border-radius: 5px;
  overflow: hidden;
}
.db-bar-fill {
  width: 100%;
  background: #0059fd;
  border-radius: 5px 5px 0 0;
  transition: height 0.25s ease;
}
.db-bar-day { font-size: 12px; color: #475569; }

.db-split-pay { margin-top: 18px; }
.db-split-labels { display: flex; justify-content: space-between; font-size: 12px; font-weight: 600; margin-bottom: 6px; }
.db-split-bar {
  height: 12px;
  border-radius: 999px;
  background: #091e3a;
  overflow: hidden;
}
.db-split-qr { height: 100%; background: #0059fd; }

.db-right { border-left: 1px solid #e2e8f0; padding-left: 24px; }
.db-table-wrap { border: 1px solid #e2e8f0; border-radius: 8px; overflow-x: auto; }
.db-table { width: 100%; border-collapse: collapse; font-size: 12px; text-align: left; }
.db-table th {
  background: #f8fafc;
  color: #091e3a;
  font-weight: 600;
  padding: 10px 12px;
  border-bottom: 1px solid #e2e8f0;
}
.db-table td { padding: 10px 12px; border-bottom: 1px solid #f1f5f9; vertical-align: middle; }
.db-table tbody tr:last-child td { border-bottom: 0; }
.db-prod { display: block; color: #01183f; font-size: 13px; }
.db-sub { display: block; color: #64748b; margin-top: 2px; }
.db-r { text-align: right; }
@media (max-width: 1020px) {
  .db-grid { grid-template-columns: 1fr; }
  .db-right { border-left: 0; border-top: 1px solid #e2e8f0; padding-left: 0; padding-top: 22px; }
}
</style>
