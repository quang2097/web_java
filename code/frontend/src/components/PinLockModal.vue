<script setup>
import { nextTick, ref, watch } from 'vue';
import { apiFetch } from '../api/http';
import { useAuthStore } from '../stores/auth';
import { useWorkspaceStore } from '../stores/workspace';

const emit = defineEmits(['logout']);

const auth = useAuthStore();
const workspace = useWorkspaceStore();

const dialogRef = ref(null);
const inputRef = ref(null);
const pinInput = ref('');
const pinError = ref('');
const escNoticeVisible = ref(false);
const busy = ref(false);

watch(
  () => auth.pinLocked,
  async (locked) => {
    await nextTick();
    const el = dialogRef.value;
    if (!el) return;
    if (locked) {
      pinInput.value = '';
      pinError.value = '';
      escNoticeVisible.value = false;
      if (!el.open) {
        el.showModal();
      }
      inputRef.value?.focus();
    } else if (el.open) {
      el.close();
    }
  },
  { immediate: true }
);

// Modern Web Guidance: chặn thoát màn hình khóa ca bằng phím Esc và thông báo lý do rõ ràng
function onCancelBlocked(event) {
  event.preventDefault();
  escNoticeVisible.value = true;
  inputRef.value?.focus();
}

function appendDigit(digit) {
  const maxLen = auth.user?.hasPin ? 4 : 72;
  if (pinInput.value.length < maxLen) {
    pinInput.value += String(digit);
    pinError.value = '';
  }
}

function clearPin() {
  pinInput.value = '';
  pinError.value = '';
}

async function submitUnlock() {
  if (busy.value) return;
  const code = pinInput.value.trim();
  if (!code) {
    pinError.value = auth.user?.hasPin
      ? 'Nhập đủ mã PIN 4 chữ số để mở khóa.'
      : 'Nhập mật khẩu đăng nhập của bạn để mở khóa.';
    return;
  }
  busy.value = true;
  pinError.value = '';
  try {
    await apiFetch('/api/auth/unlock-pin', {
      method: 'POST',
      body: { pinCode: code },
    });
    pinInput.value = '';
    escNoticeVisible.value = false;
    auth.unlockScreen();
  } catch (err) {
    pinInput.value = '';
    if (err.payload?.forceLogout) {
      workspace.clearWorkspace();
      auth.clearSession(err.message || 'Đã nhập sai PIN quá 5 lần. Vui lòng đăng nhập lại.');
      return;
    }
    pinError.value = err.message || 'Mã xác thực không đúng.';
  } finally {
    busy.value = false;
  }
}

function switchAccount() {
  auth.unlockScreen();
  emit('logout');
}
</script>

<template>
  <!-- Modern Web Guidance: Native <dialog> modal với closedby="none", không gắn thừa role="dialog" / aria-modal -->
  <dialog
    ref="dialogRef"
    closedby="none"
    aria-labelledby="pin-lock-title"
    class="pl-dialog"
    @cancel="onCancelBlocked"
  >
    <div class="pl-top-bar" aria-hidden="true"></div>
    <img src="/logo-marketchain.png" alt="Market Chain" class="pl-logo" width="136" height="40" />

    <h1 id="pin-lock-title">Màn hình quầy đang khóa tạm</h1>
    <p class="pl-sub">
      Phiên ca trực của <strong>{{ auth.user?.fullName }}</strong> vẫn duy trì ngầm cùng
      <strong class="mc-tabular">{{ workspace.cartItemCount }}</strong> sản phẩm trong giỏ hàng.
    </p>

    <form class="pl-form" @submit.prevent="submitUnlock">
      <div class="mc-field">
        <label for="pin-unlock-input">
          {{ auth.user?.hasPin ? 'Mã PIN mở khóa (4 chữ số)' : 'Mật khẩu tài khoản (bạn chưa đặt PIN 4 số)' }}
        </label>
        <p id="pin-esc-hint" :class="['pl-esc-hint', { 'pl-esc-visible': escNoticeVisible }]">
          Cần nhập đúng {{ auth.user?.hasPin ? 'mã PIN' : 'mật khẩu' }} hoặc chọn Đổi tài khoản khác để rời màn hình khóa.
        </p>
        <input
          id="pin-unlock-input"
          ref="inputRef"
          v-model="pinInput"
          type="password"
          :inputmode="auth.user?.hasPin ? 'numeric' : 'text'"
          :maxlength="auth.user?.hasPin ? 4 : 72"
          aria-describedby="pin-esc-hint"
          :placeholder="auth.user?.hasPin ? 'Nhập 4 chữ số PIN' : 'Nhập mật khẩu đăng nhập'"
          autofocus
          required
          :disabled="busy"
          class="pl-input mc-tabular"
        />
      </div>

      <div v-if="auth.user?.hasPin" class="pl-keypad" aria-label="Bàn phím số mở khóa nhanh">
        <button
          v-for="n in [1, 2, 3, 4, 5, 6, 7, 8, 9]"
          :key="n"
          type="button"
          class="mc-tabular"
          :disabled="busy"
          @click="appendDigit(n)"
        >
          {{ n }}
        </button>
        <button type="button" :disabled="busy" @click="clearPin">Xóa</button>
        <button type="button" class="mc-tabular" :disabled="busy" @click="appendDigit(0)">0</button>
        <button type="submit" class="pl-key-ok" :disabled="busy">Mở</button>
      </div>

      <p v-if="pinError" class="mc-alert mc-alert-error pl-err" role="alert">{{ pinError }}</p>

      <div class="pl-actions">
        <button type="submit" class="mc-btn mc-btn-primary" :disabled="busy">
          {{ busy ? 'Đang kiểm tra...' : 'Mở khóa tiếp tục bán' }}
        </button>
        <button type="button" class="mc-btn" :disabled="busy" @click="switchAccount">
          Đổi tài khoản khác
        </button>
      </div>
    </form>
  </dialog>
</template>

<style scoped>
.pl-dialog {
  width: min(410px, calc(100vw - 28px));
  border: 1px solid var(--mc-border);
  border-radius: 10px;
  padding: 26px 24px 22px;
  background: var(--mc-surface);
  color: var(--mc-ink);
  box-shadow: 0 24px 48px rgba(1, 24, 63, 0.34);
  position: relative;
}
.pl-top-bar {
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 5px;
  background: var(--mc-primary);
  border-radius: 10px 10px 0 0;
}
.pl-logo {
  height: 36px;
  width: auto;
  display: block;
}
.pl-dialog h1 {
  margin: 14px 0 6px;
  font-size: 20px;
  font-weight: 800;
  letter-spacing: -0.02em;
}
.pl-sub {
  margin: 0 0 14px;
  font-size: 13px;
  color: var(--mc-muted);
}
.pl-form {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
/* Giữ cố định không gian dòng nhắc bằng visibility để nút không bị nhảy dưới con trỏ chuột */
.pl-esc-hint {
  margin: 0;
  font-size: 12px;
  color: var(--mc-warn);
  visibility: hidden;
  min-height: 17px;
}
.pl-esc-visible {
  visibility: visible;
}
.pl-input {
  min-height: 44px;
  font-size: 17px;
  font-weight: 700;
  text-align: center;
  letter-spacing: 0.2em;
}
.pl-keypad {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}
.pl-keypad button {
  height: 42px;
  border-radius: 7px;
  border: 1px solid var(--mc-border);
  background: var(--mc-canvas);
  color: var(--mc-ink);
  font-size: 15px;
  font-weight: 700;
}
.pl-keypad button:hover:not(:disabled) {
  background: #e2e8f0;
}
.pl-key-ok {
  background: var(--mc-primary) !important;
  border-color: var(--mc-primary) !important;
  color: #ffffff !important;
}
.pl-err {
  margin: 0;
}
.pl-actions {
  display: grid;
  grid-template-columns: 1fr;
  gap: 8px;
  margin-top: 2px;
}
</style>
