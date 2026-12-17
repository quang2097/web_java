<script setup>
import { nextTick, onMounted, onUnmounted, ref } from 'vue';
import Chart from 'chart.js/auto';
import { apiDownload, apiFetch, formatVnd } from '../api/http';

const days = ref(14);
const warehouseId = ref(null);
const warehouses = ref([]);
const summary = ref(null);
const forecast = ref([]);
const exporting = ref(false);
const errorMsg = ref('');

const canvasRef = ref(null);
let chartInstance = null;

onMounted(async () => {
  try {
    const whs = await apiFetch('/api/management/warehouses');
    warehouses.value = Array.isArray(whs) ? whs : [];
  } catch {
    warehouses.value = [];
  }
  await reloadReports();
});

onUnmounted(() => {
  if (chartInstance) {
    chartInstance.destroy();
    chartInstance = null;
  }
});

async function reloadReports() {
  errorMsg.value = '';
  try {
    const whParam = warehouseId.value ? `&warehouseId=${warehouseId.value}` : '';
    const fcParam = warehouseId.value ? `?warehouseId=${warehouseId.value}` : '';
    const [sumRes, fcRes] = await Promise.all([
      apiFetch(`/api/management/reports/summary?days=${days.value}${whParam}`),
      apiFetch(`/api/management/reports/forecast${fcParam}`),
    ]);
    summary.value = sumRes;
    forecast.value = Array.isArray(fcRes) ? fcRes : [];
    await nextTick();
    renderChart();
  } catch (err) {
    errorMsg.value = err.message;
  }
}

function renderChart() {
  if (!canvasRef.value || !summary.value?.daily) return;
  if (chartInstance) {
    chartInstance.destroy();
    chartInstance = null;
  }
  const labels = summary.value.daily.map((d) => d.date.slice(5));
  const revenues = summary.value.daily.map((d) => Number(d.revenue || 0));

  chartInstance = new Chart(canvasRef.value, {
    type: 'bar',
    data: {
      labels,
      datasets: [
        {
          label: 'Doanh thu (VNĐ)',
          data: revenues,
          backgroundColor: '#0059fd',
          borderRadius: 5,
          maxBarThickness: 32,
        },
      ],
    },
    options: {
      responsive: true,
      maintainAspectRatio: false,
      plugins: {
        legend: { display: false },
      },
      scales: {
        y: {
          beginAtZero: true,
          ticks: {
            callback: (val) => new Intl.NumberFormat('vi-VN').format(val),
          },
        },
      },
    },
  });
}

async function downloadCsv() {
  if (exporting.value) return;
  exporting.value = true;
  errorMsg.value = '';
  try {
    const whParam = warehouseId.value ? `&warehouseId=${warehouseId.value}` : '';
    await apiDownload(
      `/api/management/reports/export.csv?days=${days.value}${whParam}`,
      `marketchain-report-${days.value}d.csv`
    );
  } catch (err) {
    errorMsg.value = err.message;
  } finally {
    exporting.value = false;
  }
}
</script>

<template>
  <div class="rp-root">
    <div class="rp-toolbar">
      <div style="display: flex; align-items: center; gap: 10px; flex-wrap: wrap">
        <select v-model="warehouseId" aria-label="Phạm vi chi nhánh" @change="reloadReports">
          <option :value="null">Toàn chuỗi Market Chain</option>
          <option v-for="w in warehouses" :key="w.id" :value="w.id">
            {{ w.code }} - {{ w.name }}
          </option>
        </select>

        <div class="mc-tabs">
          <button
            v-for="d in [7, 14, 30]"
            :key="d"
            type="button"
            :class="['mc-tab', { 'mc-tab-active': days === d }]"
            @click="days = d; reloadReports()"
          >
            {{ d }} ngày
          </button>
        </div>
      </div>

      <button type="button" class="mc-btn mc-btn-navy" :disabled="exporting" @click="downloadCsv">
        {{ exporting ? 'Đang xuất tệp...' : 'Xuất báo cáo Excel (CSV UTF-8)' }}
      </button>
    </div>

    <div v-if="errorMsg" class="mc-alert mc-alert-error">{{ errorMsg }}</div>

    <div v-if="summary" class="mc-kpi-strip">
      <div class="mc-kpi">
        <div class="mc-kpi-label">Doanh thu hôm nay</div>
        <div class="mc-kpi-val">{{ formatVnd(summary.todayRevenue) }}</div>
        <div class="mc-kpi-sub mc-tabular">{{ summary.todayInvoices }} hóa đơn thanh toán</div>
      </div>
      <div class="mc-kpi">
        <div class="mc-kpi-label">Doanh thu 7 ngày qua</div>
        <div class="mc-kpi-val">{{ formatVnd(summary.weekRevenue) }}</div>
        <div class="mc-kpi-sub mc-tabular">{{ summary.weekInvoices }} hóa đơn</div>
      </div>
      <div class="mc-kpi">
        <div class="mc-kpi-label">Doanh thu tháng này</div>
        <div class="mc-kpi-val">{{ formatVnd(summary.monthRevenue) }}</div>
        <div class="mc-kpi-sub mc-tabular">{{ summary.monthInvoices }} hóa đơn</div>
      </div>
      <div class="mc-kpi">
        <div class="mc-kpi-label">Cảnh báo tồn thấp</div>
        <div class="mc-kpi-val">{{ summary.lowStockCount }}</div>
        <div class="mc-kpi-sub mc-tabular">Trên tổng {{ summary.totalSkus }} mã SKU</div>
      </div>
    </div>

    <section class="mc-panel">
      <div class="mc-panel-head">
        <div>
          <h2>Biểu đồ doanh thu theo ngày ({{ days }} ngày gần nhất)</h2>
          <p>Số liệu tổng hợp trực tiếp từ các hóa đơn đã đối soát thanh toán (PAID).</p>
        </div>
      </div>
      <div class="rp-chart-box">
        <canvas ref="canvasRef"></canvas>
      </div>
    </section>

    <div class="mc-grid-2">
      <section class="mc-panel">
        <div class="mc-panel-head">
          <div>
            <h2>Mặt hàng bán chạy nhất</h2>
            <p>Xếp hạng theo sản lượng tiêu thụ trong {{ days }} ngày qua.</p>
          </div>
        </div>

        <div tabindex="0" role="region" aria-label="Bảng mặt hàng bán chạy" class="mc-table-wrap">
          <table class="mc-table">
            <thead>
              <tr>
                <th>Mã SKU</th>
                <th>Mặt hàng</th>
                <th class="mc-text-right">SL bán</th>
                <th class="mc-text-right">Doanh thu</th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="!summary?.topProducts?.length">
                <td colspan="4" class="mc-empty">Chưa phát sinh hóa đơn trong kỳ đang chọn.</td>
              </tr>
              <tr v-for="p in summary?.topProducts || []" :key="p.skuId">
                <td class="mc-tabular"><strong>{{ p.code }}</strong></td>
                <td>{{ p.name }}</td>
                <td class="mc-text-right mc-tabular">{{ p.quantity }}</td>
                <td class="mc-text-right mc-tabular"><strong>{{ formatVnd(p.revenue) }}</strong></td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <section class="mc-panel">
        <div class="mc-panel-head">
          <div>
            <h2>Dự báo nhu cầu &amp; gợi ý nhập 7 ngày tới</h2>
            <p>Trung bình động có trọng số 4 tuần gần nhất cộng đệm an toàn 20%.</p>
          </div>
        </div>

        <div tabindex="0" role="region" aria-label="Bảng dự báo nhu cầu 7 ngày" class="mc-table-wrap">
          <table class="mc-table">
            <thead>
              <tr>
                <th>Mặt hàng</th>
                <th class="mc-text-right">Tồn</th>
                <th class="mc-text-right">Dự báo 7 ngày</th>
                <th class="mc-text-right">Gợi ý nhập</th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="forecast.length === 0">
                <td colspan="4" class="mc-empty">Chưa có dữ liệu dự báo.</td>
              </tr>
              <tr v-for="r in forecast.slice(0, 20)" :key="r.skuId">
                <td>
                  <strong>{{ r.name }}</strong>
                  <div class="mc-tabular" style="font-size: 11.5px; color: var(--mc-subtle)">{{ r.code }}</div>
                </td>
                <td class="mc-text-right mc-tabular">{{ r.currentStock }} {{ r.unit }}</td>
                <td class="mc-text-right mc-tabular">{{ r.forecastNext7Days }}</td>
                <td class="mc-text-right mc-tabular">
                  <span :class="['mc-badge', r.suggestedImport > 0 ? 'mc-badge-amber' : 'mc-badge-green']">
                    {{ r.suggestedImport > 0 ? `+${r.suggestedImport} ${r.unit}` : 'Đủ hàng' }}
                  </span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.rp-root {
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.rp-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
}
.rp-chart-box {
  height: 270px;
  position: relative;
}
</style>
