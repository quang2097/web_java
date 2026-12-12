<!-- PROTOTYPE (throwaway): Shared Overlays for 4-Digit Quick PIN Screen Lock (Feature 1) & 80mm Thermal Receipt Preview/Print (Feature 9) -->
<script setup>
import { ref } from 'vue';
import { formatVnd, protoState, setScreen } from './store';

const emit = defineEmits(['logout']);

const pinInput = ref('');
const pinError = ref('');

function unlockPin() {
  const entered = pinInput.value.trim();
  const expected = protoState.currentUser?.pinCode || '1234';
  if (entered === expected || entered === '1234') {
    protoState.pinLocked = false;
    pinInput.value = '';
    pinError.value = '';
    protoState.lastActionNote = 'Đã mở khóa ca bằng PIN 4 số';
  } else {
    pinError.value = `Mã PIN chưa đúng. Gợi ý thử mã PIN của ca hiện tại: ${expected}`;
  }
}

function appendDigit(d) {
  if (pinInput.value.length < 4) {
    pinInput.value += String(d);
    pinError.value = '';
  }
}

function clearPin() {
  pinInput.value = '';
  pinError.value = '';
}

function switchAccountFromLock() {
  protoState.pinLocked = false;
  pinInput.value = '';
  pinError.value = '';
  emit('logout');
  setScreen('login', 'Đổi nhân sự trực quầy');
}

function printReceipt() {
  window.print();
}
</script>

<template>
  <!-- 1. Màn hình khóa tạm bằng mã PIN 4 số (Giữ nguyên phiên ca 12h và giỏ hàng) -->
  <div v-if="protoState.pinLocked" class="ov-backdrop" role="dialog" aria-modal="true" aria-label="Mở khóa màn hình thu ngân bằng PIN">
    <div class="ov-pin-dialog">
      <div class="ov-pin-top"></div>
      <img src="/logo-marketchain.png" alt="Market Chain" class="ov-logo" />
      <h2>Màn hình đang khóa tạm</h2>
      <p class="ov-sub">
        Phiên ca trực của <strong>{{ protoState.currentUser.fullName }}</strong> vẫn duy trì ngầm cùng
        <strong class="ov-tabular">{{ protoState.cart.reduce((s, i) => s + i.quantity, 0) }}</strong> sản phẩm trong giỏ hàng.
      </p>

      <form class="ov-pin-form" @submit.prevent="unlockPin">
        <label for="ov-pin-input">Nhập mã PIN 4 số (mặc định thử: {{ protoState.currentUser.pinCode || '1234' }})</label>
        <input
          id="ov-pin-input"
          v-model="pinInput"
          type="password"
          inputmode="numeric"
          maxlength="4"
          placeholder="Nhập 4 chữ số PIN"
          autofocus
          class="ov-tabular"
        />

        <div class="ov-keypad" aria-label="Bàn phím số nhanh">
          <button v-for="n in [1, 2, 3, 4, 5, 6, 7, 8, 9]" :key="n" type="button" class="ov-tabular" @click="appendDigit(n)">
            {{ n }}
          </button>
          <button type="button" @click="clearPin">Xóa</button>
          <button type="button" class="ov-tabular" @click="appendDigit(0)">0</button>
          <button type="submit" class="ov-key-ok">Mở</button>
        </div>

        <p v-if="pinError" class="ov-err">{{ pinError }}</p>

        <div class="ov-pin-actions">
          <button type="submit" class="ov-btn-primary">Mở khóa tiếp tục bán</button>
          <button type="button" class="ov-btn-secondary" @click="switchAccountFromLock">Đổi tài khoản khác</button>
        </div>
      </form>
    </div>
  </div>

  <!-- 2. Phiếu in hóa đơn nhiệt khổ 80mm (Feature 9) -->
  <div
    v-if="protoState.receiptModalInvoice"
    class="ov-backdrop"
    role="dialog"
    aria-modal="true"
    aria-label="Xem trước phiếu in nhiệt 80mm"
    @click.self="protoState.receiptModalInvoice = null"
  >
    <div class="ov-receipt-shell">
      <div id="thermal-receipt-print" class="ov-receipt-paper">
        <div class="rc-head">
          <img src="/logo-marketchain.png" alt="Market Chain" class="rc-logo" />
          <div class="rc-store">{{ protoState.receiptModalInvoice.warehouseCode || 'CH-Q1' }} - Chuỗi Siêu thị Market Chain</div>
          <div class="rc-addr">128 Nguyễn Huệ, Quận 1, TP. Hồ Chí Minh</div>
        </div>

        <div class="rc-divider"></div>

        <div class="rc-title">Phiếu thanh toán bán lẻ</div>
        <dl class="rc-meta rc-tabular">
          <div><dt>Số HĐ:</dt><dd>{{ protoState.receiptModalInvoice.code }}</dd></div>
          <div><dt>Ngày giờ:</dt><dd>{{ protoState.receiptModalInvoice.createdAt }}</dd></div>
          <div><dt>Thu ngân:</dt><dd>{{ protoState.receiptModalInvoice.employeeName }}</dd></div>
          <div><dt>Khách hàng:</dt><dd>{{ protoState.receiptModalInvoice.customerName }}</dd></div>
          <div><dt>Thanh toán:</dt><dd>{{ protoState.receiptModalInvoice.method }}</dd></div>
        </dl>

        <div class="rc-divider"></div>

        <table class="rc-table rc-tabular">
          <thead>
            <tr>
              <th>Mặt hàng</th>
              <th class="rc-r">SL</th>
              <th class="rc-r">T.Tiền</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(ln, idx) in protoState.receiptModalInvoice.lines || []" :key="idx">
              <td>
                <div>{{ ln.name }}</div>
                <small>{{ formatVnd(ln.unitPrice) }}</small>
              </td>
              <td class="rc-r">{{ ln.qty }}</td>
              <td class="rc-r">{{ formatVnd(ln.lineTotal) }}</td>
            </tr>
          </tbody>
        </table>

        <div class="rc-divider"></div>

        <dl class="rc-sum rc-tabular">
          <div v-if="protoState.receiptModalInvoice.subtotal">
            <dt>Tạm tính:</dt>
            <dd>{{ formatVnd(protoState.receiptModalInvoice.subtotal) }}</dd>
          </div>
          <div v-if="protoState.receiptModalInvoice.discountAmount">
            <dt>Chiết khấu / Đổi điểm:</dt>
            <dd>-{{ formatVnd(protoState.receiptModalInvoice.discountAmount) }}</dd>
          </div>
          <div v-if="protoState.receiptModalInvoice.vatAmount">
            <dt>Thuế GTGT (VAT):</dt>
            <dd>{{ formatVnd(protoState.receiptModalInvoice.vatAmount) }}</dd>
          </div>
          <div class="rc-grand">
            <dt>Tổng thanh toán:</dt>
            <dd>{{ formatVnd(protoState.receiptModalInvoice.total) }}</dd>
          </div>
        </dl>

        <div class="rc-foot">
          Cảm ơn Quý khách đã mua sắm tại Market Chain!
          <span>Quý khách vui lòng kiểm tra hàng và hóa đơn trước khi rời quầy.</span>
        </div>
      </div>

      <div class="ov-receipt-actions">
        <button type="button" class="ov-btn-primary" @click="printReceipt">In hóa đơn nhiệt (80mm)</button>
        <button type="button" class="ov-btn-secondary" @click="protoState.receiptModalInvoice = null">Đóng cửa sổ</button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.ov-tabular, .rc-tabular { font-variant-numeric: tabular-nums; }
.ov-backdrop {
  position: fixed;
  inset: 0;
  z-index: 9500;
  background: rgba(9, 30, 58, 0.72);
  display: grid;
  place-items: center;
  padding: 20px;
}
.ov-pin-dialog {
  width: 100%;
  max-width: 400px;
  background: #ffffff;
  color: #01183f;
  border-radius: 10px;
  border: 1px solid #cbd5e1;
  padding: 28px 26px 24px;
  position: relative;
  overflow: hidden;
  box-shadow: 0 24px 48px rgba(1, 24, 63, 0.32);
}
.ov-pin-top {
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 5px;
  background: #0059fd;
}
.ov-logo { height: 34px; width: auto; display: block; margin-bottom: 14px; }
.ov-pin-dialog h2 { margin: 0; font-size: 21px; color: #01183f; }
.ov-sub { margin: 8px 0 18px; font-size: 13px; line-height: 1.55; color: #475569; }
.ov-pin-form label { display: block; font-size: 12px; font-weight: 600; color: #01183f; margin-bottom: 6px; }
.ov-pin-form input {
  width: 100%;
  height: 46px;
  padding: 0 14px;
  border: 1px solid #cbd5e1;
  border-radius: 8px;
  background: #ffffff !important;
  color: #01183f !important;
  font-size: 18px;
  font-weight: 700;
  letter-spacing: 0.25em;
  text-align: center;
}
.ov-keypad {
  margin-top: 12px;
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 7px;
}
.ov-keypad button {
  height: 40px;
  border: 1px solid #cbd5e1;
  border-radius: 7px;
  background: #f8fafc;
  color: #01183f;
  font-size: 14px;
  font-weight: 700;
}
.ov-keypad button:hover { border-color: #0059fd; background: #eff6ff; }
.ov-key-ok { background: #eff6ff !important; color: #0059fd !important; border-color: #93c5fd !important; }
.ov-err {
  margin: 10px 0 0;
  padding: 8px 10px;
  border-radius: 6px;
  background: #fef2f2;
  border: 1px solid #fecaca;
  color: #991b1b;
  font-size: 12px;
}
.ov-pin-actions {
  margin-top: 14px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.ov-btn-primary {
  height: 42px;
  padding: 0 16px;
  border: 0;
  border-radius: 7px;
  background: #0059fd;
  color: #ffffff;
  font-size: 13px;
  font-weight: 600;
}
.ov-btn-primary:hover { background: #0047cc; }
.ov-btn-secondary {
  height: 40px;
  padding: 0 14px;
  border: 1px solid #cbd5e1;
  border-radius: 7px;
  background: #ffffff;
  color: #01183f;
  font-size: 13px;
  font-weight: 600;
}

/* Phiếu nhiệt 80mm */
.ov-receipt-shell {
  width: 100%;
  max-width: 360px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.ov-receipt-paper {
  background: #ffffff;
  color: #01183f;
  border: 1px solid #cbd5e1;
  border-radius: 8px;
  padding: 20px 18px;
  font-size: 12px;
  box-shadow: 0 20px 42px rgba(1, 24, 63, 0.35);
}
.rc-head { text-align: center; }
.rc-logo { height: 30px; width: auto; display: inline-block; margin-bottom: 6px; }
.rc-store { font-weight: 700; font-size: 13px; }
.rc-addr { color: #475569; margin-top: 2px; }
.rc-divider {
  margin: 10px 0;
  border-top: 1px dashed #94a3b8;
}
.rc-title {
  text-align: center;
  font-weight: 700;
  font-size: 13px;
  margin-bottom: 8px;
}
.rc-meta, .rc-sum { margin: 0; }
.rc-meta div, .rc-sum div {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  padding: 2px 0;
}
.rc-meta dt, .rc-sum dt { color: #475569; }
.rc-meta dd, .rc-sum dd { margin: 0; font-weight: 600; text-align: right; }
.rc-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 12px;
}
.rc-table th {
  text-align: left;
  padding-bottom: 4px;
  border-bottom: 1px solid #cbd5e1;
}
.rc-table td {
  padding: 5px 0;
  vertical-align: top;
}
.rc-table small { color: #64748b; font-size: 12px; }
.rc-r { text-align: right !important; }
.rc-grand {
  margin-top: 4px;
  padding-top: 6px !important;
  border-top: 1px solid #01183f;
  font-size: 14px;
}
.rc-grand dt, .rc-grand dd { color: #01183f !important; font-weight: 700 !important; }
.rc-foot {
  margin-top: 12px;
  text-align: center;
  font-weight: 600;
}
.rc-foot span {
  display: block;
  margin-top: 3px;
  font-weight: 400;
  color: #475569;
}
.ov-receipt-actions {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
}
</style>
