<script setup>
import { computed, onMounted, reactive, ref } from 'vue';
import { apiFetch, formatDateTime } from '../api/http';
import { useAuthStore } from '../stores/auth';
import { useWorkspaceStore } from '../stores/workspace';

const auth = useAuthStore();
const workspace = useWorkspaceStore();

const activeTab = ref('accounts'); // 'accounts' | 'requests' | 'policies' | 'audit'
const accounts = ref([]);
const requests = ref([]);
const warehouses = ref([]);
const auditPage = ref({ items: [], page: 0, totalPages: 0, totalElements: 0 });

const busy = ref(false);
const notice = ref('');
const isError = ref(false);

// Tạo tài khoản mới
const createForm = reactive({
  accountName: '',
  password: '',
  fullName: '',
  employeeCode: '',
  role: 'STAFF',
  email: '',
  warehouseId: null,
  pinCode: '',
});

// Chỉnh email & kho trực thuộc của tài khoản đã có
const profileEdits = reactive({});

// Mật khẩu cấp mới khi duyệt yêu cầu quên mật khẩu
const resetPwInputs = reactive({});

// Chính sách kho (chỉ ADMIN)
const policyEdits = reactive({});

// Bộ lọc Audit Log (chỉ ADMIN)
const auditFilter = reactive({ actor: '', action: '', page: 0 });

const allowedRoleOptions = computed(() =>
  auth.isAdmin
    ? [
        { value: 'STAFF', label: 'STAFF (Thu ngân)' },
        { value: 'MANAGER', label: 'MANAGER (Quản lý)' },
        { value: 'ADMIN', label: 'ADMIN (Quản trị viên)' },
      ]
    : [{ value: 'STAFF', label: 'STAFF (Thu ngân)' }]
);

onMounted(loadAll);

function setNotice(msg, err = false) {
  notice.value = msg;
  isError.value = err;
}

async function loadAll() {
  try {
    const [accs, reqs, whs] = await Promise.all([
      apiFetch('/api/management/accounts'),
      apiFetch('/api/management/password-requests'),
      apiFetch('/api/management/warehouses'),
    ]);
    accounts.value = Array.isArray(accs) ? accs : [];
    requests.value = Array.isArray(reqs) ? reqs : [];
    warehouses.value = Array.isArray(whs) ? whs : [];

    for (const a of accounts.value) {
      profileEdits[a.id] = {
        email: a.email || '',
        warehouseId: a.warehouseId || null,
      };
    }
    for (const w of warehouses.value) {
      policyEdits[w.id] = {
        type: w.type,
        idleLockMinutes: w.idleLockMinutes,
      };
    }
    if (auth.isAdmin) {
      await loadAuditLogs(0);
    }
    await workspace.refreshBadges();
  } catch (err) {
    setNotice(err.message, true);
  }
}

async function createAccount() {
  if (busy.value) return;
  busy.value = true;
  try {
    const body = {
      accountName: createForm.accountName.trim(),
      password: createForm.password,
      fullName: createForm.fullName.trim(),
      employeeCode: createForm.employeeCode.trim(),
      role: createForm.role,
      email: createForm.email.trim() || null,
      warehouseId: createForm.warehouseId || null,
      pinCode: createForm.pinCode.trim() || null,
    };
    const created = await apiFetch('/api/management/accounts', { method: 'POST', body });
    createForm.accountName = '';
    createForm.password = '';
    createForm.fullName = '';
    createForm.employeeCode = '';
    createForm.email = '';
    createForm.pinCode = '';
    await loadAll();
    setNotice(`Đã cấp tài khoản ${created.accountName} (${created.role}).`);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

async function saveProfile(acc) {
  if (busy.value) return;
  const edit = profileEdits[acc.id];
  if (!edit) return;
  busy.value = true;
  try {
    await apiFetch(`/api/management/accounts/${acc.id}/profile`, {
      method: 'PUT',
      body: {
        email: edit.email.trim() || null,
        warehouseId: edit.warehouseId || null,
      },
    });
    await loadAll();
    setNotice(`Đã cập nhật hồ sơ email & kho trực thuộc cho ${acc.accountName}.`);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

async function toggleEnabled(acc) {
  if (busy.value) return;
  busy.value = true;
  try {
    await apiFetch(`/api/management/accounts/${acc.id}/enabled`, {
      method: 'PUT',
      body: { enabled: !acc.enabled },
    });
    await loadAll();
    setNotice(`Đã ${acc.enabled ? 'khóa' : 'mở khóa'} tài khoản ${acc.accountName}.`);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

async function approvePasswordRequest(req) {
  const newPassword = (resetPwInputs[req.id] || '').trim();
  if (newPassword.length < 12) {
    setNotice('Mật khẩu cấp mới phải dài tối thiểu 12 ký tự không dấu.', true);
    return;
  }
  busy.value = true;
  try {
    await apiFetch(`/api/management/password-requests/${req.id}/approve`, {
      method: 'POST',
      body: { newPassword },
    });
    delete resetPwInputs[req.id];
    await loadAll();
    setNotice(`Đã phê duyệt và cấp mật khẩu mới cho ${req.accountName}.`);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

async function rejectPasswordRequest(req) {
  if (busy.value) return;
  busy.value = true;
  try {
    await apiFetch(`/api/management/password-requests/${req.id}/reject`, { method: 'POST' });
    await loadAll();
    setNotice(`Đã từ chối yêu cầu của ${req.accountName}.`);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

// Chỉ ADMIN: Cập nhật chính sách kho & Tra cứu Audit Log
async function saveWarehousePolicy(wh) {
  if (busy.value || !auth.isAdmin) return;
  const edit = policyEdits[wh.id];
  if (!edit) return;
  busy.value = true;
  try {
    await apiFetch(`/api/admin/warehouses/${wh.id}/policy`, {
      method: 'PUT',
      body: {
        type: edit.type,
        idleLockMinutes: Number(edit.idleLockMinutes),
      },
    });
    await auth.refreshProfile();
    await loadAll();
    setNotice(`Đã lưu chính sách cho kho ${wh.code} (${edit.type}, khóa chờ ${edit.idleLockMinutes} phút).`);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

async function loadAuditLogs(page = 0) {
  if (!auth.isAdmin) return;
  auditFilter.page = Math.max(0, page);
  const qs = new URLSearchParams({
    page: String(auditFilter.page),
    size: '40',
  });
  if (auditFilter.actor.trim()) qs.set('actor', auditFilter.actor.trim());
  if (auditFilter.action.trim()) qs.set('action', auditFilter.action.trim());
  const res = await apiFetch(`/api/admin/audit-logs?${qs.toString()}`);
  if (res) auditPage.value = res;
}
</script>

<template>
  <div class="ac-root">
    <div class="mc-tabs">
      <button
        type="button"
        :class="['mc-tab', { 'mc-tab-active': activeTab === 'accounts' }]"
        @click="activeTab = 'accounts'"
      >
        Danh sách nhân sự ({{ accounts.length }})
      </button>
      <button
        type="button"
        :class="['mc-tab', { 'mc-tab-active': activeTab === 'requests' }]"
        @click="activeTab = 'requests'"
      >
        Yêu cầu cấp lại mật khẩu ({{ workspace.pendingPasswordReqCount }})
      </button>
      <button
        v-if="auth.isAdmin"
        type="button"
        :class="['mc-tab', { 'mc-tab-active': activeTab === 'policies' }]"
        @click="activeTab = 'policies'"
      >
        Chính sách khóa cửa hàng (ADMIN)
      </button>
      <button
        v-if="auth.isAdmin"
        type="button"
        :class="['mc-tab', { 'mc-tab-active': activeTab === 'audit' }]"
        @click="activeTab = 'audit'; loadAuditLogs(0)"
      >
        Nhật ký bảo mật Audit Log (ADMIN)
      </button>
    </div>

    <div v-if="notice" :class="['mc-alert', isError ? 'mc-alert-error' : 'mc-alert-success']">
      {{ notice }}
    </div>

    <!-- Tab 1: Tạo & Quản lý tài khoản nhân sự -->
    <template v-if="activeTab === 'accounts'">
      <section class="mc-panel">
        <div class="mc-panel-head">
          <div>
            <h2>Cấp tài khoản nhân sự mới</h2>
            <p>
              Quản lý cửa hàng chỉ tạo được tài khoản Thu ngân (STAFF); Quản trị viên (ADMIN) tạo được mọi cấp vai trò.
              Mật khẩu bắt buộc từ 12 đến 72 ký tự không dấu.
            </p>
          </div>
        </div>

        <form class="ac-create-grid" @submit.prevent="createAccount">
          <div class="mc-field">
            <label>Tên tài khoản</label>
            <input
              v-model="createForm.accountName"
              type="text"
              pattern="[A-Za-z0-9_.\-]{3,64}"
              spellcheck="false"
              placeholder="nhanvien.q1"
              required
            />
          </div>
          <div class="mc-field">
            <label>Mật khẩu khởi tạo (12-72 ký tự)</label>
            <input
              v-model="createForm.password"
              type="password"
              minlength="12"
              maxlength="72"
              placeholder="Tối thiểu 12 ký tự"
              required
            />
          </div>
          <div class="mc-field">
            <label>Họ và tên</label>
            <input v-model="createForm.fullName" type="text" placeholder="Trần Thanh Hà" required />
          </div>
          <div class="mc-field">
            <label>Mã nhân viên</label>
            <input v-model="createForm.employeeCode" type="text" placeholder="NV-105" class="mc-tabular" required />
          </div>
          <div class="mc-field">
            <label>Vai trò</label>
            <select v-model="createForm.role">
              <option v-for="opt in allowedRoleOptions" :key="opt.value" :value="opt.value">
                {{ opt.label }}
              </option>
            </select>
          </div>
          <div class="mc-field">
            <label>Email nhận mã OTP (tùy chọn)</label>
            <input v-model="createForm.email" type="email" placeholder="ha.pos@marketchain.local" />
          </div>
          <div class="mc-field">
            <label>Kho / Cửa hàng trực thuộc</label>
            <select v-model="createForm.warehouseId">
              <option :value="null">-- Mặc định chuỗi --</option>
              <option v-for="w in warehouses" :key="w.id" :value="w.id">{{ w.code }} - {{ w.name }}</option>
            </select>
          </div>
          <div class="mc-field">
            <label>PIN khóa ca 4 số (tùy chọn)</label>
            <input
              v-model="createForm.pinCode"
              type="text"
              inputmode="numeric"
              pattern="\d{4}"
              maxlength="4"
              placeholder="1234"
              class="mc-tabular"
            />
          </div>
          <div class="mc-field" style="justify-content: flex-end">
            <button type="submit" class="mc-btn mc-btn-primary" :disabled="busy">
              Tạo tài khoản
            </button>
          </div>
        </form>
      </section>

      <section class="mc-panel">
        <div class="mc-panel-head">
          <h2>Danh bạ tài khoản &amp; Phân công điểm bán</h2>
        </div>

        <div tabindex="0" role="region" aria-label="Danh sách tài khoản nhân sự" class="mc-table-wrap">
          <table class="mc-table">
            <thead>
              <tr>
                <th>Tài khoản / Mã NV</th>
                <th>Họ tên &amp; Vai trò</th>
                <th>Email nhận OTP</th>
                <th>Kho trực thuộc</th>
                <th>PIN</th>
                <th>Trạng thái</th>
                <th class="mc-text-right">Thao tác</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="a in accounts" :key="a.id">
                <td class="mc-tabular">
                  <strong>{{ a.accountName }}</strong>
                  <div style="font-size: 12px; color: var(--mc-subtle)">{{ a.employeeCode }}</div>
                </td>
                <td>
                  <strong>{{ a.fullName }}</strong>
                  <div><span class="mc-badge mc-badge-blue">{{ a.role }}</span></div>
                </td>
                <td>
                  <input
                    v-if="profileEdits[a.id] && a.accountName !== auth.user?.accountName"
                    v-model="profileEdits[a.id].email"
                    type="email"
                    placeholder="Chưa gắn email"
                    style="width: 195px; min-height: 32px; padding: 4px 8px"
                  />
                  <span v-else class="mc-tabular">{{ a.email || '--' }}</span>
                </td>
                <td>
                  <select
                    v-if="profileEdits[a.id] && a.accountName !== auth.user?.accountName"
                    v-model="profileEdits[a.id].warehouseId"
                    style="min-height: 32px; padding: 4px 8px"
                  >
                    <option :value="null">-- Mặc định --</option>
                    <option v-for="w in warehouses" :key="w.id" :value="w.id">{{ w.code }}</option>
                  </select>
                  <span v-else>{{ a.warehouseName || '--' }}</span>
                </td>
                <td>
                  <span :class="['mc-badge', a.hasPin ? 'mc-badge-green' : '']">
                    {{ a.hasPin ? 'Có PIN' : 'Chưa đặt' }}
                  </span>
                </td>
                <td>
                  <span :class="['mc-badge', a.enabled ? 'mc-badge-green' : 'mc-badge-red']">
                    {{ a.enabled ? 'Hoạt động' : 'Đã khóa' }}
                  </span>
                </td>
                <td class="mc-text-right">
                  <div
                    v-if="a.accountName !== auth.user?.accountName"
                    style="display: inline-flex; gap: 6px; flex-wrap: wrap; justify-content: flex-end"
                  >
                    <button
                      type="button"
                      class="mc-btn mc-btn-primary mc-btn-sm"
                      :disabled="busy"
                      @click="saveProfile(a)"
                    >
                      Lưu hồ sơ
                    </button>
                    <button
                      type="button"
                      :class="['mc-btn', 'mc-btn-sm', a.enabled ? 'mc-btn-danger' : '']"
                      :disabled="busy"
                      @click="toggleEnabled(a)"
                    >
                      {{ a.enabled ? 'Khóa' : 'Mở khóa' }}
                    </button>
                  </div>
                  <span v-else style="font-size: 12px; color: var(--mc-subtle)">Đang đăng nhập</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </template>

    <!-- Tab 2: Phê duyệt yêu cầu cấp lại mật khẩu nội bộ -->
    <section v-else-if="activeTab === 'requests'" class="mc-panel">
      <div class="mc-panel-head">
        <div>
          <h2>Phiếu yêu cầu cấp lại mật khẩu nội bộ</h2>
          <p>Khi phê duyệt, phiên ca cũ của nhân sự sẽ tự động thu hồi để đảm bảo an toàn.</p>
        </div>
      </div>

      <div tabindex="0" role="region" aria-label="Danh sách yêu cầu đổi mật khẩu" class="mc-table-wrap">
        <table class="mc-table">
          <thead>
            <tr>
              <th>Nhân sự yêu cầu</th>
              <th>Lý do</th>
              <th>Thời gian gửi</th>
              <th>Trạng thái</th>
              <th class="mc-text-right">Cấp mật khẩu mới (12-72 ký tự)</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="requests.length === 0">
              <td colspan="5" class="mc-empty">Chưa có phiếu yêu cầu cấp lại mật khẩu nào.</td>
            </tr>
            <tr v-for="r in requests" :key="r.id">
              <td>
                <strong>{{ r.fullName }}</strong>
                <div class="mc-tabular" style="font-size: 12px; color: var(--mc-subtle)">
                  {{ r.accountName }} ({{ r.employeeCode }} - {{ r.role }})
                </div>
              </td>
              <td>{{ r.reason || '--' }}</td>
              <td class="mc-tabular">{{ formatDateTime(r.createdAt) }}</td>
              <td>
                <span
                  :class="[
                    'mc-badge',
                    r.status === 'PENDING'
                      ? 'mc-badge-amber'
                      : r.status === 'APPROVED'
                        ? 'mc-badge-green'
                        : 'mc-badge-red',
                  ]"
                >
                  {{ r.status }}
                </span>
              </td>
              <td class="mc-text-right">
                <div
                  v-if="r.status === 'PENDING'"
                  style="display: inline-flex; gap: 6px; align-items: center; flex-wrap: wrap; justify-content: flex-end"
                >
                  <input
                    v-model="resetPwInputs[r.id]"
                    type="text"
                    minlength="12"
                    maxlength="72"
                    placeholder="Mật khẩu mới >= 12 ký tự"
                    style="width: 185px; min-height: 32px; padding: 4px 8px"
                  />
                  <button
                    type="button"
                    class="mc-btn mc-btn-success mc-btn-sm"
                    :disabled="busy"
                    @click="approvePasswordRequest(r)"
                  >
                    Duyệt
                  </button>
                  <button
                    type="button"
                    class="mc-btn mc-btn-danger mc-btn-sm"
                    :disabled="busy"
                    @click="rejectPasswordRequest(r)"
                  >
                    Từ chối
                  </button>
                </div>
                <span v-else class="mc-tabular" style="font-size: 12px; color: var(--mc-subtle)">
                  Xử lý bởi {{ r.handledBy || '--' }}
                </span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <!-- Tab 3 (ADMIN): Cấu hình loại kho & Thời gian tự khóa màn hình chờ -->
    <section v-else-if="activeTab === 'policies' && auth.isAdmin" class="mc-panel">
      <div class="mc-panel-head">
        <div>
          <h2>Chính sách phân loại kho &amp; Tự khóa màn hình chờ bằng PIN</h2>
          <p>Cửa hàng đông khách liên tục có thể đặt 0 phút (chỉ khóa tay), hoặc tự khóa sau 30 / 60 phút không thao tác.</p>
        </div>
      </div>

      <div tabindex="0" role="region" aria-label="Bảng chính sách kho" class="mc-table-wrap">
        <table class="mc-table">
          <thead>
            <tr>
              <th>Mã kho</th>
              <th>Tên kho / cửa hàng</th>
              <th>Loại điểm kho</th>
              <th>Tự khóa màn hình chờ</th>
              <th class="mc-text-right">Lưu chính sách</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="w in warehouses" :key="w.id">
              <td class="mc-tabular"><strong>{{ w.code }}</strong></td>
              <td>{{ w.name }}</td>
              <td>
                <select v-if="policyEdits[w.id]" v-model="policyEdits[w.id].type" style="min-height: 32px">
                  <option value="RETAIL">RETAIL (Cửa hàng bán lẻ)</option>
                  <option value="CENTRAL">CENTRAL (Kho tổng phân phối)</option>
                </select>
              </td>
              <td>
                <select
                  v-if="policyEdits[w.id]"
                  v-model.number="policyEdits[w.id].idleLockMinutes"
                  class="mc-tabular"
                  style="min-height: 32px"
                >
                  <option :value="0">0 phút (Tắt tự khóa trong ca)</option>
                  <option :value="30">30 phút không thao tác</option>
                  <option :value="60">60 phút không thao tác</option>
                </select>
              </td>
              <td class="mc-text-right">
                <button
                  type="button"
                  class="mc-btn mc-btn-primary mc-btn-sm"
                  :disabled="busy"
                  @click="saveWarehousePolicy(w)"
                >
                  Cập nhật chính sách
                </button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <!-- Tab 4 (ADMIN): Nhật ký bảo mật Audit Log -->
    <section v-else-if="activeTab === 'audit' && auth.isAdmin" class="mc-panel">
      <div class="mc-panel-head">
        <div>
          <h2>Nhật ký thao tác nhạy cảm (Audit Log - {{ auditPage.totalElements }} bản ghi)</h2>
          <p>Ghi nhận bất biến mọi thao tác đổi giá bán, nhập/chuyển kho, kết ca, cấp tài khoản, đổi mật khẩu và Webhook QR.</p>
        </div>
        <form style="display: flex; gap: 8px; flex-wrap: wrap" @submit.prevent="loadAuditLogs(0)">
          <input v-model="auditFilter.actor" type="text" placeholder="Tài khoản (VD: admin)" style="width: 155px" />
          <input v-model="auditFilter.action" type="text" placeholder="Hành động (VD: PRICE_UPDATE)" style="width: 195px" />
          <button type="submit" class="mc-btn mc-btn-navy mc-btn-sm">Lọc nhật ký</button>
        </form>
      </div>

      <div tabindex="0" role="region" aria-label="Bảng nhật ký bảo mật Audit Log" class="mc-table-wrap">
        <table class="mc-table">
          <thead>
            <tr>
              <th>Thời gian</th>
              <th>Người thực hiện</th>
              <th>Loại hành động</th>
              <th>Đối tượng</th>
              <th>Chi tiết thao tác</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="!auditPage.items?.length">
              <td colspan="5" class="mc-empty">Chưa có bản ghi Audit Log khớp bộ lọc.</td>
            </tr>
            <tr v-for="log in auditPage.items" :key="log.id">
              <td class="mc-tabular" style="white-space: nowrap">{{ formatDateTime(log.createdAt) }}</td>
              <td class="mc-tabular"><strong>{{ log.actorAccount }}</strong></td>
              <td><span class="mc-badge mc-badge-blue mc-tabular">{{ log.actionType }}</span></td>
              <td class="mc-tabular">{{ log.targetType }} {{ log.targetRef ? `#${log.targetRef}` : '' }}</td>
              <td>{{ log.summary }}</td>
            </tr>
          </tbody>
        </table>
      </div>

      <div v-if="auditPage.totalPages > 1" style="margin-top: 12px; display: flex; justify-content: flex-end; gap: 8px">
        <button
          type="button"
          class="mc-btn mc-btn-sm"
          :disabled="auditFilter.page <= 0"
          @click="loadAuditLogs(auditFilter.page - 1)"
        >
          Trang trước
        </button>
        <span class="mc-tabular" style="align-self: center; font-size: 12.5px">
          Trang {{ auditFilter.page + 1 }} / {{ auditPage.totalPages }}
        </span>
        <button
          type="button"
          class="mc-btn mc-btn-sm"
          :disabled="auditFilter.page + 1 >= auditPage.totalPages"
          @click="loadAuditLogs(auditFilter.page + 1)"
        >
          Trang sau
        </button>
      </div>
    </section>
  </div>
</template>

<style scoped>
.ac-root {
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.ac-create-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(175px, 1fr));
  gap: 12px;
}
</style>
