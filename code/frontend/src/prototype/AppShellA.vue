<!-- PROTOTYPE (throwaway): Style A authenticated workspace shell covering all PRD v1.3 modules, SSE Zero-Touch banner, PIN lock & In-app AI Drawer -->
<script setup>
import { computed, ref } from 'vue';
import { activeRole, currentStore, formatVnd, getWarehouseStock, protoState, ROLE_LABELS, setScreen } from './store';

defineProps({
  title: { type: String, required: true },
  subtitle: { type: String, default: '' },
  remainingText: { type: String, required: true },
});

const emit = defineEmits(['logout']);

const draftZeroTouchCount = computed(
  () => protoState.zeroTouchReceipts.filter((r) => r.status === 'DRAFT').length
);

const navItems = computed(() => {
  const role = activeRole.value;
  const isMgrOrAdmin = role === 'MANAGER' || role === 'ADMIN';
  return [
    {
      key: 'pos',
      label: 'Ca trực & Bán hàng POS',
      allowed: true,
      badge: protoState.cart.reduce((s, i) => s + i.quantity, 0) || null,
    },
    {
      key: 'catalog',
      label: 'Ngành hàng & SKU',
      allowed: isMgrOrAdmin,
      badge: null,
    },
    {
      key: 'inventory',
      label: 'Kho hàng & Phiếu nhập',
      allowed: isMgrOrAdmin,
      badge: draftZeroTouchCount.value || null,
    },
    {
      key: 'customers',
      label: 'Hội viên & Hóa đơn',
      allowed: true,
      badge: null,
    },
    {
      key: 'dashboard',
      label: 'Báo cáo Doanh thu',
      allowed: isMgrOrAdmin,
      badge: null,
    },
    {
      key: 'admin',
      label: 'Nhân sự & Lịch sử',
      allowed: isMgrOrAdmin,
      badge:
        protoState.passwordRequests.filter(
          (r) => r.status === 'PENDING' && (role === 'ADMIN' || r.targetRole === 'STAFF')
        ).length || null,
    },
    {
      key: 'password-change',
      label: 'Đổi mật khẩu cá nhân',
      allowed: true,
      badge: null,
    },
  ];
});

const lockPolicyLabel = computed(() => {
  const mins = currentStore.value?.idleLockMinutes ?? 30;
  return mins === 0 ? 'Tắt tự khóa trong ca' : `Tự khóa sau ${mins} phút nghỉ`;
});

function navigate(item) {
  if (!item.allowed) return;
  if (item.key === 'password-change') {
    protoState.passwordTab = 'change';
    setScreen('password', 'Mở màn hình Đổi mật khẩu');
    return;
  }
  setScreen(item.key, `Chuyển sang ${item.label}`);
}

function lockWithPin() {
  protoState.pinLocked = true;
  protoState.lastActionNote = 'Đã khóa màn hình nhanh bằng PIN (giữ nguyên giỏ hàng)';
}

function openZeroTouchReview() {
  protoState.sseBanner = null;
  protoState.selectedInventoryTab = 'zero-touch';
  setScreen('inventory', 'Mở duyệt phiếu nhập AI Không chạm');
}

// In-app AI Assistant Drawer (Feature 12)
const aiInput = ref('');

function askAi(promptText) {
  const q = (promptText || aiInput.value).trim();
  if (!q) return;
  protoState.aiMessages.push({ role: 'user', text: q });
  aiInput.value = '';

  const lower = q.toLowerCase();
  let reply = '';
  if (lower.includes('sắp hết') || lower.includes('tồn') || lower.includes('điều chuyển') || lower.includes('sữa')) {
    const lowList = protoState.skus
      .map((s) => ({ sku: s, q1: getWarehouseStock(2, s.id), central: getWarehouseStock(1, s.id) }))
      .filter((x) => x.q1 <= x.sku.minStockLevel);
    if (lowList.length) {
      const summary = lowList
        .map(
          (x) =>
            `${x.sku.productName} (tồn CH-Q1: ${x.q1} ${x.sku.unit.toLowerCase()}, sức bán ${x.sku.avgDailySalesQ1}/${x.sku.unit.toLowerCase()}/ngày, Kho Tổng còn ${x.central})`
        )
        .join('; ');
      reply = `Theo dữ liệu bán 7 ngày tại CH-Q1, có ${lowList.length} mặt hàng dưới ngưỡng an toàn: ${summary}. Bạn có thể mở mục "Kho & AI Không chạm" để bấm duyệt phiếu điều chuyển nháp 1 chạm.`;
    } else {
      reply = 'Tất cả mặt hàng tại CH-Q1 hiện đều cao hơn ngưỡng tồn tối thiểu.';
    }
  } else if (lower.includes('doanh thu') || lower.includes('hóa đơn') || lower.includes('bán')) {
    const rev = protoState.invoices.reduce((s, inv) => s + inv.total, 0);
    reply = `Tổng doanh thu các hóa đơn đã ghi nhận trong ca hôm nay đạt ${formatVnd(rev)} trên ${protoState.invoices.length} hóa đơn (tiền mặt tại ca CH-Q1: ${formatVnd(protoState.activeShift.cashSales)}, QR: ${formatVnd(protoState.activeShift.qrSales)}).`;
  } else {
    const draftCount = protoState.zeroTouchReceipts.filter((r) => r.status === 'DRAFT').length;
    reply = `Hiện có ${draftCount} phiếu giao hàng nhà cung cấp vừa đọc từ máy scan kho đang chờ bạn kiểm tra giá nhập tại mục "Kho hàng & Phiếu nhập".`;
  }
  protoState.aiMessages.push({ role: 'assistant', text: reply });
  protoState.lastActionNote = 'Trợ lý AI nội bộ đã phản hồi';
}
</script>

<template>
  <div class="sa-layout">
    <aside class="sa-sidebar" aria-label="Điều hướng phân hệ">
      <div class="sa-top-accent" aria-hidden="true"></div>

      <div class="sa-side-top">
        <a class="sa-brand" href="/" @click.prevent="setScreen('pos')">
          <img class="sa-logo" src="/logo-marketchain-white.png" alt="Market Chain" width="156" height="45" />
        </a>

        <nav class="sa-nav">
          <button
            v-for="item in navItems"
            :key="item.key"
            type="button"
            :disabled="!item.allowed"
            :class="[
              'sa-nav-btn',
              {
                'sa-nav-active':
                  protoState.screen === item.key ||
                  (item.key === 'password-change' && protoState.screen === 'password'),
                'sa-nav-locked': !item.allowed,
              },
            ]"
            @click="navigate(item)"
          >
            <span>{{ item.label }}</span>
            <span v-if="!item.allowed" class="sa-lock-tag">Giới hạn</span>
            <span v-else-if="item.badge" class="sa-count-tag sa-tabular">{{ item.badge }}</span>
          </button>
        </nav>
      </div>

      <div class="sa-side-bottom">
        <dl class="sa-user-ledger">
          <div class="sa-user-row">
            <dt>Nhân sự trực</dt>
            <dd>{{ protoState.currentUser.fullName }}</dd>
          </div>
          <div class="sa-user-row">
            <dt>Mã &amp; vai trò</dt>
            <dd class="sa-tabular">{{ protoState.currentUser.employeeCode }} ({{ ROLE_LABELS[activeRole] }})</dd>
          </div>
          <div class="sa-user-row">
            <dt>Điểm làm việc</dt>
            <dd class="sa-tabular">{{ currentStore.code }}</dd>
          </div>
          <div class="sa-user-row">
            <dt>Phiên ca 12h</dt>
            <dd class="sa-timer sa-tabular">{{ remainingText }}</dd>
          </div>
          <div class="sa-user-row">
            <dt>Khóa màn hình</dt>
            <dd>{{ lockPolicyLabel }}</dd>
          </div>
        </dl>

        <div class="sa-side-actions">
          <button type="button" class="sa-pin-btn" @click="lockWithPin">
            Khóa tạm (PIN)
          </button>
          <button type="button" class="sa-logout-btn" @click="emit('logout')">
            Đăng xuất
          </button>
        </div>
      </div>
    </aside>

    <main class="sa-workspace">
      <!-- Thông báo thời gian thực khi có phiếu giao hàng mới từ kho (Feature 13) -->
      <div v-if="protoState.sseBanner" class="sa-sse-banner" role="status" aria-live="polite">
        <div class="sa-sse-body">
          <span class="sa-sse-badge">Phiếu giao hàng mới</span>
          <span>
            Hệ thống vừa tự đọc xong ảnh phiếu
            <strong class="sa-tabular">{{ protoState.sseBanner.fileName }}</strong>
            của {{ protoState.sseBanner.supplier }} ({{ protoState.sseBanner.itemCount }} mặt hàng).
          </span>
        </div>
        <div class="sa-sse-btns">
          <button
            v-if="activeRole === 'MANAGER' || activeRole === 'ADMIN'"
            type="button"
            class="sa-sse-review"
            @click="openZeroTouchReview"
          >
            Kiểm tra &amp; duyệt nhập
          </button>
          <button type="button" class="sa-sse-close" @click="protoState.sseBanner = null">Đóng</button>
        </div>
      </div>

      <header class="sa-page-head">
        <div>
          <h1>{{ title }}</h1>
          <p v-if="subtitle">{{ subtitle }}</p>
        </div>
        <div class="sa-head-right">
          <slot name="actions"></slot>
          <button
            v-if="activeRole === 'MANAGER' || activeRole === 'ADMIN'"
            type="button"
            class="sa-ai-trigger"
            @click="protoState.aiChatOpen = !protoState.aiChatOpen"
          >
            {{ protoState.aiChatOpen ? 'Đóng trợ lý' : 'Hỏi nhanh tồn kho & doanh thu' }}
          </button>
        </div>
      </header>

      <div class="sa-content">
        <slot></slot>
      </div>
    </main>

    <!-- Ngăn kéo Hỏi nhanh Tồn kho & Doanh thu (Feature 12) -->
    <aside
      v-if="protoState.aiChatOpen && (activeRole === 'MANAGER' || activeRole === 'ADMIN')"
      class="sa-ai-drawer"
      aria-label="Hỏi nhanh số liệu cửa hàng"
    >
      <div class="sa-ai-head">
        <div>
          <strong>Hỏi nhanh số liệu cửa hàng</strong>
          <span>Tra cứu tồn kệ, sức bán 7 ngày và phiếu giao hàng chờ duyệt</span>
        </div>
        <button type="button" class="sa-ai-close" @click="protoState.aiChatOpen = false">Đóng</button>
      </div>

      <div class="sa-ai-prompts">
        <button type="button" @click="askAi('Quầy nào sắp hết hàng cần chuyển kho?')">
          Quầy nào sắp hết hàng?
        </button>
        <button type="button" @click="askAi('Tổng hợp doanh thu ca hôm nay')">
          Doanh thu hôm nay
        </button>
        <button type="button" @click="askAi('Có phiếu giao hàng nào chờ duyệt không?')">
          Phiếu nhập chờ duyệt
        </button>
      </div>

      <div class="sa-ai-feed">
        <div
          v-for="(m, idx) in protoState.aiMessages"
          :key="idx"
          :class="['sa-ai-msg', m.role === 'user' ? 'sa-ai-user' : 'sa-ai-bot']"
        >
          {{ m.text }}
        </div>
      </div>

      <form class="sa-ai-form" @submit.prevent="askAi()">
        <input
          v-model="aiInput"
          type="text"
          placeholder="Hỏi tồn kho, doanh thu hoặc phiếu nhập..."
          aria-label="Câu hỏi cho trợ lý AI"
        />
        <button type="submit">Gửi</button>
      </form>
    </aside>
  </div>
</template>

<style scoped>
.sa-layout {
  --p-primary: #0059fd;
  --p-primary-hover: #0047cc;
  --p-navy: #091e3a;
  --p-ink: #01183f;
  --p-muted: #475569;
  --p-rule: #e2e8f0;
  min-height: 100vh;
  display: grid;
  grid-template-columns: 268px minmax(0, 1fr);
  background: #ffffff;
  color: var(--p-ink);
}
.sa-tabular { font-variant-numeric: tabular-nums; }
.sa-sidebar {
  background: var(--p-navy);
  color: #ffffff;
  padding: 26px 18px 88px;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  position: relative;
}
.sa-top-accent {
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 5px;
  background: var(--p-primary);
}
.sa-brand {
  display: inline-flex;
  padding: 0 6px;
}
.sa-logo {
  height: 38px;
  width: auto;
  display: block;
}
.sa-nav {
  margin-top: 24px;
  display: flex;
  flex-direction: column;
  gap: 3px;
  border-top: 1px solid rgba(255, 255, 255, 0.14);
  padding-top: 14px;
}
.sa-nav-btn {
  width: 100%;
  border: 0;
  background: transparent;
  color: rgba(219, 234, 254, 0.86);
  padding: 10px 12px;
  border-radius: 7px;
  font-size: 13px;
  font-weight: 500;
  text-align: left;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.sa-nav-btn:hover:not(:disabled) {
  background: rgba(255, 255, 255, 0.08);
  color: #ffffff;
}
.sa-nav-active {
  background: var(--p-primary) !important;
  color: #ffffff !important;
  font-weight: 600;
}
.sa-nav-locked {
  opacity: 0.44;
  cursor: not-allowed;
}
.sa-count-tag {
  padding: 2px 7px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.22);
  color: #ffffff;
  font-size: 12px;
  font-weight: 700;
}
.sa-lock-tag {
  font-size: 12px;
  color: rgba(191, 219, 254, 0.72);
}
.sa-side-bottom {
  margin-top: 24px;
  border-top: 1px solid rgba(255, 255, 255, 0.16);
  padding-top: 12px;
}
.sa-user-ledger { margin: 0; }
.sa-user-row {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: 8px;
  padding: 4px 4px;
  font-size: 12px;
}
.sa-user-row dt { color: rgba(191, 219, 254, 0.75); white-space: nowrap; }
.sa-user-row dd {
  margin: 0;
  font-weight: 600;
  color: #ffffff;
  text-align: right;
}
.sa-timer { color: #60a5fa !important; }
.sa-side-actions {
  margin-top: 10px;
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
}
.sa-pin-btn,
.sa-logout-btn {
  height: 38px;
  border-radius: 7px;
  font-size: 12px;
  font-weight: 600;
}
.sa-pin-btn {
  border: 1px solid rgba(96, 165, 250, 0.55);
  background: rgba(0, 89, 253, 0.28);
  color: #ffffff;
}
.sa-pin-btn:hover { background: rgba(0, 89, 253, 0.45); }
.sa-logout-btn {
  border: 1px solid rgba(255, 255, 255, 0.22);
  background: rgba(255, 255, 255, 0.06);
  color: #ffffff;
}
.sa-logout-btn:hover { background: rgba(255, 255, 255, 0.14); }
.sa-workspace {
  padding: 26px 34px 128px;
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.sa-sse-banner {
  margin-bottom: 18px;
  padding: 12px 16px;
  border-radius: 8px;
  border: 1px solid #93c5fd;
  background: #eff6ff;
  color: #01183f;
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  font-size: 13px;
}
.sa-sse-body {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.sa-sse-badge {
  background: #0059fd;
  color: #ffffff;
  font-size: 12px;
  font-weight: 700;
  padding: 3px 8px;
  border-radius: 5px;
}
.sa-sse-btns {
  display: flex;
  align-items: center;
  gap: 8px;
}
.sa-sse-review {
  height: 34px;
  padding: 0 12px;
  border: 0;
  border-radius: 6px;
  background: #0059fd;
  color: #ffffff;
  font-size: 12px;
  font-weight: 600;
}
.sa-sse-close {
  height: 34px;
  padding: 0 10px;
  border: 1px solid #cbd5e1;
  border-radius: 6px;
  background: #ffffff;
  color: #475569;
  font-size: 12px;
  font-weight: 600;
}
.sa-page-head {
  padding-bottom: 18px;
  border-bottom: 1px solid var(--p-rule);
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 16px;
}
.sa-page-head h1 {
  margin: 0;
  font-size: 23px;
  letter-spacing: -0.02em;
  color: var(--p-ink);
}
.sa-page-head p {
  margin: 5px 0 0;
  font-size: 13px;
  color: var(--p-muted);
}
.sa-head-right {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.sa-ai-trigger {
  height: 38px;
  padding: 0 14px;
  border-radius: 7px;
  border: 1px solid #0059fd;
  background: #eff6ff;
  color: #0059fd;
  font-size: 12px;
  font-weight: 700;
}
.sa-ai-trigger:hover {
  background: #0059fd;
  color: #ffffff;
}
.sa-content {
  padding-top: 22px;
  flex: 1;
}
.sa-ai-drawer {
  position: fixed;
  top: 16px;
  right: 16px;
  bottom: 84px;
  width: min(380px, calc(100vw - 32px));
  background: #ffffff;
  border: 1px solid #cbd5e1;
  border-radius: 10px;
  box-shadow: 0 18px 40px rgba(9, 30, 58, 0.2);
  display: flex;
  flex-direction: column;
  z-index: 9000;
  overflow: hidden;
}
.sa-ai-head {
  background: #091e3a;
  color: #ffffff;
  padding: 14px 16px;
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
}
.sa-ai-head strong { display: block; font-size: 14px; }
.sa-ai-head span { display: block; font-size: 12px; color: #bfdbfe; margin-top: 2px; }
.sa-ai-close {
  border: 1px solid rgba(255, 255, 255, 0.25);
  background: rgba(255, 255, 255, 0.08);
  color: #ffffff;
  border-radius: 6px;
  padding: 5px 10px;
  font-size: 12px;
  font-weight: 600;
}
.sa-ai-prompts {
  padding: 10px 12px;
  border-bottom: 1px solid #e2e8f0;
  background: #f8fafc;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.sa-ai-prompts button {
  border: 1px solid #cbd5e1;
  background: #ffffff;
  color: #01183f;
  border-radius: 6px;
  padding: 5px 8px;
  font-size: 12px;
  font-weight: 500;
}
.sa-ai-prompts button:hover {
  border-color: #0059fd;
  color: #0059fd;
}
.sa-ai-feed {
  flex: 1;
  overflow-y: auto;
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  background: #ffffff;
}
.sa-ai-msg {
  padding: 10px 12px;
  border-radius: 8px;
  font-size: 13px;
  line-height: 1.5;
}
.sa-ai-bot {
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  color: #01183f;
  align-self: flex-start;
}
.sa-ai-user {
  background: #0059fd;
  color: #ffffff;
  align-self: flex-end;
}
.sa-ai-form {
  padding: 10px 12px;
  border-top: 1px solid #e2e8f0;
  background: #ffffff;
  display: flex;
  gap: 8px;
}
.sa-ai-form input {
  flex: 1;
  height: 38px;
  padding: 0 12px;
  border: 1px solid #cbd5e1;
  border-radius: 7px;
  background: #ffffff !important;
  color: #01183f !important;
  font-size: 13px;
}
.sa-ai-form button {
  height: 38px;
  padding: 0 14px;
  border: 0;
  border-radius: 7px;
  background: #0059fd;
  color: #ffffff;
  font-size: 13px;
  font-weight: 600;
}
@media (max-width: 960px) {
  .sa-layout { grid-template-columns: 1fr; }
  .sa-sidebar { padding: 18px 16px; }
  .sa-nav {
    margin-top: 14px;
    flex-direction: row;
    overflow-x: auto;
    padding-top: 10px;
  }
  .sa-nav-btn { width: auto; white-space: nowrap; }
  .sa-side-bottom { display: none; }
  .sa-workspace { padding: 22px 16px 104px; }
}
</style>
