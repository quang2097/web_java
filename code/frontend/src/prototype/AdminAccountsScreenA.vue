<!-- PROTOTYPE (throwaway): Screen 8 in Style A - Staff Accounts, UML Password Approval & Security Audit Log (Features 2, 3 & 11) -->
<script setup>
import { computed, reactive, ref, watch } from 'vue';
import AppShellA from './AppShellA.vue';
import { activeRole, addAuditLog, protoState, ROLE_LABELS, setActorRole } from './store';

defineProps({
  remainingText: { type: String, required: true },
});
const emit = defineEmits(['logout']);

const subTab = ref('accounts'); // 'accounts' | 'audit'
const auditFilter = ref('');

// Theo đúng Biểu đồ ca sử dụng:
// - Quản lý (MANAGER) chỉ được tạo tài khoản STAFF và xử lý yêu cầu đổi mật khẩu của STAFF.
// - Admin (ADMIN) được tạo tài khoản STAFF, MANAGER, ADMIN và xử lý yêu cầu của cả STAFF lẫn MANAGER.
const creatableRoles = computed(() => {
  if (activeRole.value === 'ADMIN') {
    return [
      { value: 'STAFF', label: 'Nhân viên (STAFF)' },
      { value: 'MANAGER', label: 'Quản lý (MANAGER)' },
      { value: 'ADMIN', label: 'Quản trị viên (ADMIN)' },
    ];
  }
  return [{ value: 'STAFF', label: 'Nhân viên (STAFF)' }];
});

const newAcc = reactive({
  employeeCode: '',
  fullName: '',
  email: '',
  accountName: '',
  warehouseCode: 'CH-Q1',
  pinCode: '1234',
  role: 'STAFF',
  initialPassword: '',
});

watch(activeRole, (nextRole) => {
  if (nextRole !== 'ADMIN') newAcc.role = 'STAFF';
});

const createMsg = ref('');
const createErr = ref(false);

function handleCreateAccount() {
  const code = newAcc.employeeCode.trim().toUpperCase();
  const name = newAcc.fullName.trim();
  const acc = newAcc.accountName.trim();
  const pw = newAcc.initialPassword;

  if (!code || !name || acc.length < 3) {
    createErr.value = true;
    createMsg.value = 'Nhập đủ mã nhân viên, họ tên và tên tài khoản (từ 3 ký tự).';
    return;
  }
  if (pw.length < 12 || pw.length > 72) {
    createErr.value = true;
    createMsg.value = 'Mật khẩu khởi tạo phải từ 12 đến 72 ký tự ASCII.';
    return;
  }
  if (protoState.accounts.some((a) => a.accountName === acc || a.employeeCode === code)) {
    createErr.value = true;
    createMsg.value = 'Mã nhân viên hoặc tên tài khoản đã tồn tại trên hệ thống.';
    return;
  }

  const assignedRole = activeRole.value === 'ADMIN' ? newAcc.role : 'STAFF';
  protoState.accounts.unshift({
    id: Date.now(),
    employeeCode: code,
    fullName: name,
    email: newAcc.email.trim() || `${acc}@marketchain.vn`,
    accountName: acc,
    warehouseCode: newAcc.warehouseCode,
    pinCode: newAcc.pinCode || '1234',
    role: assignedRole,
    enabled: true,
    version: 0,
  });

  addAuditLog('ACCOUNT_CREATE', acc, `Cấp tài khoản ${ROLE_LABELS[assignedRole]} (${code}) tại ${newAcc.warehouseCode}`);
  createErr.value = false;
  createMsg.value = `Đã tạo tài khoản ${acc} (${ROLE_LABELS[assignedRole]}).`;
  protoState.lastActionNote = `Tạo tài khoản ${acc}`;
  newAcc.employeeCode = '';
  newAcc.fullName = '';
  newAcc.email = '';
  newAcc.accountName = '';
  newAcc.initialPassword = '';
}

function canManageTarget(targetRole) {
  if (activeRole.value === 'ADMIN') return true;
  if (activeRole.value === 'MANAGER') return targetRole === 'STAFF';
  return false;
}

function toggleAccountEnabled(accRow) {
  if (!canManageTarget(accRow.role)) return;
  accRow.enabled = !accRow.enabled;
  accRow.version += 1;
  addAuditLog(
    accRow.enabled ? 'ACCOUNT_UNLOCK' : 'ACCOUNT_LOCK',
    accRow.accountName,
    `${accRow.enabled ? 'Mở khóa' : 'Khóa'} tài khoản nhân sự, tăng version=${accRow.version}`
  );
  protoState.lastActionNote = `${accRow.enabled ? 'Mở khóa' : 'Khóa'} tài khoản ${accRow.accountName}`;
}

const tempPasswords = reactive({});
const approveFeedback = ref('');

function approveRequest(req) {
  if (!canManageTarget(req.targetRole)) return;
  const issuedPw = (tempPasswords[req.id] || 'MarketChain@2026').trim();
  if (issuedPw.length < 12) {
    approveFeedback.value = 'Mật khẩu cấp mới cần tối thiểu 12 ký tự.';
    return;
  }
  req.status = 'APPROVED';
  const targetAcc = protoState.accounts.find((a) => a.accountName === req.accountName);
  if (targetAcc) targetAcc.version += 1;
  addAuditLog('PW_RESET_APPROVE', req.accountName, `Phê duyệt cấp lại mật khẩu cho ${req.fullName}, tăng version bảo mật`);
  approveFeedback.value = `Đã đặt lại mật khẩu cho ${req.fullName} (${req.accountName}) và tăng version bảo mật.`;
  protoState.lastActionNote = `Đã duyệt đổi MK cho ${req.accountName}`;
}

function rejectRequest(req) {
  if (!canManageTarget(req.targetRole)) return;
  req.status = 'REJECTED';
  addAuditLog('PW_RESET_REJECT', req.accountName, `Từ chối yêu cầu cấp lại mật khẩu của ${req.fullName}`);
  approveFeedback.value = `Đã từ chối yêu cầu của ${req.accountName}.`;
}

const filteredAuditLogs = computed(() => {
  const q = auditFilter.value.trim().toLowerCase();
  return protoState.auditLogs.filter(
    (l) =>
      !q ||
      l.actor.toLowerCase().includes(q) ||
      l.action.toLowerCase().includes(q) ||
      l.target.toLowerCase().includes(q) ||
      l.detail.toLowerCase().includes(q)
  );
});
</script>

<template>
  <AppShellA
    title="Nhân sự, Duyệt Mật khẩu &amp; Lịch sử Thao tác"
    :subtitle="
      activeRole === 'ADMIN'
        ? 'Quyền Quản trị viên: Tạo tài khoản 3 cấp, phê duyệt cấp lại mật khẩu toàn chuỗi và tra cứu lịch sử thao tác.'
        : 'Quyền Quản lý: Tạo tài khoản Nhân viên, xử lý yêu cầu mật khẩu cấp Nhân viên và xem lịch sử hoạt động tại cửa hàng.'
    "
    :remaining-text="remainingText"
    @logout="emit('logout')"
  >
    <div v-if="activeRole === 'STAFF'" class="adm-restricted">
      <h2>Giới hạn quyền truy cập</h2>
      <p>
        Tài khoản Nhân viên không có quyền truy cập mục quản lý nhân sự. Chọn vai trò bên dưới để xem thử giao diện của Quản lý hoặc Quản trị viên.
      </p>
      <div class="adm-switch-btns">
        <button type="button" @click="setActorRole('MANAGER')">Xem dưới quyền Quản lý</button>
        <button type="button" class="adm-btn-primary" @click="setActorRole('ADMIN')">Xem dưới quyền Quản trị viên</button>
      </div>
    </div>

    <div v-else>
      <div class="adm-tabs" role="tablist">
        <button
          type="button"
          role="tab"
          :aria-selected="subTab === 'accounts'"
          :class="['adm-tab', { 'adm-tab-active': subTab === 'accounts' }]"
          @click="subTab = 'accounts'"
        >
          Tài khoản &amp; Duyệt mật khẩu ({{ protoState.accounts.length }})
        </button>
        <button
          type="button"
          role="tab"
          :aria-selected="subTab === 'audit'"
          :class="['adm-tab', { 'adm-tab-active': subTab === 'audit' }]"
          @click="subTab = 'audit'"
        >
          Lịch sử thao tác bảo mật ({{ protoState.auditLogs.length }})
        </button>
      </div>

      <!-- TAB 1: NHÂN SỰ & DUYỆT MẬT KHẨU -->
      <div v-if="subTab === 'accounts'" class="adm-grid">
        <section aria-label="Tạo và quản lý tài khoản">
          <h2 class="adm-sec-title">Cấp tài khoản nhân sự mới</h2>
          <p class="adm-sec-note">
            {{
              activeRole === 'ADMIN'
                ? 'Chọn vai trò Nhân viên, Quản lý hoặc Quản trị viên, kèm điểm bán và mã PIN 4 số mở khóa nhanh.'
                : 'Theo phân quyền Quản lý, tài khoản tạo mới mặc định thuộc vai trò Nhân viên.'
            }}
          </p>

          <form class="adm-form" @submit.prevent="handleCreateAccount" novalidate>
            <div class="adm-row-3">
              <div class="adm-field">
                <label for="na-code">Mã nhân viên</label>
                <input id="na-code" v-model="newAcc.employeeCode" placeholder="Ví dụ: NV045" required />
              </div>
              <div class="adm-field">
                <label for="na-role">Vai trò</label>
                <select id="na-role" v-model="newAcc.role" :disabled="creatableRoles.length === 1">
                  <option v-for="r in creatableRoles" :key="r.value" :value="r.value">{{ r.label }}</option>
                </select>
              </div>
              <div class="adm-field">
                <label for="na-wh">Điểm làm việc</label>
                <select id="na-wh" v-model="newAcc.warehouseCode">
                  <option v-for="w in protoState.warehouses" :key="w.id" :value="w.code">{{ w.code }}</option>
                </select>
              </div>
            </div>

            <div class="adm-row-2">
              <div class="adm-field">
                <label for="na-name">Họ và tên</label>
                <input id="na-name" v-model="newAcc.fullName" placeholder="Nhập họ và tên" required />
              </div>
              <div class="adm-field">
                <label for="na-mail">Email nhận OTP</label>
                <input id="na-mail" v-model="newAcc.email" type="email" placeholder="ten@marketchain.vn" />
              </div>
            </div>

            <div class="adm-row-3">
              <div class="adm-field">
                <label for="na-acc">Tên đăng nhập</label>
                <input id="na-acc" v-model="newAcc.accountName" placeholder="Từ 3 đến 64 ký tự" required />
              </div>
              <div class="adm-field">
                <label for="na-pin">Mã PIN khóa ca</label>
                <input id="na-pin" v-model="newAcc.pinCode" maxlength="4" placeholder="1234" class="adm-tabular" />
              </div>
              <div class="adm-field">
                <div class="adm-label-line">
                  <label for="na-pw">Mật khẩu đầu</label>
                  <button type="button" class="adm-fill-btn" @click="newAcc.initialPassword = 'MarketChain@2026'">
                    Điền mẫu
                  </button>
                </div>
                <input id="na-pw" v-model="newAcc.initialPassword" type="text" placeholder="12-72 ký tự" required />
              </div>
            </div>

            <p v-if="createMsg" role="status" :class="['adm-msg', createErr ? 'adm-msg-err' : 'adm-msg-ok']">
              {{ createMsg }}
            </p>

            <button type="submit" class="adm-submit">Tạo tài khoản</button>
          </form>

          <h3 class="adm-subhead">Danh sách tài khoản hiện có</h3>
          <div class="adm-table-wrap">
            <table class="adm-table">
              <thead>
                <tr>
                  <th>Nhân sự &amp; Điểm bán</th>
                  <th>Tài khoản &amp; PIN</th>
                  <th>Vai trò</th>
                  <th>Trạng thái</th>
                  <th class="adm-right">Thao tác</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="acc in protoState.accounts" :key="acc.id">
                  <td>
                    <strong class="adm-strong">{{ acc.fullName }}</strong>
                    <span class="adm-meta adm-tabular">{{ acc.employeeCode }} | {{ acc.warehouseCode }} | v{{ acc.version }}</span>
                  </td>
                  <td class="adm-tabular">
                    <strong class="adm-strong">{{ acc.accountName }}</strong>
                    <span class="adm-meta">PIN: {{ acc.pinCode }}</span>
                  </td>
                  <td>{{ ROLE_LABELS[acc.role] }}</td>
                  <td>
                    <span :class="acc.enabled ? 'adm-tag-on' : 'adm-tag-off'">
                      {{ acc.enabled ? 'Hoạt động' : 'Đã khóa' }}
                    </span>
                  </td>
                  <td class="adm-right">
                    <button
                      v-if="canManageTarget(acc.role) && acc.accountName !== protoState.currentUser.accountName"
                      type="button"
                      class="adm-inline-btn"
                      @click="toggleAccountEnabled(acc)"
                    >
                      {{ acc.enabled ? 'Khóa' : 'Mở khóa' }}
                    </button>
                    <span v-else class="adm-muted-sm">Cố định</span>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </section>

        <!-- Cột phải: Xử lý yêu cầu đổi mật khẩu -->
        <section class="adm-req-col" aria-label="Xử lý yêu cầu đổi mật khẩu">
          <h2 class="adm-sec-title">Yêu cầu đổi mật khẩu chờ xử lý</h2>
          <p class="adm-sec-note">
            {{
              activeRole === 'ADMIN'
                ? 'Hiển thị đầy đủ yêu cầu của cả Nhân viên và Quản lý.'
                : 'Bạn chỉ duyệt được yêu cầu của Nhân viên; yêu cầu của Quản lý cần Quản trị viên.'
            }}
          </p>

          <p v-if="approveFeedback" role="status" class="adm-msg adm-msg-ok">
            {{ approveFeedback }}
          </p>

          <div class="adm-req-list">
            <article v-for="req in protoState.passwordRequests" :key="req.id" class="adm-req-item">
              <div class="adm-req-top">
                <div>
                  <strong>{{ req.fullName }}</strong>
                  <span class="adm-meta adm-tabular">
                    {{ req.employeeCode }} | {{ req.accountName }} | {{ ROLE_LABELS[req.targetRole] }}
                  </span>
                </div>
                <span
                  :class="[
                    'adm-status-pill',
                    req.status === 'PENDING'
                      ? 'adm-st-pending'
                      : req.status === 'APPROVED'
                      ? 'adm-st-approved'
                      : 'adm-st-rejected',
                  ]"
                >
                  {{ req.status === 'PENDING' ? 'Chờ duyệt' : req.status === 'APPROVED' ? 'Đã cấp lại' : 'Đã từ chối' }}
                </span>
              </div>

              <p class="adm-req-reason">{{ req.reason }} ({{ req.createdAt }})</p>

              <div v-if="req.status === 'PENDING'">
                <div v-if="canManageTarget(req.targetRole)" class="adm-approve-bar">
                  <input
                    v-model="tempPasswords[req.id]"
                    type="text"
                    placeholder="Mật khẩu mới (mặc định: MarketChain@2026)"
                  />
                  <button type="button" class="adm-approve-btn" @click="approveRequest(req)">Cấp mật khẩu</button>
                  <button type="button" class="adm-reject-btn" @click="rejectRequest(req)">Từ chối</button>
                </div>
                <p v-else class="adm-escalate">
                  Yêu cầu của cấp Quản lý chỉ do Quản trị viên xử lý.
                </p>
              </div>
            </article>
          </div>
        </section>
      </div>

      <!-- TAB 2: NHẬT KÝ KIỂM TOÁN BẤT BIẾN (AUDIT LOG - FEATURE 11) -->
      <section v-else aria-label="Nhật ký kiểm toán hệ thống">
        <div class="adm-audit-bar">
          <p class="adm-sec-note" style="margin: 0">
            Ghi nhận tự động mọi thao tác nhạy cảm: đổi giá bán, mở/kết ca, khóa tài khoản, duyệt mật khẩu và nhập kho AI Không chạm.
          </p>
          <input v-model="auditFilter" type="text" placeholder="Lọc theo tài khoản, mã tác vụ hoặc đối tượng..." />
        </div>

        <div class="adm-table-wrap">
          <table class="adm-table">
            <thead>
              <tr>
                <th>Thời điểm</th>
                <th>Tác nhân thực hiện</th>
                <th>Mã hành động</th>
                <th>Đối tượng tác động</th>
                <th>Chi tiết thay đổi</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="log in filteredAuditLogs" :key="log.id">
                <td class="adm-tabular" style="white-space: nowrap">{{ log.time }}</td>
                <td><strong>{{ log.actor }}</strong></td>
                <td><span class="adm-action-code adm-tabular">{{ log.action }}</span></td>
                <td class="adm-tabular">{{ log.target }}</td>
                <td>{{ log.detail }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </div>
  </AppShellA>
</template>

<style scoped>
.adm-tabular { font-variant-numeric: tabular-nums; }
.adm-restricted { max-width: 520px; padding: 24px 0; }
.adm-restricted h2 { margin: 0; font-size: 20px; color: #01183f; }
.adm-restricted p { margin: 8px 0 18px; font-size: 14px; line-height: 1.6; color: #475569; }
.adm-switch-btns { display: flex; flex-wrap: wrap; gap: 10px; }
.adm-switch-btns button {
  height: 40px;
  padding: 0 16px;
  border-radius: 7px;
  border: 1px solid #cbd5e1;
  background: #ffffff;
  color: #01183f;
  font-size: 13px;
  font-weight: 600;
}
.adm-btn-primary {
  background: #0059fd !important;
  border-color: #0059fd !important;
  color: #ffffff !important;
}
.adm-tabs { display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 18px; }
.adm-tab {
  border: 1px solid #cbd5e1;
  background: #ffffff;
  color: #475569;
  padding: 8px 14px;
  border-radius: 7px;
  font-size: 13px;
  font-weight: 600;
}
.adm-tab-active {
  background: #0059fd;
  border-color: #0059fd;
  color: #ffffff;
}
.adm-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.25fr) minmax(0, 1fr);
  gap: 30px;
  align-items: start;
}
.adm-grid > section { min-width: 0; }
.adm-sec-title { margin: 0; font-size: 17px; color: #01183f; }
.adm-sec-note { margin: 5px 0 16px; font-size: 13px; color: #475569; line-height: 1.5; }
.adm-form {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding-bottom: 22px;
  border-bottom: 1px solid #e2e8f0;
}
.adm-row-2 { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 10px; }
.adm-row-3 { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1.1fr) minmax(0, 0.9fr); gap: 10px; }
.adm-field label {
  display: block;
  font-size: 12px;
  font-weight: 600;
  color: #01183f;
  margin-bottom: 5px;
}
.adm-label-line {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 5px;
}
.adm-label-line label { margin-bottom: 0; }
.adm-fill-btn {
  border: 0;
  background: none;
  padding: 0;
  font-size: 12px;
  font-weight: 600;
  color: #0059fd;
}
.adm-field input,
.adm-field select,
.adm-audit-bar input {
  width: 100%;
  height: 40px;
  padding: 0 11px;
  border: 1px solid #cbd5e1;
  border-radius: 7px;
  font-size: 13px;
  color: #01183f !important;
  background: #ffffff !important;
  font-family: inherit;
}
.adm-msg { margin: 0; padding: 10px 13px; border-radius: 7px; font-size: 12px; }
.adm-msg-err { background: #fef2f2; border: 1px solid #fecaca; color: #991b1b; }
.adm-msg-ok { background: #eff6ff; border: 1px solid #bfdbfe; color: #1e3a8a; margin-bottom: 12px; }
.adm-submit {
  height: 42px;
  border: 0;
  border-radius: 7px;
  background: #0059fd;
  color: #ffffff;
  font-size: 13px;
  font-weight: 600;
}
.adm-submit:hover { background: #0047cc; }
.adm-subhead { margin: 20px 0 10px; font-size: 14px; color: #01183f; }
.adm-table-wrap { border: 1px solid #e2e8f0; border-radius: 8px; overflow-x: auto; }
.adm-table { width: 100%; border-collapse: collapse; font-size: 12px; text-align: left; }
.adm-table th {
  background: #f8fafc;
  color: #091e3a;
  font-weight: 600;
  padding: 10px 12px;
  border-bottom: 1px solid #e2e8f0;
}
.adm-table td { padding: 10px 12px; border-bottom: 1px solid #f1f5f9; vertical-align: middle; }
.adm-table tbody tr:last-child td { border-bottom: 0; }
.adm-strong { display: block; color: #01183f; }
.adm-meta { display: block; color: #64748b; margin-top: 2px; font-size: 12px; }
.adm-right { text-align: right; }
.adm-tag-on { color: #0059fd; font-weight: 600; }
.adm-tag-off { color: #b91c1c; font-weight: 600; }
.adm-inline-btn {
  border: 1px solid #cbd5e1;
  background: #ffffff;
  border-radius: 5px;
  padding: 4px 8px;
  font-size: 12px;
  font-weight: 600;
  color: #01183f;
}
.adm-inline-btn:hover { border-color: #0059fd; color: #0059fd; }
.adm-muted-sm { color: #94a3b8; }
.adm-req-col { border-left: 1px solid #e2e8f0; padding-left: 26px; }
.adm-req-list { display: flex; flex-direction: column; border-top: 1px solid #e2e8f0; }
.adm-req-item { padding: 14px 0; border-bottom: 1px solid #e2e8f0; }
.adm-req-top { display: flex; justify-content: space-between; align-items: flex-start; gap: 10px; font-size: 13px; }
.adm-status-pill { padding: 3px 8px; border-radius: 5px; font-size: 12px; font-weight: 600; white-space: nowrap; }
.adm-st-pending { background: #eff6ff; color: #0059fd; }
.adm-st-approved { background: #ecfdf5; color: #047857; }
.adm-st-rejected { background: #f1f5f9; color: #64748b; }
.adm-req-reason { margin: 7px 0 9px; font-size: 12px; color: #475569; line-height: 1.5; }
.adm-approve-bar { display: flex; flex-wrap: wrap; gap: 8px; }
.adm-approve-bar input {
  flex: 1;
  min-width: 180px;
  height: 36px;
  padding: 0 10px;
  border: 1px solid #cbd5e1;
  border-radius: 6px;
  background: #ffffff !important;
  color: #01183f !important;
  font-size: 12px;
}
.adm-approve-btn {
  height: 36px;
  padding: 0 12px;
  border: 0;
  border-radius: 6px;
  background: #0059fd;
  color: #ffffff;
  font-size: 12px;
  font-weight: 600;
}
.adm-reject-btn {
  height: 36px;
  padding: 0 12px;
  border: 1px solid #cbd5e1;
  border-radius: 6px;
  background: #ffffff;
  color: #475569;
  font-size: 12px;
  font-weight: 600;
}
.adm-escalate { margin: 0; font-size: 12px; color: #64748b; font-style: italic; }

.adm-audit-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 14px;
}
.adm-audit-bar input { max-width: 320px; }
.adm-action-code {
  display: inline-block;
  padding: 2px 7px;
  border-radius: 4px;
  background: #eff6ff;
  color: #0059fd;
  font-weight: 700;
}
@media (max-width: 1040px) {
  .adm-grid { grid-template-columns: 1fr; }
  .adm-req-col { border-left: 0; border-top: 1px solid #e2e8f0; padding-left: 0; padding-top: 22px; }
  .adm-row-2, .adm-row-3 { grid-template-columns: 1fr; }
}
</style>
