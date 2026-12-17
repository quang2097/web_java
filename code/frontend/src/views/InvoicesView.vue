<script setup>
import { computed, onMounted, reactive, ref } from 'vue';
import { apiFetch, formatDateTime, formatVnd } from '../api/http';
import { useWorkspaceStore } from '../stores/workspace';

const workspace = useWorkspaceStore();

const customers = ref([]);
const invoices = ref([]);
const memberQuery = ref('');
const statusFilter = ref('ALL');
const selectedInvoice = ref(null);
const busy = ref(false);
const notice = ref('');
const isError = ref(false);

const memberForm = reactive({ fullName: '', phone: '' });

const filteredInvoices = computed(() => {
  if (statusFilter.value === 'ALL') return invoices.value;
  return invoices.value.filter((i) => i.status === statusFilter.value);
});

const paidRevenue = computed(() =>
  invoices.value
    .filter((i) => i.status === 'PAID')
    .reduce((sum, i) => sum + Number(i.total || 0), 0)
);

onMounted(loadData);

function setNotice(msg, err = false) {
  notice.value = msg;
  isError.value = err;
}

async function loadData() {
  try {
    const [custs, invs] = await Promise.all([
      apiFetch(`/api/pos/customers?q=${encodeURIComponent(memberQuery.value.trim())}`),
      apiFetch('/api/pos/invoices?limit=100'),
    ]);
    customers.value = Array.isArray(custs) ? custs : [];
    invoices.value = Array.isArray(invs) ? invs : [];
    if (invoices.value.length > 0 && !selectedInvoice.value) {
      selectedInvoice.value = invoices.value[0];
    }
  } catch (err) {
    setNotice(err.message, true);
  }
}

async function searchMembers() {
  try {
    const custs = await apiFetch(`/api/pos/customers?q=${encodeURIComponent(memberQuery.value.trim())}`);
    customers.value = Array.isArray(custs) ? custs : [];
  } catch (err) {
    setNotice(err.message, true);
  }
}

async function registerMember() {
  if (busy.value) return;
  busy.value = true;
  try {
    const created = await apiFetch('/api/pos/customers', {
      method: 'POST',
      body: {
        fullName: memberForm.fullName.trim(),
        phone: memberForm.phone.trim(),
      },
    });
    memberForm.fullName = '';
    memberForm.phone = '';
    await searchMembers();
    setNotice(`Đã đăng ký thẻ hội viên cho ${created.fullName} (${created.phone}).`);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <div class="inv-root">
    <div class="mc-kpi-strip">
      <div class="mc-kpi">
        <div class="mc-kpi-label">Tổng hội viên tích điểm</div>
        <div class="mc-kpi-val">{{ customers.length }}</div>
        <div class="mc-kpi-sub">Tích 1 điểm mỗi 100.000&nbsp;₫ thanh toán</div>
      </div>
      <div class="mc-kpi">
        <div class="mc-kpi-label">Hóa đơn gần nhất</div>
        <div class="mc-kpi-val">{{ invoices.length }}</div>
        <div class="mc-kpi-sub">Gồm đơn đã thu tiền, đơn nháp và đã hủy</div>
      </div>
      <div class="mc-kpi">
        <div class="mc-kpi-label">Doanh thu sổ cái hiện tại</div>
        <div class="mc-kpi-val">{{ formatVnd(paidRevenue) }}</div>
        <div class="mc-kpi-sub">Tính trên các hóa đơn trạng thái PAID</div>
      </div>
    </div>

    <div v-if="notice" :class="['mc-alert', isError ? 'mc-alert-error' : 'mc-alert-success']">
      {{ notice }}
    </div>

    <div class="inv-layout">
      <!-- Cột 1: Đăng ký & Danh bạ hội viên tích điểm -->
      <section class="mc-panel">
        <div class="mc-panel-head">
          <div>
            <h2>Hội viên tích điểm</h2>
            <p>Tra cứu theo số điện thoại hoặc mở thẻ mới.</p>
          </div>
        </div>

        <form class="inv-member-form" @submit.prevent="registerMember">
          <div class="mc-field">
            <label for="mb-name">Họ và tên hội viên</label>
            <input id="mb-name" v-model="memberForm.fullName" type="text" placeholder="Nguyễn Văn An" required />
          </div>
          <div class="mc-field">
            <label for="mb-phone">Số điện thoại (duy nhất)</label>
            <input
              id="mb-phone"
              v-model="memberForm.phone"
              type="tel"
              placeholder="0903128456"
              class="mc-tabular"
              required
            />
          </div>
          <button type="submit" class="mc-btn mc-btn-primary inv-full-btn" :disabled="busy">
            Đăng ký thẻ hội viên mới
          </button>
        </form>

        <div style="margin: 14px 0 10px">
          <input
            v-model="memberQuery"
            type="search"
            placeholder="Tìm SĐT hoặc họ tên hội viên..."
            style="width: 100%"
            @input="searchMembers"
          />
        </div>

        <div
          tabindex="0"
          role="region"
          aria-label="Danh bạ hội viên"
          class="mc-table-wrap"
          style="max-block-size: 360px"
        >
          <table class="mc-table">
            <thead>
              <tr>
                <th>Hội viên</th>
                <th>Điện thoại</th>
                <th class="mc-text-right">Điểm</th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="customers.length === 0">
                <td colspan="3" class="mc-empty">Chưa có hội viên nào khớp tìm kiếm.</td>
              </tr>
              <tr v-for="c in customers" :key="c.id">
                <td><strong>{{ c.fullName }}</strong></td>
                <td class="mc-tabular">{{ c.phone || '--' }}</td>
                <td class="mc-text-right mc-tabular">
                  <span class="mc-badge mc-badge-blue">{{ c.points }}</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <!-- Cột 2: Sổ cái hóa đơn bán lẻ -->
      <section class="mc-panel">
        <div class="mc-panel-head">
          <div>
            <h2>Sổ cái Hóa đơn Bán lẻ</h2>
            <p>Nhấp vào từng dòng để xem chi tiết thuế GTGT và in lại phiếu nhiệt 80mm.</p>
          </div>
          <div class="mc-tabs">
            <button
              type="button"
              :class="['mc-tab', { 'mc-tab-active': statusFilter === 'ALL' }]"
              @click="statusFilter = 'ALL'"
            >
              Tất cả
            </button>
            <button
              type="button"
              :class="['mc-tab', { 'mc-tab-active': statusFilter === 'PAID' }]"
              @click="statusFilter = 'PAID'"
            >
              Đã thu
            </button>
            <button
              type="button"
              :class="['mc-tab', { 'mc-tab-active': statusFilter === 'DRAFT' }]"
              @click="statusFilter = 'DRAFT'"
            >
              Đơn nháp
            </button>
          </div>
        </div>

        <div tabindex="0" role="region" aria-label="Sổ cái hóa đơn" class="mc-table-wrap">
          <table class="mc-table">
            <thead>
              <tr>
                <th>Số HĐ</th>
                <th>Điểm bán / Thu ngân</th>
                <th>Khách hàng</th>
                <th>Trạng thái</th>
                <th class="mc-text-right">Tổng tiền</th>
                <th class="mc-text-right">Phiếu in</th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="filteredInvoices.length === 0">
                <td colspan="6" class="mc-empty">Chưa có hóa đơn nào trong nhóm này.</td>
              </tr>
              <tr
                v-for="inv in filteredInvoices"
                :key="inv.id"
                style="cursor: pointer"
                @click="selectedInvoice = inv"
              >
                <td class="mc-tabular">
                  <strong>{{ inv.code }}</strong>
                  <div style="font-size: 11.5px; color: var(--mc-subtle)">
                    {{ formatDateTime(inv.paidAt || inv.createdAt) }}
                  </div>
                </td>
                <td>
                  <strong>{{ inv.warehouseCode || 'MAIN' }}</strong>
                  <div style="font-size: 12px; color: var(--mc-subtle)">{{ inv.cashier }}</div>
                </td>
                <td>
                  <div>{{ inv.customerName || 'Khách lẻ' }}</div>
                  <small v-if="inv.customerPhone" class="mc-tabular" style="color: var(--mc-subtle)">
                    {{ inv.customerPhone }}
                  </small>
                </td>
                <td>
                  <span
                    :class="[
                      'mc-badge',
                      inv.status === 'PAID'
                        ? 'mc-badge-green'
                        : inv.status === 'DRAFT'
                          ? 'mc-badge-amber'
                          : 'mc-badge-red',
                    ]"
                  >
                    {{ inv.status }}
                  </span>
                </td>
                <td class="mc-text-right mc-tabular"><strong>{{ formatVnd(inv.total) }}</strong></td>
                <td class="mc-text-right">
                  <button
                    type="button"
                    class="mc-btn mc-btn-sm"
                    @click.stop="workspace.openReceiptModal(inv)"
                  >
                    Phiếu 80mm
                  </button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>

        <!-- Chi tiết hóa đơn đang chọn -->
        <div v-if="selectedInvoice" class="inv-detail">
          <div class="inv-detail-head">
            <strong class="mc-tabular">
              Chi tiết {{ selectedInvoice.code }} ({{ selectedInvoice.warehouseName || 'Cửa hàng' }})
            </strong>
            <button
              type="button"
              class="mc-btn mc-btn-primary mc-btn-sm"
              @click="workspace.openReceiptModal(selectedInvoice)"
            >
              Mở &amp; In hóa đơn nhiệt 80mm
            </button>
          </div>
          <div class="inv-breakdown mc-tabular">
            <span>Tạm tính: <strong>{{ formatVnd(selectedInvoice.subtotal ?? selectedInvoice.total) }}</strong></span>
            <span>Chiết khấu / Điểm: <strong>-{{ formatVnd(selectedInvoice.discountAmount || 0) }}</strong></span>
            <span>VAT: <strong>{{ formatVnd(selectedInvoice.vatAmount || 0) }}</strong></span>
            <span>Tổng cộng: <strong>{{ formatVnd(selectedInvoice.total) }}</strong></span>
          </div>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.inv-root {
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.inv-layout {
  display: grid;
  grid-template-columns: minmax(290px, 0.85fr) minmax(0, 1.45fr);
  gap: 18px;
  align-items: start;
}
.inv-member-form {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding-bottom: 14px;
  border-bottom: 1px solid var(--mc-rule);
}
.inv-full-btn {
  width: 100%;
}
.inv-detail {
  margin-top: 14px;
  padding: 12px 14px;
  border-radius: 8px;
  border: 1px solid var(--mc-border);
  background: var(--mc-canvas);
}
.inv-detail-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
}
.inv-breakdown {
  margin-top: 8px;
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  font-size: 13px;
  color: var(--mc-muted);
}

@media (max-width: 1060px) {
  .inv-layout {
    grid-template-columns: 1fr;
  }
}
</style>
