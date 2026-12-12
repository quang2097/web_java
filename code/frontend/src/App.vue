<script setup>
import { computed, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import AuthPortal from './components/AuthPortal.vue';
import PinLockModal from './components/PinLockModal.vue';
import ThermalReceiptModal from './components/ThermalReceiptModal.vue';
import AiAssistantDrawer from './components/AiAssistantDrawer.vue';
import { NAV_SECTIONS } from './router';
import { useAuthStore } from './stores/auth';
import { useWorkspaceStore } from './stores/workspace';

const auth = useAuthStore();
const workspace = useWorkspaceStore();
const router = useRouter();
const route = useRoute();

const loggingOut = ref(false);

onMounted(async () => {
  await auth.bootstrapSession();
  if (auth.isAuthenticated) {
    await workspace.refreshBadges();
    workspace.connectSse();
  }
});

watch(
  () => auth.isAuthenticated,
  (loggedIn) => {
    if (!loggedIn) {
      workspace.clearWorkspace();
    }
  }
);

const navItems = computed(() =>
  NAV_SECTIONS.map((s) => {
    const allowed = s.roles.includes(auth.role);
    let badge = null;
    if (s.name === 'pos' && workspace.cartItemCount > 0) badge = workspace.cartItemCount;
    if (s.name === 'stock' && workspace.draftIngestionCount > 0) badge = workspace.draftIngestionCount;
    if (s.name === 'accounts' && workspace.pendingPasswordReqCount > 0) badge = workspace.pendingPasswordReqCount;
    return { ...s, allowed, badge };
  })
);

const activeStoreLabel = computed(() => {
  if (workspace.activeShift?.warehouseCode) {
    return `${workspace.activeShift.warehouseCode} (${workspace.activeShift.code})`;
  }
  return auth.user?.warehouseName || 'Cửa hàng mặc định';
});

const lockPolicyLabel = computed(() => {
  const mins = auth.idleLockMinutes;
  return mins === 0 ? 'Tắt tự khóa trong ca' : `Tự khóa sau ${mins} phút nghỉ`;
});

const pageTitle = computed(() => route.meta?.title || 'Quầy Thu ngân POS & Kiểm quỹ Ca trực');
const pageSubtitle = computed(() => route.meta?.subtitle || '');

function navigateTo(item) {
  if (!item.allowed) return;
  router.push(item.path);
}

function jumpToZeroTouchReview() {
  workspace.sseBanner = null;
  workspace.activeStockTab = 'zero-touch';
  router.push('/stock');
}

async function logout() {
  if (loggingOut.value) return;
  loggingOut.value = true;
  try {
    if (auth.accessToken) {
      await fetch('/api/auth/logout', {
        method: 'POST',
        credentials: 'same-origin',
        headers: { Authorization: `Bearer ${auth.accessToken}` },
      });
    }
  } catch {
    // vẫn xóa phiên cục bộ nếu mất mạng
  } finally {
    workspace.clearWorkspace();
    auth.clearSession('Bạn đã kết thúc phiên đăng nhập.');
    loggingOut.value = false;
  }
}
</script>

<template>
  <!-- Trạng thái khôi phục phiên ca 12h khi bấm F5 -->
  <div v-if="auth.bootstrapping" class="mc-boot">
    <img src="/logo-marketchain.png" alt="Market Chain" width="164" height="48" />
    <p>Đang kiểm tra phiên ca làm việc...</p>
  </div>

  <!-- Màn hình 1: Đăng nhập ca / Email OTP / Yêu cầu nội bộ -->
  <AuthPortal v-else-if="!auth.isAuthenticated" />

  <!-- Khung làm việc Phong cách A sau đăng nhập -->
  <div v-else class="sa-layout">
    <aside class="sa-sidebar" aria-label="Điều hướng hệ thống Market Chain">
      <div class="sa-top-accent" aria-hidden="true"></div>

      <div>
        <a class="sa-brand" href="/" @click.prevent="router.push('/pos')">
          <img class="sa-logo" src="/logo-marketchain-white.png" alt="Market Chain" width="158" height="46" />
        </a>

        <nav class="sa-nav">
          <button
            v-for="item in navItems"
            :key="item.path"
            type="button"
            :disabled="!item.allowed"
            :class="[
              'sa-nav-btn',
              {
                'sa-nav-active': route.name === item.name,
                'sa-nav-locked': !item.allowed,
              },
            ]"
            @click="navigateTo(item)"
          >
            <span>{{ item.label }}</span>
            <span v-if="!item.allowed" class="sa-lock-tag">Giới hạn</span>
            <span v-else-if="item.badge" class="sa-count-tag mc-tabular">{{ item.badge }}</span>
          </button>
        </nav>
      </div>

      <div class="sa-side-bottom">
        <dl class="sa-user-ledger">
          <div class="sa-user-row">
            <dt>Nhân sự trực</dt>
            <dd>{{ auth.user?.fullName }}</dd>
          </div>
          <div class="sa-user-row">
            <dt>Tài khoản &amp; vai trò</dt>
            <dd class="mc-tabular">{{ auth.user?.accountName }} ({{ auth.roleLabel }})</dd>
          </div>
          <div class="sa-user-row">
            <dt>Điểm làm việc</dt>
            <dd class="mc-tabular">{{ activeStoreLabel }}</dd>
          </div>
          <div class="sa-user-row">
            <dt>Phiên ca 12h</dt>
            <dd class="sa-timer mc-tabular">{{ auth.remainingShiftText }}</dd>
          </div>
          <div class="sa-user-row">
            <dt>Khóa màn hình</dt>
            <dd>{{ lockPolicyLabel }}</dd>
          </div>
        </dl>

        <div class="sa-side-actions">
          <button type="button" class="sa-pin-btn" @click="auth.lockWithPin()">
            Khóa tạm (PIN)
          </button>
          <button type="button" class="sa-logout-btn" :disabled="loggingOut" @click="logout">
            Đăng xuất
          </button>
        </div>
      </div>
    </aside>

    <main class="sa-workspace">
      <!-- Thông báo đẩy SSE thời gian thực khi WatchService đọc xong ảnh phiếu giao hàng mới -->
      <div
        v-if="workspace.sseBanner"
        :class="[
          'sa-sse-banner',
          workspace.sseBanner.kind === 'failed'
            ? 'sa-sse-danger'
            : workspace.sseBanner.kind === 'duplicate'
              ? 'sa-sse-warn'
              : '',
        ]"
        role="status"
        aria-live="polite"
      >
        <div class="sa-sse-body">
          <span class="sa-sse-badge">
            {{
              workspace.sseBanner.kind === 'parsed'
                ? 'Phiếu giao hàng mới'
                : workspace.sseBanner.kind === 'duplicate'
                  ? 'Ảnh trùng SHA-256'
                  : 'Cảnh báo tệp ảnh'
            }}
          </span>
          <span v-if="workspace.sseBanner.kind === 'parsed'">
            Hệ thống vừa tự đọc xong tệp
            <strong class="mc-tabular">{{ workspace.sseBanner.fileName }}</strong>
            của <strong>{{ workspace.sseBanner.supplier }}</strong>
            ({{ workspace.sseBanner.itemCount }} dòng hàng).
            <em v-if="workspace.sseBanner.warning"> {{ workspace.sseBanner.warning }}</em>
          </span>
          <span v-else>{{ workspace.sseBanner.message }}</span>
        </div>

        <div class="sa-sse-btns">
          <button
            v-if="auth.isManagerOrAdmin && workspace.sseBanner.kind === 'parsed'"
            type="button"
            class="mc-btn mc-btn-primary mc-btn-sm"
            @click="jumpToZeroTouchReview"
          >
            Kiểm tra &amp; duyệt nhập
          </button>
          <button type="button" class="mc-btn mc-btn-sm" @click="workspace.sseBanner = null">
            Đóng
          </button>
        </div>
      </div>

      <header class="sa-page-head">
        <div>
          <h1>{{ pageTitle }}</h1>
          <p v-if="pageSubtitle">{{ pageSubtitle }}</p>
        </div>
        <div class="sa-head-right">
          <button
            v-if="auth.isManagerOrAdmin"
            type="button"
            class="sa-ai-trigger"
            @click="workspace.aiDrawerOpen = !workspace.aiDrawerOpen"
          >
            {{ workspace.aiDrawerOpen ? 'Đóng trợ lý số liệu' : 'Hỏi nhanh tồn kho & doanh thu' }}
          </button>
        </div>
      </header>

      <div class="sa-content">
        <RouterView />
      </div>
    </main>

    <!-- Các lớp Top Layer chuẩn Modern Web Guidance -->
    <PinLockModal @logout="logout" />
    <ThermalReceiptModal />
    <AiAssistantDrawer />
  </div>
</template>

<style scoped>
.mc-boot {
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 12px;
  background: var(--mc-canvas);
  color: var(--mc-muted);
  font-weight: 600;
}
.sa-layout {
  min-height: 100vh;
  display: grid;
  grid-template-columns: 268px minmax(0, 1fr);
  background: var(--mc-canvas);
  color: var(--mc-ink);
}
.sa-sidebar {
  background: var(--mc-navy);
  color: #ffffff;
  padding: 24px 18px 22px;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  position: sticky;
  top: 0;
  height: 100vh;
  overflow-y: auto;
}
.sa-top-accent {
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 5px;
  background: var(--mc-primary);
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
  margin-top: 22px;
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
  color: rgba(219, 234, 254, 0.88);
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
  background: var(--mc-primary) !important;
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
  background: rgba(255, 255, 255, 0.24);
  color: #ffffff;
  font-size: 11.5px;
  font-weight: 700;
}
.sa-lock-tag {
  font-size: 11.5px;
  color: rgba(191, 219, 254, 0.72);
}
.sa-side-bottom {
  margin-top: 20px;
  border-top: 1px solid rgba(255, 255, 255, 0.16);
  padding-top: 12px;
}
.sa-user-ledger {
  margin: 0;
}
.sa-user-row {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: 8px;
  padding: 3.5px 4px;
  font-size: 12px;
}
.sa-user-row dt {
  color: rgba(191, 219, 254, 0.75);
  white-space: nowrap;
}
.sa-user-row dd {
  margin: 0;
  font-weight: 600;
  color: #ffffff;
  text-align: right;
}
.sa-timer {
  color: #60a5fa !important;
}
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
.sa-pin-btn:hover {
  background: rgba(0, 89, 253, 0.45);
}
.sa-logout-btn {
  border: 1px solid rgba(255, 255, 255, 0.22);
  background: rgba(255, 255, 255, 0.06);
  color: #ffffff;
}
.sa-logout-btn:hover {
  background: rgba(255, 255, 255, 0.14);
}
.sa-workspace {
  padding: 24px 30px 48px;
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.sa-sse-banner {
  margin-bottom: 16px;
  padding: 11px 15px;
  border-radius: 8px;
  border: 1px solid #93c5fd;
  background: #eff6ff;
  color: var(--mc-ink);
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  font-size: 13px;
}
.sa-sse-warn {
  background: var(--mc-warn-bg);
  border-color: var(--mc-warn-border);
}
.sa-sse-danger {
  background: var(--mc-danger-bg);
  border-color: var(--mc-danger-border);
}
.sa-sse-body {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.sa-sse-badge {
  background: var(--mc-primary);
  color: #ffffff;
  font-size: 11.5px;
  font-weight: 700;
  padding: 3px 8px;
  border-radius: 5px;
}
.sa-sse-btns {
  display: flex;
  align-items: center;
  gap: 8px;
}
.sa-page-head {
  padding-bottom: 16px;
  border-bottom: 1px solid var(--mc-border);
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 14px;
}
.sa-page-head h1 {
  margin: 0;
  font-size: 22px;
  font-weight: 800;
  letter-spacing: -0.02em;
  color: var(--mc-ink);
}
.sa-page-head p {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--mc-muted);
}
.sa-head-right {
  display: flex;
  align-items: center;
  gap: 10px;
}
.sa-ai-trigger {
  height: 38px;
  padding: 0 14px;
  border-radius: 7px;
  border: 1px solid var(--mc-primary);
  background: var(--mc-primary-tint);
  color: var(--mc-primary);
  font-size: 12.5px;
  font-weight: 700;
}
.sa-ai-trigger:hover {
  background: var(--mc-primary);
  color: #ffffff;
}
.sa-content {
  padding-top: 20px;
  flex: 1;
  min-width: 0;
}

@media (max-width: 960px) {
  .sa-layout {
    grid-template-columns: 1fr;
  }
  .sa-sidebar {
    position: static;
    height: auto;
    padding: 16px;
  }
  .sa-nav {
    margin-top: 12px;
    flex-direction: row;
    overflow-x: auto;
    padding-top: 10px;
  }
  .sa-nav-btn {
    width: auto;
    white-space: nowrap;
  }
  .sa-workspace {
    padding: 18px 16px 40px;
  }
}
</style>
