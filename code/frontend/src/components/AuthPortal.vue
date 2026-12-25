<script setup>
import { onMounted, onUnmounted, reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import { apiFetch } from '../api/http';
import { useAuthStore } from '../stores/auth';
import { useWorkspaceStore } from '../stores/workspace';

const auth = useAuthStore();
const workspace = useWorkspaceStore();
const router = useRouter();

const activeTab = ref('login'); // 'login' | 'otp' | 'request'
const busy = ref(false);
const feedback = ref('');
const isError = ref(false);

const clockText = ref('');
const shiftText = ref('');
let clockTimer = null;

function updateClock() {
  const now = new Date();
  clockText.value = [
    String(now.getHours()).padStart(2, '0'),
    String(now.getMinutes()).padStart(2, '0'),
    String(now.getSeconds()).padStart(2, '0'),
  ].join(':');
  const h = now.getHours();
  if (h >= 6 && h < 14) shiftText.value = 'Ca sáng (06:00 - 14:00)';
  else if (h >= 14 && h < 22) shiftText.value = 'Ca chiều (14:00 - 22:00)';
  else shiftText.value = 'Ca tối (22:00 - 06:00)';
}

onMounted(() => {
  updateClock();
  clockTimer = setInterval(updateClock, 1000);
});

onUnmounted(() => clearInterval(clockTimer));

function switchTab(tab) {
  activeTab.value = tab;
  feedback.value = '';
  isError.value = false;
  auth.authMessage = '';
}

// 1. Đăng nhập phiên ca 12 tiếng
const loginForm = reactive({
  accountName: '',
  password: '',
  showPassword: false,
});

async function submitLogin() {
  if (busy.value) return;
  busy.value = true;
  feedback.value = '';
  isError.value = false;
  auth.authMessage = '';
  try {
    const data = await apiFetch('/api/auth/login', {
      method: 'POST',
      body: {
        accountName: loginForm.accountName.trim(),
        password: loginForm.password,
      },
    });
    auth.setSession(data);
    loginForm.password = '';
    loginForm.showPassword = false;
    await workspace.refreshBadges();
    workspace.connectSse();
    router.push('/pos');
  } catch (err) {
    isError.value = true;
    feedback.value = err.message || 'Không thể đăng nhập. Vui lòng kiểm tra lại.';
  } finally {
    busy.value = false;
  }
}

// 2. Khôi phục mật khẩu qua Email OTP 6 số
const otpForm = reactive({
  email: '',
  otp: '',
  newPassword: '',
  showPassword: false,
  sent: false,
});

async function requestEmailOtp() {
  if (busy.value) return;
  const email = otpForm.email.trim();
  if (!email) {
    isError.value = true;
    feedback.value = 'Nhập địa chỉ email nhân viên đã đăng ký.';
    return;
  }
  busy.value = true;
  feedback.value = '';
  isError.value = false;
  try {
    const res = await apiFetch('/api/auth/password-otp/send', {
      method: 'POST',
      body: { email },
    });
    otpForm.sent = true;
    feedback.value =
      res?.message ||
      'Nếu email đã đăng ký, mã OTP 6 chữ số đã được gửi (kiểm tra hộp thư hoặc MailHog cổng 8025).';
  } catch (err) {
    isError.value = true;
    feedback.value = err.message;
  } finally {
    busy.value = false;
  }
}

async function verifyEmailOtp() {
  if (busy.value) return;
  busy.value = true;
  feedback.value = '';
  isError.value = false;
  try {
    await apiFetch('/api/auth/password-otp/verify', {
      method: 'POST',
      body: {
        email: otpForm.email.trim(),
        otp: otpForm.otp.trim(),
        newPassword: otpForm.newPassword,
      },
    });
    isError.value = false;
    feedback.value = 'Đã đặt lại mật khẩu thành công. Bạn có thể đăng nhập ngay với mật khẩu mới.';
    otpForm.otp = '';
    otpForm.newPassword = '';
    otpForm.sent = false;
    activeTab.value = 'login';
  } catch (err) {
    isError.value = true;
    feedback.value = err.message;
  } finally {
    busy.value = false;
  }
}

// 3. Gửi yêu cầu cấp lại mật khẩu nội bộ tới Quản lý / Admin
const reqForm = reactive({
  accountName: '',
  fullName: '',
  employeeCode: '',
  reason: '',
});

async function submitInternalRequest() {
  if (busy.value) return;
  busy.value = true;
  feedback.value = '';
  isError.value = false;
  try {
    const res = await apiFetch('/api/auth/password-requests', {
      method: 'POST',
      body: {
        accountName: reqForm.accountName.trim(),
        fullName: reqForm.fullName.trim(),
        employeeCode: reqForm.employeeCode.trim(),
        reason: reqForm.reason.trim(),
      },
    });
    feedback.value = res?.message || 'Đã gửi yêu cầu cấp lại mật khẩu tới Quản lý / Quản trị viên.';
    reqForm.accountName = '';
    reqForm.fullName = '';
    reqForm.employeeCode = '';
    reqForm.reason = '';
  } catch (err) {
    isError.value = true;
    feedback.value = err.message;
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <main class="au-shell">
    <section class="au-brand-pane" aria-label="Hệ thống chuỗi siêu thị Market Chain">
      <div class="au-brand-top">
        <img src="/logo-marketchain-white.png" alt="Market Chain" class="au-logo" width="182" height="52" />
        <div class="au-clock-box mc-tabular">
          <strong>{{ clockText }}</strong>
          <span>{{ shiftText }}</span>
        </div>
      </div>

      <div class="au-hero">
        <h1>Vận hành chuỗi bán lẻ, kiểm soát kho đa điểm và quầy POS tức thì.</h1>
        <p>
          Phiên làm việc duy trì xuyên suốt ca 12 tiếng với khóa màn hình mã PIN 4 số, đối soát chuyển khoản QR tự động
          và đọc phiếu giao hàng nhà cung cấp ngay trong mạng nội bộ.
        </p>
      </div>

      <dl class="au-specs">
        <div>
          <dt>Phiên ca trực</dt>
          <dd class="mc-tabular">12 giờ liên tục (tự giữ phiên an toàn + PIN 4 số)</dd>
        </div>
        <div>
          <dt>Kho &amp; cửa hàng</dt>
          <dd>Kho tổng phân phối kèm kiểm quỹ tiền mặt từng ca bán lẻ</dd>
        </div>
        <div>
          <dt>Nhập phiếu không chạm</dt>
          <dd>Tự tiếp nhận ảnh scan mới, chống nhập trùng phiếu và cảnh báo tăng giá</dd>
        </div>
      </dl>

      <footer class="au-brand-foot">Market Chain Retail Operations Platform</footer>
    </section>

    <section class="au-form-pane">
      <div class="au-card">
        <div class="mc-tabs au-tabs" role="tablist" aria-label="Chế độ xác thực">
          <button
            type="button"
            role="tab"
            :aria-selected="activeTab === 'login'"
            :class="['mc-tab', { 'mc-tab-active': activeTab === 'login' }]"
            @click="switchTab('login')"
          >
            Đăng nhập ca
          </button>
          <button
            type="button"
            role="tab"
            :aria-selected="activeTab === 'otp'"
            :class="['mc-tab', { 'mc-tab-active': activeTab === 'otp' }]"
            @click="switchTab('otp')"
          >
            Khôi phục Email OTP
          </button>
          <button
            type="button"
            role="tab"
            :aria-selected="activeTab === 'request'"
            :class="['mc-tab', { 'mc-tab-active': activeTab === 'request' }]"
            @click="switchTab('request')"
          >
            Yêu cầu nội bộ
          </button>
        </div>

        <div
          v-if="feedback || auth.authMessage"
          :class="['mc-alert', 'au-notice', isError ? 'mc-alert-error' : 'mc-alert-success']"
          role="status"
          aria-live="polite"
        >
          {{ feedback || auth.authMessage }}
        </div>

        <!-- Tab 1: Đăng nhập -->
        <form v-if="activeTab === 'login'" class="au-form" @submit.prevent="submitLogin">
          <h2>Đăng nhập vào ca trực</h2>
          <p class="au-sub">Dùng tài khoản nhân sự được cấp cho quầy thu ngân hoặc kho quản lý.</p>

          <div class="mc-field">
            <label for="login-account">Tên tài khoản</label>
            <p id="login-account-hint" class="mc-field-hint">
              Từ 3 đến 64 ký tự gồm chữ không dấu, chữ số, dấu chấm, gạch dưới hoặc gạch ngang.
            </p>
            <input
              id="login-account"
              v-model="loginForm.accountName"
              name="username"
              type="text"
              autocomplete="username"
              spellcheck="false"
              autocapitalize="off"
              minlength="3"
              maxlength="64"
              pattern="[A-Za-z0-9_.\-]{3,64}"
              aria-describedby="login-account-hint"
              placeholder="Ví dụ: admin, manager, staff"
              required
              autofocus
              :disabled="busy"
            />
            <p class="mc-field-error">Tên tài khoản chưa đúng định dạng 3 đến 64 ký tự không dấu.</p>
          </div>

          <div class="mc-field">
            <label for="login-password">Mật khẩu</label>
            <div class="au-pw-wrap">
              <input
                id="login-password"
                v-model="loginForm.password"
                name="password"
                :type="loginForm.showPassword ? 'text' : 'password'"
                autocomplete="current-password"
                maxlength="72"
                enterkeyhint="done"
                placeholder="Nhập mật khẩu đăng nhập"
                required
                :disabled="busy"
              />
              <button
                type="button"
                class="au-pw-toggle"
                :aria-pressed="loginForm.showPassword"
                @click="loginForm.showPassword = !loginForm.showPassword"
              >
                {{ loginForm.showPassword ? 'Ẩn' : 'Hiện' }}
              </button>
            </div>
          </div>

          <button type="submit" class="mc-btn mc-btn-primary au-submit" :disabled="busy">
            {{ busy ? 'Đang xác thực...' : 'Bắt đầu phiên làm việc' }}
          </button>

          <div class="au-links">
            <button type="button" class="au-link-btn" @click="switchTab('otp')">
              Quên mật khẩu? Nhận mã OTP qua Email
            </button>
          </div>
        </form>

        <!-- Tab 2: Khôi phục qua Email OTP 6 số (Modern Web Guidance sms-otp-form) -->
        <div v-else-if="activeTab === 'otp'" class="au-form">
          <h2>Đặt lại mật khẩu bằng mã OTP</h2>
          <p class="au-sub">
            Hệ thống gửi mã xác thực 6 chữ số có hiệu lực 5 phút về email hồ sơ nhân sự (tối đa 5 lần thử).
          </p>

          <form class="au-otp-step" @submit.prevent="requestEmailOtp">
            <div class="mc-field">
              <label for="otp-email">Email nhân sự</label>
              <p id="otp-email-hint" class="mc-field-hint">
                Nhập địa chỉ email đã được Quản lý hoặc Quản trị viên gắn trên hồ sơ của bạn.
              </p>
              <div class="au-inline-input">
                <input
                  id="otp-email"
                  v-model="otpForm.email"
                  name="email"
                  type="email"
                  autocomplete="email"
                  spellcheck="false"
                  aria-describedby="otp-email-hint"
                  placeholder="ten.nhanvien@marketchain.local"
                  required
                  :disabled="busy"
                />
                <button type="submit" class="mc-btn mc-btn-navy" :disabled="busy">
                  {{ otpForm.sent ? 'Gửi lại mã' : 'Gửi mã OTP' }}
                </button>
              </div>
              <p class="mc-field-error">Nhập đúng định dạng email (ví dụ nhanvien@marketchain.local).</p>
            </div>
          </form>

          <form class="au-otp-verify" @submit.prevent="verifyEmailOtp">
            <div class="mc-field">
              <label for="otp-code">Mã xác thực 6 chữ số</label>
              <p id="otp-code-hint" class="mc-field-hint">
                Nhập đủ 6 chữ số nhận được trong hộp thư (giữ nguyên cả chữ số 0 ở đầu nếu có).
              </p>
              <input
                id="otp-code"
                v-model="otpForm.otp"
                name="otp"
                type="text"
                inputmode="numeric"
                autocomplete="one-time-code"
                pattern="\d{6}"
                maxlength="6"
                aria-describedby="otp-code-hint"
                placeholder="000000"
                class="au-otp-input mc-tabular"
                required
                :disabled="busy"
              />
              <p class="mc-field-error">Mã OTP phải gồm đúng 6 chữ số từ 0 đến 9.</p>
            </div>

            <div class="mc-field">
              <label for="otp-new-pw">Mật khẩu mới</label>
              <p id="otp-pw-hint" class="mc-field-hint">
                Độ dài từ 12 đến 72 ký tự ASCII không dấu (chữ, số và ký tự đặc biệt).
              </p>
              <div class="au-pw-wrap">
                <input
                  id="otp-new-pw"
                  v-model="otpForm.newPassword"
                  name="newPassword"
                  :type="otpForm.showPassword ? 'text' : 'password'"
                  autocomplete="new-password"
                  minlength="12"
                  maxlength="72"
                  pattern="[\x20-\x7E]{12,72}"
                  aria-describedby="otp-pw-hint"
                  placeholder="Tối thiểu 12 ký tự"
                  required
                  :disabled="busy"
                />
                <button
                  type="button"
                  class="au-pw-toggle"
                  :aria-pressed="otpForm.showPassword"
                  @click="otpForm.showPassword = !otpForm.showPassword"
                >
                  {{ otpForm.showPassword ? 'Ẩn' : 'Hiện' }}
                </button>
              </div>
              <p class="mc-field-error">Mật khẩu mới cần dài từ 12 đến 72 ký tự không dấu.</p>
            </div>

            <button type="submit" class="mc-btn mc-btn-primary au-submit" :disabled="busy">
              {{ busy ? 'Đang xác nhận...' : 'Xác nhận OTP & Đặt mật khẩu mới' }}
            </button>
          </form>
        </div>

        <!-- Tab 3: Yêu cầu cấp lại mật khẩu nội bộ -->
        <form v-else class="au-form" @submit.prevent="submitInternalRequest">
          <h2>Gửi phiếu yêu cầu cấp lại mật khẩu</h2>
          <p class="au-sub">
            Dành cho nhân sự chưa đăng ký email: đối chiếu đúng hồ sơ để Quản lý hoặc Quản trị viên phê duyệt.
          </p>

          <div class="mc-field">
            <label for="req-account">Tên tài khoản</label>
            <input
              id="req-account"
              v-model="reqForm.accountName"
              type="text"
              spellcheck="false"
              autocapitalize="off"
              pattern="[A-Za-z0-9_.\-]{3,64}"
              placeholder="Ví dụ: staff"
              required
              :disabled="busy"
            />
          </div>

          <div class="mc-grid-2">
            <div class="mc-field">
              <label for="req-fullname">Họ và tên trên hồ sơ</label>
              <input
                id="req-fullname"
                v-model="reqForm.fullName"
                type="text"
                autocomplete="name"
                placeholder="Nhập đúng họ tên"
                required
                :disabled="busy"
              />
            </div>
            <div class="mc-field">
              <label for="req-empcode">Mã nhân viên</label>
              <input
                id="req-empcode"
                v-model="reqForm.employeeCode"
                type="text"
                spellcheck="false"
                placeholder="Ví dụ: S001"
                required
                :disabled="busy"
              />
            </div>
          </div>

          <div class="mc-field">
            <label for="req-reason">Ghi chú ca trực (tùy chọn)</label>
            <input
              id="req-reason"
              v-model="reqForm.reason"
              type="text"
              maxlength="500"
              placeholder="Ví dụ: Quên mật khẩu đầu ca sáng tại CH-Q1"
              :disabled="busy"
            />
          </div>

          <button type="submit" class="mc-btn mc-btn-primary au-submit" :disabled="busy">
            {{ busy ? 'Đang gửi phiếu...' : 'Gửi phiếu yêu cầu phê duyệt' }}
          </button>
        </form>
      </div>
    </section>
  </main>
</template>

<style scoped>
.au-shell {
  min-height: 100vh;
  display: grid;
  grid-template-columns: 44% 56%;
  background: var(--mc-surface);
}
.au-brand-pane {
  background: var(--mc-navy);
  color: #ffffff;
  padding: 40px 44px;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  border-top: 5px solid var(--mc-primary);
}
.au-brand-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}
.au-logo {
  height: 44px;
  width: auto;
  display: block;
}
.au-clock-box {
  text-align: right;
  background: rgba(255, 255, 255, 0.07);
  border: 1px solid rgba(255, 255, 255, 0.14);
  padding: 6px 12px;
  border-radius: 7px;
}
.au-clock-box strong {
  display: block;
  font-size: 16px;
  color: #ffffff;
}
.au-clock-box span {
  display: block;
  font-size: 11px;
  color: #93c5fd;
}
.au-hero {
  margin: 36px 0 28px;
}
.au-hero h1 {
  margin: 0;
  font-size: clamp(25px, 2.5vw, 34px);
  line-height: 1.25;
  letter-spacing: -0.02em;
  font-weight: 800;
}
.au-hero p {
  margin: 14px 0 0;
  font-size: 14px;
  line-height: 1.65;
  color: #cbd5e1;
  max-width: 52ch;
}
.au-specs {
  margin: 0;
  border-top: 1px solid rgba(255, 255, 255, 0.15);
  padding-top: 18px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.au-specs div {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.au-specs dt {
  font-size: 12px;
  font-weight: 700;
  color: #60a5fa;
}
.au-specs dd {
  margin: 0;
  font-size: 13px;
  color: #e2e8f0;
}
.au-brand-foot {
  margin-top: 28px;
  font-size: 12px;
  color: #94a3b8;
}
.au-form-pane {
  background: var(--mc-canvas);
  padding: 36px 28px;
  display: flex;
  align-items: center;
  justify-content: center;
}
.au-card {
  width: 100%;
  max-width: 480px;
  background: var(--mc-surface);
  border: 1px solid var(--mc-border);
  border-radius: 10px;
  padding: 26px 28px;
}
.au-tabs {
  width: 100%;
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  margin-bottom: 18px;
}
.au-tabs .mc-tab {
  padding: 8px 6px;
  font-size: 12.5px;
  text-align: center;
}
.au-notice {
  margin-bottom: 16px;
}
.au-form {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.au-form h2 {
  margin: 0;
  font-size: 21px;
  font-weight: 800;
  color: var(--mc-ink);
  letter-spacing: -0.02em;
}
.au-sub {
  margin: -6px 0 2px;
  font-size: 13px;
  color: var(--mc-muted);
}
.au-pw-wrap {
  position: relative;
  display: flex;
  align-items: center;
}
.au-pw-wrap input {
  width: 100%;
  padding-right: 64px;
}
.au-pw-toggle {
  position: absolute;
  right: 8px;
  height: 28px;
  padding: 0 8px;
  border: 0;
  border-radius: 5px;
  background: #f1f5f9;
  color: var(--mc-ink);
  font-size: 12px;
  font-weight: 600;
}
.au-inline-input {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  gap: 8px;
}
.au-otp-verify {
  margin-top: 6px;
  padding-top: 14px;
  border-top: 1px solid var(--mc-rule);
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.au-otp-input {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 20px;
  font-weight: 700;
  letter-spacing: 0.35em;
  min-height: 46px;
  text-align: center;
}
.au-submit {
  width: 100%;
  min-height: 44px;
  font-size: 14px;
  margin-top: 4px;
}
.au-links {
  text-align: center;
  margin-top: 2px;
}
.au-link-btn {
  border: 0;
  background: none;
  color: var(--mc-primary);
  font-size: 13px;
  font-weight: 600;
}
.au-link-btn:hover {
  text-decoration: underline;
}

@media (max-width: 900px) {
  .au-shell {
    grid-template-columns: 1fr;
  }
  .au-brand-pane {
    padding: 24px 20px;
  }
  .au-specs,
  .au-brand-foot {
    display: none;
  }
  .au-hero {
    margin: 18px 0 4px;
  }
  .au-form-pane {
    padding: 24px 16px;
  }
  .au-card {
    padding: 20px 18px;
  }
}
</style>
