<script setup>
import { reactive, ref } from 'vue';
import { apiFetch } from '../api/http';
import { useAuthStore } from '../stores/auth';

const auth = useAuthStore();

// 1. Đổi mật khẩu cá nhân (12-72 ký tự ASCII)
const pwForm = reactive({
  currentPassword: '',
  newPassword: '',
  confirmPassword: '',
  show: false,
});
const pwBusy = ref(false);
const pwMsg = ref('');
const pwErr = ref(false);

async function submitChangePassword() {
  if (pwBusy.value) return;
  if (pwForm.newPassword !== pwForm.confirmPassword) {
    pwErr.value = true;
    pwMsg.value = 'Xác nhận mật khẩu mới chưa khớp.';
    return;
  }
  pwBusy.value = true;
  pwMsg.value = '';
  pwErr.value = false;
  try {
    await apiFetch('/api/auth/change-password', {
      method: 'POST',
      body: {
        currentPassword: pwForm.currentPassword,
        newPassword: pwForm.newPassword,
        confirmPassword: pwForm.confirmPassword,
      },
    });
    // Đổi mật khẩu tăng accounts.version và thu hồi phiên ca 12h cũ -> yêu cầu đăng nhập lại bằng mật khẩu mới
    auth.clearSession('Đã đổi mật khẩu thành công. Vui lòng đăng nhập lại bằng mật khẩu mới.');
  } catch (err) {
    pwErr.value = true;
    pwMsg.value = err.message;
  } finally {
    pwBusy.value = false;
  }
}

// 2. Đặt / Đổi mã PIN 4 số khóa màn hình nhanh (không làm hỏng JWT đang dùng)
const pinForm = reactive({
  currentPassword: '',
  pinCode: '',
});
const pinBusy = ref(false);
const pinMsg = ref('');
const pinErr = ref(false);

async function submitSetPin() {
  if (pinBusy.value) return;
  pinBusy.value = true;
  pinMsg.value = '';
  pinErr.value = false;
  try {
    await apiFetch('/api/auth/pin', {
      method: 'PUT',
      body: {
        currentPassword: pinForm.currentPassword,
        pinCode: pinForm.pinCode.trim(),
      },
    });
    await auth.refreshProfile();
    pinErr.value = false;
    pinMsg.value = 'Đã lưu mã PIN 4 chữ số. Phiên ca trực và giỏ hàng hiện tại vẫn giữ nguyên.';
    pinForm.currentPassword = '';
    pinForm.pinCode = '';
  } catch (err) {
    pinErr.value = true;
    pinMsg.value = err.message;
  } finally {
    pinBusy.value = false;
  }
}
</script>

<template>
  <div class="mc-grid-2">
    <!-- Cột 1: Mã PIN 4 chữ số khóa màn hình ca trực -->
    <section class="mc-panel">
      <div class="mc-panel-head">
        <div>
          <h2>Mã PIN 4 số mở khóa nhanh</h2>
          <p>Dùng để mở khóa quầy thu ngân khi rời máy ngắn hạn mà không mất giỏ hàng.</p>
        </div>
        <span :class="['mc-badge', auth.user?.hasPin ? 'mc-badge-green' : 'mc-badge-amber']">
          {{ auth.user?.hasPin ? 'Đã thiết lập PIN' : 'Chưa đặt PIN' }}
        </span>
      </div>

      <div v-if="pinMsg" :class="['mc-alert', pinErr ? 'mc-alert-error' : 'mc-alert-success']" style="margin-bottom: 14px">
        {{ pinMsg }}
      </div>

      <form class="pw-stack" @submit.prevent="submitSetPin">
        <div class="mc-field">
          <label for="pin-curr-pw">Mật khẩu đăng nhập hiện tại</label>
          <p id="pin-curr-hint" class="mc-field-hint">Xác nhận chính chủ tài khoản trước khi đổi mã PIN khóa màn hình.</p>
          <input
            id="pin-curr-pw"
            v-model="pinForm.currentPassword"
            type="password"
            autocomplete="current-password"
            aria-describedby="pin-curr-hint"
            placeholder="Nhập mật khẩu hiện tại"
            required
            :disabled="pinBusy"
          />
        </div>

        <div class="mc-field">
          <label for="pin-new-code">Mã PIN mới (4 chữ số)</label>
          <p id="pin-new-hint" class="mc-field-hint">
            Gồm đúng 4 chữ số từ 0000 đến 9999. Nhập sai quá 5 lần khi mở khóa sẽ buộc đăng nhập lại.
          </p>
          <input
            id="pin-new-code"
            v-model="pinForm.pinCode"
            type="text"
            inputmode="numeric"
            pattern="\d{4}"
            maxlength="4"
            aria-describedby="pin-new-hint"
            placeholder="Ví dụ: 2468"
            class="pw-pin-box mc-tabular"
            required
            :disabled="pinBusy"
          />
          <p class="mc-field-error">Mã PIN bắt buộc gồm đúng 4 chữ số.</p>
        </div>

        <button type="submit" class="mc-btn mc-btn-primary" :disabled="pinBusy">
          {{ pinBusy ? 'Đang lưu mã PIN...' : 'Lưu mã PIN 4 chữ số' }}
        </button>
      </form>
    </section>

    <!-- Cột 2: Đổi mật khẩu đăng nhập (12-72 ký tự) -->
    <section class="mc-panel">
      <div class="mc-panel-head">
        <div>
          <h2>Đổi mật khẩu đăng nhập</h2>
          <p>Sau khi đổi mật khẩu, mọi phiên ca cũ trên các thiết bị sẽ được thu hồi để bảo mật.</p>
        </div>
      </div>

      <div v-if="pwMsg" :class="['mc-alert', pwErr ? 'mc-alert-error' : 'mc-alert-success']" style="margin-bottom: 14px">
        {{ pwMsg }}
      </div>

      <form class="pw-stack" @submit.prevent="submitChangePassword">
        <div class="mc-field">
          <label for="chg-curr">Mật khẩu hiện tại</label>
          <input
            id="chg-curr"
            v-model="pwForm.currentPassword"
            :type="pwForm.show ? 'text' : 'password'"
            autocomplete="current-password"
            placeholder="Nhập mật khẩu đang dùng"
            required
            :disabled="pwBusy"
          />
        </div>

        <div class="mc-field">
          <label for="chg-new">Mật khẩu mới</label>
          <p id="chg-new-hint" class="mc-field-hint">
            Từ 12 đến 72 ký tự ASCII không dấu (chữ hoa, chữ thường, số và ký tự đặc biệt).
          </p>
          <input
            id="chg-new"
            v-model="pwForm.newPassword"
            :type="pwForm.show ? 'text' : 'password'"
            autocomplete="new-password"
            minlength="12"
            maxlength="72"
            pattern="[\x20-\x7E]{12,72}"
            aria-describedby="chg-new-hint"
            placeholder="Tối thiểu 12 ký tự"
            required
            :disabled="pwBusy"
          />
          <p class="mc-field-error">Mật khẩu mới phải từ 12 đến 72 ký tự không dấu.</p>
        </div>

        <div class="mc-field">
          <label for="chg-confirm">Nhập lại mật khẩu mới</label>
          <input
            id="chg-confirm"
            v-model="pwForm.confirmPassword"
            :type="pwForm.show ? 'text' : 'password'"
            autocomplete="new-password"
            minlength="12"
            maxlength="72"
            placeholder="Nhập khớp mật khẩu mới"
            required
            :disabled="pwBusy"
          />
        </div>

        <div class="pw-row">
          <label class="pw-check">
            <input v-model="pwForm.show" type="checkbox" style="min-height: auto; width: 16px; height: 16px" />
            <span>Hiển thị ký tự mật khẩu</span>
          </label>
          <button type="submit" class="mc-btn mc-btn-navy" :disabled="pwBusy">
            {{ pwBusy ? 'Đang cập nhật...' : 'Cập nhật mật khẩu mới' }}
          </button>
        </div>
      </form>
    </section>
  </div>
</template>

<style scoped>
.pw-stack {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.pw-pin-box {
  max-width: 180px;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 18px;
  font-weight: 700;
  letter-spacing: 0.35em;
  text-align: center;
}
.pw-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
}
.pw-check {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--mc-muted);
  cursor: pointer;
}
</style>
