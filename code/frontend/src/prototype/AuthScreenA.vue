<!-- PROTOTYPE (throwaway): Screens 1 & 2 in Style A - Sign-In (12h Shift Session), Internal Reset Request, Email OTP (MailHog), and Change Password -->
<script setup>
import { onMounted, onUnmounted, reactive, ref } from 'vue';
import { addAuditLog, nowStamp, protoState, setScreen } from './store';

defineProps({
  mode: { type: String, required: true }, // 'login' | 'password'
  accountName: { type: String, required: true },
  password: { type: String, required: true },
  visible: { type: Boolean, required: true },
  busy: { type: Boolean, required: true },
  message: { type: String, required: true },
  isError: { type: Boolean, required: true },
});

const emit = defineEmits([
  'update:accountName',
  'update:password',
  'toggleVisible',
  'login',
]);

const clockText = ref('');
const shiftText = ref('');
let clockTimer;

function updateClock() {
  const now = new Date();
  clockText.value = `${String(now.getHours()).padStart(2, '0')}:${String(now.getMinutes()).padStart(2, '0')}:${String(now.getSeconds()).padStart(2, '0')}`;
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

const pwFeedback = ref('');
const pwFeedbackErr = ref(false);

// Luồng 2A: Tạo yêu cầu đổi mật khẩu nội bộ (Nhân viên / Quản lý)
const reqForm = reactive({
  employeeCode: '',
  fullName: '',
  accountName: '',
  senderRole: 'STAFF',
  reason: '',
});

function submitResetRequest() {
  const code = reqForm.employeeCode.trim().toUpperCase();
  const name = reqForm.fullName.trim();
  const acc = reqForm.accountName.trim();
  if (!code || !name || acc.length < 3) {
    pwFeedbackErr.value = true;
    pwFeedback.value = 'Nhập đủ mã nhân viên, họ tên và tên tài khoản (từ 3 ký tự).';
    return;
  }
  protoState.passwordRequests.unshift({
    id: Date.now(),
    employeeCode: code,
    fullName: name,
    accountName: acc,
    targetRole: reqForm.senderRole,
    reason: reqForm.reason.trim() || 'Quên mật khẩu đăng nhập ca trực',
    createdAt: nowStamp(),
    status: 'PENDING',
  });
  addAuditLog('PW_RESET_REQUEST', acc, `Gửi yêu cầu cấp lại mật khẩu nội bộ (${code})`);
  protoState.lastActionNote = `Đã gửi yêu cầu đổi MK cho ${acc}`;
  pwFeedbackErr.value = false;
  pwFeedback.value =
    reqForm.senderRole === 'MANAGER'
      ? `Đã ghi nhận yêu cầu của ${name} (${code}). Yêu cầu cấp Quản lý được chuyển tới Quản trị viên phê duyệt.`
      : `Đã ghi nhận yêu cầu của ${name} (${code}). Quản lý cửa hàng hoặc Quản trị viên sẽ xử lý và cấp mật khẩu mới.`;
  reqForm.employeeCode = '';
  reqForm.fullName = '';
  reqForm.accountName = '';
  reqForm.reason = '';
}

// Luồng 2B: Tự khôi phục mật khẩu qua Email OTP (MailHog local - Feature 3)
const otpForm = reactive({
  email: 'ha.pos1@marketchain.vn',
  issuedOtp: '',
  enteredOtp: '',
  newPassword: '',
});

function sendOtpToMailhog() {
  const mail = otpForm.email.trim().toLowerCase();
  const matchedAcc = protoState.accounts.find((a) => a.email.toLowerCase() === mail);
  if (!matchedAcc) {
    pwFeedbackErr.value = true;
    pwFeedback.value = 'Không tìm thấy email nhân sự này trên hệ thống (thử: ha.pos1@marketchain.vn).';
    return;
  }
  const code = String(Math.floor(100000 + Math.random() * 900000));
  otpForm.issuedOtp = code;
  protoState.mailhogInbox.unshift({
    id: Date.now(),
    to: matchedAcc.email,
    accountName: matchedAcc.accountName,
    otp: code,
    sentAt: nowStamp(),
  });
  pwFeedbackErr.value = false;
  pwFeedback.value = `Đã gửi mã OTP 6 số (hiệu lực 10 phút) tới hộp thư MailHog nội bộ của ${matchedAcc.accountName}.`;
  protoState.lastActionNote = `MailHog nhận OTP ${code} cho ${matchedAcc.accountName}`;
}

function verifyOtpAndReset() {
  if (!otpForm.issuedOtp) {
    pwFeedbackErr.value = true;
    pwFeedback.value = 'Hãy bấm "Gửi mã OTP" trước khi xác nhận đặt lại mật khẩu.';
    return;
  }
  if (otpForm.enteredOtp.trim() !== otpForm.issuedOtp) {
    pwFeedbackErr.value = true;
    pwFeedback.value = 'Mã OTP 6 số không khớp với thư trong MailHog.';
    return;
  }
  if (otpForm.newPassword.length < 12 || otpForm.newPassword.length > 72) {
    pwFeedbackErr.value = true;
    pwFeedback.value = 'Mật khẩu mới cần từ 12 đến 72 ký tự ASCII in được.';
    return;
  }
  const matchedAcc = protoState.accounts.find((a) => a.email.toLowerCase() === otpForm.email.trim().toLowerCase());
  if (matchedAcc) {
    matchedAcc.version += 1;
    addAuditLog('PW_OTP_RESET', matchedAcc.accountName, 'Khôi phục mật khẩu qua Email OTP thành công, tăng version');
  }
  pwFeedbackErr.value = false;
  pwFeedback.value = `Đã đặt lại mật khẩu qua OTP cho ${matchedAcc ? matchedAcc.accountName : otpForm.email} và thu hồi phiên cũ.`;
  otpForm.issuedOtp = '';
  otpForm.enteredOtp = '';
  otpForm.newPassword = '';
}

// Luồng 2C: Đổi mật khẩu chủ động
const changeForm = reactive({
  accountName: 'nhanvien.pos1',
  currentPassword: '',
  newPassword: '',
  confirmPassword: '',
});
const showPwFields = ref(false);

function submitPasswordChange() {
  if (!changeForm.accountName.trim() || !changeForm.currentPassword) {
    pwFeedbackErr.value = true;
    pwFeedback.value = 'Nhập tên tài khoản và mật khẩu hiện tại để xác thực người dùng.';
    return;
  }
  if (changeForm.newPassword.length < 12 || changeForm.newPassword.length > 72) {
    pwFeedbackErr.value = true;
    pwFeedback.value = 'Mật khẩu mới cần từ 12 đến 72 ký tự ASCII in được.';
    return;
  }
  if (changeForm.newPassword !== changeForm.confirmPassword) {
    pwFeedbackErr.value = true;
    pwFeedback.value = 'Mật khẩu xác nhận không khớp với mật khẩu mới.';
    return;
  }
  const found = protoState.accounts.find((a) => a.accountName === changeForm.accountName.trim());
  if (found) found.version += 1;
  addAuditLog('PW_CHANGE', changeForm.accountName.trim(), 'Người dùng chủ động đổi mật khẩu, tăng version');
  protoState.lastActionNote = `Đã đổi MK tài khoản ${changeForm.accountName.trim()}`;
  pwFeedbackErr.value = false;
  pwFeedback.value = `Đã cập nhật mật khẩu cho ${changeForm.accountName.trim()} và thu hồi các phiên cũ.`;
  changeForm.currentPassword = '';
  changeForm.newPassword = '';
  changeForm.confirmPassword = '';
}

function openForgotFlow() {
  pwFeedback.value = '';
  protoState.passwordTab = 'request';
  setScreen('password', 'Mở Quên mật khẩu');
}

function switchPwTab(tab) {
  pwFeedback.value = '';
  protoState.passwordTab = tab;
}
</script>

<template>
  <main class="au-shell">
    <section class="au-aside" aria-label="Thông tin vận hành">
      <div class="au-top-bar" aria-hidden="true"></div>

      <div>
        <a class="au-brand" href="/" @click.prevent="setScreen('login')">
          <img class="au-logo" src="/logo-marketchain-white.png" alt="Market Chain" width="168" height="48" />
        </a>

        <div class="au-copy">
          <h1 v-if="mode === 'login'">Bán hàng, kiểm kho và điều hành chuỗi theo ca 12 tiếng.</h1>
          <h1 v-else>Cấp lại qua Quản lý, khôi phục OTP hoặc đổi mật khẩu.</h1>

          <p v-if="mode === 'login'">
            Phiên làm việc duy trì xuyên suốt ca trực 12 giờ để thu ngân không phải đăng nhập lại khi vắng khách. Khi rời quầy tạm thời, thu ngân chỉ cần khóa màn hình bằng mã PIN 4 số.
          </p>
          <p v-else>
            Hỗ trợ hai kênh khôi phục song song: gửi phiếu nội bộ lên Quản lý/Quản trị viên hoặc nhận mã OTP 6 số qua hộp thư nội bộ (MailHog).
          </p>
        </div>

        <dl class="au-ledger">
          <div class="au-ledger-row">
            <dt>Giờ hệ thống</dt>
            <dd class="au-tabular">{{ clockText }}</dd>
          </div>
          <div class="au-ledger-row">
            <dt>Ca hiện tại</dt>
            <dd class="au-tabular">{{ shiftText }}</dd>
          </div>
          <div class="au-ledger-row">
            <dt>Duy trì phiên ca</dt>
            <dd class="au-tabular">12 giờ + Khóa PIN 4 số</dd>
          </div>
          <div class="au-ledger-row">
            <dt>Quy định mật khẩu</dt>
            <dd class="au-tabular">12 đến 72 ký tự ASCII</dd>
          </div>
          <div class="au-ledger-note">
            Khi thu ngân khóa màn hình bằng mã PIN để rời quầy, giỏ hàng đang tính dở vẫn được giữ nguyên. Khi đổi mật khẩu, toàn bộ phiên đăng nhập cũ bị thu hồi ngay lập tức.
          </div>
        </dl>
      </div>

      <footer class="au-aside-foot">
        <span>Hệ thống nội bộ</span>
        <span class="au-tabular">2026</span>
      </footer>
    </section>

    <section class="au-main">
      <div class="au-col">
        <!-- MÀN HÌNH 1: ĐĂNG NHẬP -->
        <div v-if="mode === 'login'">
          <h2>Đăng nhập ca trực</h2>
          <p class="au-sub">Nhập tài khoản nhân sự (thử: <strong>admin</strong>, <strong>quanly.kho</strong> hoặc <strong>nhanvien.pos1</strong>).</p>

          <form class="au-form" @submit.prevent="emit('login')">
            <div class="au-field">
              <label for="au-acc">Tên tài khoản</label>
              <input
                id="au-acc"
                :value="accountName"
                name="accountName"
                autocomplete="username"
                placeholder="Nhập tên tài khoản (ví dụ: nhanvien.pos1)"
                minlength="3"
                maxlength="64"
                required
                autofocus
                :disabled="busy"
                @input="emit('update:accountName', $event.target.value)"
              />
              <span class="au-hint">3 đến 64 ký tự: chữ không dấu, số, dấu chấm, gạch dưới hoặc gạch ngang.</span>
            </div>

            <div class="au-field">
              <div class="au-label-row">
                <label for="au-pw">Mật khẩu</label>
                <button type="button" class="au-link" @click="openForgotFlow">
                  Quên mật khẩu?
                </button>
              </div>
              <div class="au-pw-wrap">
                <input
                  id="au-pw"
                  :value="password"
                  name="password"
                  :type="visible ? 'text' : 'password'"
                  autocomplete="current-password"
                  placeholder="Nhập mật khẩu bất kỳ để thử nghiệm"
                  maxlength="72"
                  required
                  :disabled="busy"
                  @input="emit('update:password', $event.target.value)"
                />
                <button
                  type="button"
                  class="au-pw-toggle"
                  :aria-pressed="visible"
                  @click="emit('toggleVisible')"
                >
                  {{ visible ? 'Ẩn' : 'Hiện' }}
                </button>
              </div>
            </div>

            <p v-if="message" role="status" aria-live="polite" :class="['au-msg', isError ? 'au-msg-err' : 'au-msg-info']">
              {{ message }}
            </p>

            <button class="au-primary" type="submit" :disabled="busy">
              {{ busy ? 'Đang đăng nhập...' : 'Đăng nhập vào ca' }}
            </button>
          </form>
        </div>

        <!-- MÀN HÌNH 2: QUÊN MẬT KHẨU (NỘI BỘ + EMAIL OTP) & ĐỔI MẬT KHẨU -->
        <div v-else>
          <div class="au-back-row">
            <button type="button" class="au-link" @click="setScreen('login', 'Quay lại Đăng nhập')">
              Quay lại đăng nhập
            </button>
          </div>

          <div class="au-tabs" role="tablist" aria-label="Tác vụ mật khẩu">
            <button
              type="button"
              role="tab"
              :aria-selected="protoState.passwordTab === 'request'"
              :class="['au-tab', { 'au-tab-active': protoState.passwordTab === 'request' }]"
              @click="switchPwTab('request')"
            >
              Phiếu nội bộ
            </button>
            <button
              type="button"
              role="tab"
              :aria-selected="protoState.passwordTab === 'otp'"
              :class="['au-tab', { 'au-tab-active': protoState.passwordTab === 'otp' }]"
              @click="switchPwTab('otp')"
            >
              Email OTP
            </button>
            <button
              type="button"
              role="tab"
              :aria-selected="protoState.passwordTab === 'change'"
              :class="['au-tab', { 'au-tab-active': protoState.passwordTab === 'change' }]"
              @click="switchPwTab('change')"
            >
              Đổi mật khẩu
            </button>
          </div>

          <!-- Luồng 2A: Yêu cầu nội bộ -->
          <div v-if="protoState.passwordTab === 'request'" class="au-tab-panel">
            <h2>Yêu cầu cấp lại nội bộ</h2>
            <p class="au-sub">Nhân viên do Quản lý hoặc Admin duyệt; Quản lý do Admin trực tiếp duyệt.</p>

            <form class="au-form" @submit.prevent="submitResetRequest" novalidate>
              <div class="au-grid-2">
                <div class="au-field">
                  <label for="rq-code">Mã nhân viên</label>
                  <input id="rq-code" v-model="reqForm.employeeCode" placeholder="Ví dụ: NV024" required />
                </div>
                <div class="au-field">
                  <label for="rq-role">Chức danh</label>
                  <select id="rq-role" v-model="reqForm.senderRole">
                    <option value="STAFF">Nhân viên</option>
                    <option value="MANAGER">Quản lý</option>
                  </select>
                </div>
              </div>

              <div class="au-field">
                <label for="rq-name">Họ và tên</label>
                <input id="rq-name" v-model="reqForm.fullName" placeholder="Nhập họ và tên trên hồ sơ" required />
              </div>

              <div class="au-field">
                <label for="rq-acc">Tên tài khoản đăng nhập</label>
                <input id="rq-acc" v-model="reqForm.accountName" placeholder="Nhập tên tài khoản" required />
              </div>

              <div class="au-field">
                <label for="rq-reason">Ghi chú xác minh</label>
                <input id="rq-reason" v-model="reqForm.reason" placeholder="Ví dụ: Quầy thu ngân 01, ca sáng" />
              </div>

              <p v-if="pwFeedback" role="status" :class="['au-msg', pwFeedbackErr ? 'au-msg-err' : 'au-msg-info']">
                {{ pwFeedback }}
              </p>

              <button class="au-primary" type="submit">Gửi yêu cầu đổi mật khẩu</button>
            </form>
          </div>

          <!-- Luồng 2B: Khôi phục qua Email OTP (MailHog) -->
          <div v-else-if="protoState.passwordTab === 'otp'" class="au-tab-panel">
            <h2>Khôi phục qua Email OTP</h2>
            <p class="au-sub">Nhận mã OTP 6 số có hiệu lực 10 phút qua máy chủ thư nội bộ (MailHog).</p>

            <form class="au-form" @submit.prevent="verifyOtpAndReset" novalidate>
              <div class="au-field">
                <label for="otp-mail">Email công việc đã đăng ký</label>
                <div class="au-inline-input">
                  <input id="otp-mail" v-model="otpForm.email" type="email" placeholder="ha.pos1@marketchain.vn" required />
                  <button type="button" class="au-secondary-btn" @click="sendOtpToMailhog">Gửi mã OTP</button>
                </div>
              </div>

              <div v-if="protoState.mailhogInbox.length" class="au-mailhog-box">
                <div class="au-mh-title">Hộp thư nội bộ (Xem thử mã OTP vừa gửi)</div>
                <div class="au-mh-body">
                  Thư mới tới <strong>{{ protoState.mailhogInbox[0].to }}</strong>: Mã xác thực của bạn là
                  <strong class="au-mh-code au-tabular">{{ protoState.mailhogInbox[0].otp }}</strong>
                  ({{ protoState.mailhogInbox[0].sentAt }}).
                </div>
              </div>

              <div class="au-grid-2">
                <div class="au-field">
                  <label for="otp-code">Mã OTP (6 chữ số)</label>
                  <input id="otp-code" v-model="otpForm.enteredOtp" maxlength="6" placeholder="Nhập 6 số OTP" class="au-tabular" />
                </div>
                <div class="au-field">
                  <label for="otp-newpw">Mật khẩu mới</label>
                  <input id="otp-newpw" v-model="otpForm.newPassword" type="text" placeholder="12 đến 72 ký tự" />
                </div>
              </div>

              <p v-if="pwFeedback" role="status" :class="['au-msg', pwFeedbackErr ? 'au-msg-err' : 'au-msg-info']">
                {{ pwFeedback }}
              </p>

              <button class="au-primary" type="submit">Xác nhận OTP &amp; lưu mật khẩu</button>
            </form>
          </div>

          <!-- Luồng 2C: Đổi mật khẩu chủ động -->
          <div v-else class="au-tab-panel">
            <h2>Đổi mật khẩu</h2>
            <p class="au-sub">Xác thực mật khẩu hiện tại trước khi lưu mật khẩu mới.</p>

            <form class="au-form" @submit.prevent="submitPasswordChange" novalidate>
              <div class="au-field">
                <label for="ch-acc">Tên tài khoản</label>
                <input id="ch-acc" v-model="changeForm.accountName" required />
              </div>

              <div class="au-field">
                <div class="au-label-row">
                  <label for="ch-old">Mật khẩu hiện tại</label>
                  <button type="button" class="au-link" @click="showPwFields = !showPwFields">
                    {{ showPwFields ? 'Ẩn ký tự' : 'Hiện ký tự' }}
                  </button>
                </div>
                <input
                  id="ch-old"
                  v-model="changeForm.currentPassword"
                  :type="showPwFields ? 'text' : 'password'"
                  placeholder="Nhập mật khẩu đang dùng"
                  required
                />
              </div>

              <div class="au-field">
                <label for="ch-new">Mật khẩu mới</label>
                <input
                  id="ch-new"
                  v-model="changeForm.newPassword"
                  :type="showPwFields ? 'text' : 'password'"
                  placeholder="Từ 12 đến 72 ký tự"
                  required
                />
              </div>

              <div class="au-field">
                <label for="ch-confirm">Xác nhận mật khẩu mới</label>
                <input
                  id="ch-confirm"
                  v-model="changeForm.confirmPassword"
                  :type="showPwFields ? 'text' : 'password'"
                  placeholder="Nhập lại mật khẩu mới"
                  required
                />
              </div>

              <p v-if="pwFeedback" role="status" :class="['au-msg', pwFeedbackErr ? 'au-msg-err' : 'au-msg-info']">
                {{ pwFeedback }}
              </p>

              <button class="au-primary" type="submit">Lưu mật khẩu mới</button>
            </form>
          </div>
        </div>
      </div>

      <footer class="au-main-foot">
        <span>Chưa có tài khoản? Liên hệ quản trị viên cửa hàng.</span>
        <span>Market Chain</span>
      </footer>
    </section>
  </main>
</template>

<style scoped>
.au-shell {
  --p-primary: #0059fd;
  --p-primary-hover: #0047cc;
  --p-navy: #091e3a;
  --p-ink: #01183f;
  --p-muted: #475569;
  --p-border: #cbd5e1;
  min-height: 100vh;
  display: grid;
  grid-template-columns: 44% 56%;
  background: #ffffff;
  color: var(--p-ink);
}
.au-tabular { font-variant-numeric: tabular-nums; }
.au-aside {
  background: var(--p-navy);
  color: #ffffff;
  padding: 48px 10%;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  position: relative;
}
.au-top-bar {
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 6px;
  background: var(--p-primary);
}
.au-brand { display: inline-flex; align-items: center; }
.au-logo { height: 44px; width: auto; display: block; }
.au-copy { margin-top: 48px; max-width: 430px; }
.au-copy h1 {
  font-size: clamp(25px, 2.4vw, 33px);
  line-height: 1.25;
  letter-spacing: -0.025em;
  margin: 0;
}
.au-copy p {
  margin: 14px 0 0;
  font-size: 14px;
  line-height: 1.65;
  color: rgba(219, 234, 254, 0.88);
}
.au-ledger {
  margin: 40px 0 0;
  max-width: 430px;
  border-top: 1px solid rgba(255, 255, 255, 0.16);
}
.au-ledger-row {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: 16px;
  padding: 11px 0;
  border-bottom: 1px solid rgba(255, 255, 255, 0.16);
  font-size: 13px;
}
.au-ledger-row dt { color: rgba(191, 219, 254, 0.82); }
.au-ledger-row dd { margin: 0; font-weight: 600; color: #ffffff; }
.au-ledger-note {
  padding-top: 13px;
  font-size: 12px;
  line-height: 1.6;
  color: rgba(219, 234, 254, 0.82);
}
.au-aside-foot {
  margin-top: 32px;
  padding-top: 16px;
  border-top: 1px solid rgba(255, 255, 255, 0.16);
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: rgba(191, 219, 254, 0.72);
}
.au-main {
  padding: 40px 9% 96px;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
}
.au-col {
  width: 100%;
  max-width: 440px;
  margin: auto;
}
.au-col h2 {
  font-size: 27px;
  letter-spacing: -0.025em;
  margin: 0;
  color: var(--p-ink);
}
.au-sub {
  margin: 8px 0 0;
  font-size: 13px;
  color: var(--p-muted);
  line-height: 1.5;
}
.au-back-row { margin-bottom: 14px; }
.au-tabs {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  border-bottom: 1px solid #e2e8f0;
  margin-bottom: 22px;
}
.au-tab {
  border: 0;
  background: none;
  padding: 10px 6px;
  font-size: 13px;
  font-weight: 600;
  color: var(--p-muted);
  border-bottom: 2px solid transparent;
}
.au-tab-active {
  color: var(--p-primary);
  border-bottom-color: var(--p-primary);
}
.au-form {
  margin-top: 20px;
  display: flex;
  flex-direction: column;
  gap: 15px;
}
.au-grid-2 {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}
.au-field label {
  display: block;
  font-size: 13px;
  font-weight: 600;
  color: var(--p-ink);
  margin-bottom: 6px;
}
.au-label-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 6px;
}
.au-label-row label { margin-bottom: 0; }
.au-link {
  border: 0;
  background: none;
  padding: 0;
  font-size: 12px;
  font-weight: 600;
  color: var(--p-primary);
}
.au-link:hover { text-decoration: underline; }
.au-field input,
.au-field select {
  width: 100%;
  height: 44px;
  padding: 0 13px;
  border: 1px solid var(--p-border);
  border-radius: 8px;
  font-size: 14px;
  color: #01183f !important;
  background: #ffffff !important;
  font-family: inherit;
}
.au-inline-input {
  display: flex;
  gap: 8px;
}
.au-inline-input input { flex: 1; }
.au-secondary-btn {
  height: 44px;
  padding: 0 14px;
  border: 1px solid #0059fd;
  border-radius: 8px;
  background: #eff6ff;
  color: #0059fd;
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
}
.au-secondary-btn:hover { background: #dbeafe; }
.au-mailhog-box {
  padding: 11px 13px;
  border-radius: 8px;
  border: 1px solid #93c5fd;
  background: #eff6ff;
  font-size: 12px;
  color: #01183f;
}
.au-mh-title { font-weight: 700; color: #091e3a; margin-bottom: 4px; }
.au-mh-code {
  display: inline-block;
  padding: 1px 6px;
  border-radius: 4px;
  background: #ffffff;
  border: 1px solid #93c5fd;
  color: #0059fd;
  font-size: 14px;
}
.au-hint {
  display: block;
  margin-top: 5px;
  font-size: 12px;
  color: var(--p-muted);
  line-height: 1.45;
}
.au-pw-wrap { position: relative; }
.au-pw-wrap input { padding-right: 68px; }
.au-pw-toggle {
  position: absolute;
  right: 8px;
  top: 50%;
  transform: translateY(-50%);
  border: 0;
  background: transparent;
  padding: 6px 10px;
  border-radius: 6px;
  font-size: 12px;
  font-weight: 600;
  color: var(--p-muted);
}
.au-pw-toggle:hover { background: #f1f5f9; }
.au-msg {
  margin: 0;
  padding: 11px 13px;
  border-radius: 8px;
  font-size: 12px;
  line-height: 1.55;
}
.au-msg-err {
  background: #fef2f2;
  border: 1px solid #fecaca;
  color: #991b1b;
}
.au-msg-info {
  background: #eff6ff;
  border: 1px solid #bfdbfe;
  color: #1e3a8a;
}
.au-primary {
  width: 100%;
  height: 46px;
  border: 0;
  border-radius: 8px;
  font-size: 14px;
  font-weight: 600;
  color: #ffffff;
  background: var(--p-primary);
}
.au-primary:hover:not(:disabled) { background: var(--p-primary-hover); }
.au-main-foot {
  width: 100%;
  max-width: 440px;
  margin: 28px auto 0;
  display: flex;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  font-size: 12px;
  color: var(--p-muted);
}
@media (max-width: 860px) {
  .au-shell { grid-template-columns: 1fr; }
  .au-aside { padding: 26px 22px; }
  .au-copy { margin-top: 22px; }
  .au-ledger, .au-aside-foot { display: none; }
  .au-main { padding: 32px 22px 104px; }
  .au-grid-2 { grid-template-columns: 1fr; }
}
</style>
