<!-- PROTOTYPE (throwaway): Complete 8-screen Market Chain prototype in Style A + Brand Blue (#0059FD / #091E3A), covering Features 1-13 of PRD v1.3 -->
<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue';
import AuthScreenA from './AuthScreenA.vue';
import PosScreenA from './PosScreenA.vue';
import CatalogScreenA from './CatalogScreenA.vue';
import InventoryScreenA from './InventoryScreenA.vue';
import CustomersInvoicesScreenA from './CustomersInvoicesScreenA.vue';
import DashboardScreenA from './DashboardScreenA.vue';
import AdminAccountsScreenA from './AdminAccountsScreenA.vue';
import OverlaysA from './OverlaysA.vue';
import PrototypeSwitcher from './PrototypeSwitcher.vue';
import { addAuditLog, protoState, setActorRole, setScreen } from './store';

const isPrototype = true;

const accountName = ref('');
const password = ref('');
const visible = ref(false);
const busy = ref(false);
const message = ref('');
const isError = ref(false);

let accessToken = null;
let countdownTimer;

// Hiển thị thời lượng còn lại của phiên ca trực 12 giờ (Feature 1)
const remainingText = computed(() => {
  const totalSec = Math.max(0, protoState.shiftRemainingSeconds || 0);
  const hrs = Math.floor(totalSec / 3600);
  const mins = Math.floor((totalSec % 3600) / 60);
  const secs = totalSec % 60;
  return `${String(hrs).padStart(2, '0')}:${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
});

function startShiftSessionTimer(seconds = 43200) {
  clearInterval(countdownTimer);
  protoState.shiftRemainingSeconds = seconds;
  countdownTimer = setInterval(() => {
    protoState.shiftRemainingSeconds = Math.max(0, protoState.shiftRemainingSeconds - 1);
  }, 1000);
}

onMounted(() => startShiftSessionTimer(protoState.shiftRemainingSeconds || 39420));
onUnmounted(() => clearInterval(countdownTimer));

async function login() {
  if (busy.value) return;
  const trimmed = accountName.value.trim();
  if (trimmed.length < 3 || !password.value) {
    isError.value = true;
    message.value = 'Kiểm tra lại tên tài khoản (3 đến 64 ký tự) và mật khẩu.';
    return;
  }

  busy.value = true;
  message.value = '';
  isError.value = false;

  try {
    const response = await fetch('/api/auth/login', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ accountName: trimmed, password: password.value }),
    });
    if (response.ok) {
      const data = await response.json();
      accessToken = data.accessToken;
      protoState.currentUser = {
        id: 1,
        employeeCode: 'NV001',
        fullName: data.user.fullName,
        accountName: data.user.accountName,
        pinCode: '1234',
        warehouseId: 2,
        roles: data.user.roles,
      };
      password.value = '';
      visible.value = false;
      startShiftSessionTimer(43200);
      setScreen('pos', `Đăng nhập thành công (${data.user.accountName})`);
      return;
    }
    if (!isPrototype || response.status === 401 || response.status === 400) {
      isError.value = true;
      message.value =
        response.status === 401
          ? 'Tên tài khoản hoặc mật khẩu không đúng, hoặc tài khoản đã bị khóa.'
          : 'Kiểm tra lại tên tài khoản và mật khẩu.';
      return;
    }
  } catch {
    if (!isPrototype) {
      isError.value = true;
      message.value = 'Không thể kết nối máy chủ. Thử lại sau.';
      busy.value = false;
      return;
    }
  } finally {
    busy.value = false;
  }

  // PROTOTYPE in-memory login when backend is offline during UI review
  const matched = protoState.accounts.find((a) => a.accountName === trimmed);
  if (matched && !matched.enabled) {
    isError.value = true;
    message.value = 'Tên tài khoản hoặc mật khẩu không đúng, hoặc tài khoản đã bị khóa.';
    return;
  }
  if (matched) {
    protoState.currentUser = {
      id: matched.id,
      employeeCode: matched.employeeCode,
      fullName: matched.fullName,
      accountName: matched.accountName,
      email: matched.email,
      pinCode: matched.pinCode || '1234',
      warehouseId: 2,
      roles: [matched.role],
    };
  } else {
    const inferred = trimmed.includes('admin') ? 'ADMIN' : trimmed.includes('quanly') ? 'MANAGER' : 'STAFF';
    setActorRole(inferred);
    protoState.currentUser.accountName = trimmed;
  }
  addAuditLog('AUTH_LOGIN', protoState.currentUser.accountName, 'Đăng nhập mở phiên ca trực 12 tiếng');
  password.value = '';
  visible.value = false;
  startShiftSessionTimer(43200);
  setScreen('pos', `Đăng nhập ca 12h (${trimmed})`);
}

async function logout() {
  if (accessToken) {
    try {
      await fetch('/api/auth/logout', {
        method: 'POST',
        headers: { Authorization: `Bearer ${accessToken}` },
      });
    } catch {}
  }
  accessToken = null;
  password.value = '';
  visible.value = false;
  isError.value = false;
  message.value = 'Bạn đã kết thúc phiên đăng nhập.';
  setScreen('login', 'Đã đăng xuất');
}
</script>

<template>
  <AuthScreenA
    v-if="protoState.screen === 'login' || protoState.screen === 'password'"
    :mode="protoState.screen"
    v-model:accountName="accountName"
    v-model:password="password"
    :visible="visible"
    :busy="busy"
    :message="message"
    :is-error="isError"
    @toggle-visible="visible = !visible"
    @login="login"
  />

  <PosScreenA
    v-else-if="protoState.screen === 'pos'"
    :remaining-text="remainingText"
    @logout="logout"
  />

  <CatalogScreenA
    v-else-if="protoState.screen === 'catalog'"
    :remaining-text="remainingText"
    @logout="logout"
  />

  <InventoryScreenA
    v-else-if="protoState.screen === 'inventory'"
    :remaining-text="remainingText"
    @logout="logout"
  />

  <CustomersInvoicesScreenA
    v-else-if="protoState.screen === 'customers'"
    :remaining-text="remainingText"
    @logout="logout"
  />

  <DashboardScreenA
    v-else-if="protoState.screen === 'dashboard'"
    :remaining-text="remainingText"
    @logout="logout"
  />

  <AdminAccountsScreenA
    v-else
    :remaining-text="remainingText"
    @logout="logout"
  />

  <OverlaysA @logout="logout" />
  <PrototypeSwitcher v-if="isPrototype" />
</template>
