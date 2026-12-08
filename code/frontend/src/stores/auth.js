import { computed, ref } from 'vue';
import { defineStore } from 'pinia';

const ROLE_LABELS = {
  ADMIN: 'Quản trị viên',
  MANAGER: 'Quản lý cửa hàng',
  STAFF: 'Thu ngân',
};

const REFRESH_INTERVAL_MS = 12 * 60 * 1000; // 12 phút (JWT sống 15 phút, phiên ca sống 12 tiếng)
const SHIFT_DURATION_MS = 12 * 60 * 60 * 1000;

export const useAuthStore = defineStore('auth', () => {
  const user = ref(null);
  const accessToken = ref(null);
  const authMessage = ref('');
  const pinLocked = ref(false);
  const bootstrapping = ref(true);
  const shiftExpiresAt = ref(0);
  const remainingShiftText = ref('12h 00m');

  let refreshTimer = null;
  let idleCheckTimer = null;
  let clockTimer = null;
  let lastActivityAt = Date.now();
  let lastThrottleAt = 0;
  let listenersAttached = false;
  let inflightRefresh = null;

  const isAuthenticated = computed(() => Boolean(user.value && accessToken.value));
  const role = computed(() => user.value?.roles?.[0] || null);
  const isAdmin = computed(() => role.value === 'ADMIN');
  const isManagerOrAdmin = computed(() => role.value === 'ADMIN' || role.value === 'MANAGER');
  const roleLabel = computed(() => ROLE_LABELS[role.value] || 'Thu ngân');
  const idleLockMinutes = computed(() => Number(user.value?.idleLockMinutes ?? 30));

  function updateRemainingClock() {
    if (!shiftExpiresAt.value) {
      remainingShiftText.value = '12h 00m';
      return;
    }
    const diff = Math.max(0, shiftExpiresAt.value - Date.now());
    const hours = Math.floor(diff / 3_600_000);
    const mins = Math.floor((diff % 3_600_000) / 60_000);
    remainingShiftText.value = `${String(hours).padStart(2, '0')}h ${String(mins).padStart(2, '0')}m`;
  }

  function recordActivity() {
    const now = Date.now();
    if (now - lastThrottleAt < 5000) return;
    lastThrottleAt = now;
    if (!pinLocked.value) {
      lastActivityAt = now;
    }
  }

  function attachActivityListeners() {
    if (listenersAttached || typeof window === 'undefined') return;
    listenersAttached = true;
    ['mousemove', 'keydown', 'click', 'touchstart'].forEach((evt) => {
      window.addEventListener(evt, recordActivity, { passive: true });
    });
  }

  function startTimers() {
    stopTimers();
    attachActivityListeners();
    lastActivityAt = Date.now();

    refreshTimer = setInterval(() => {
      if (isAuthenticated.value) {
        refreshSession();
      }
    }, REFRESH_INTERVAL_MS);

    idleCheckTimer = setInterval(() => {
      if (!isAuthenticated.value || pinLocked.value) return;
      const mins = idleLockMinutes.value;
      if (mins > 0 && Date.now() - lastActivityAt >= mins * 60_000) {
        pinLocked.value = true;
      }
    }, 10_000);

    updateRemainingClock();
    clockTimer = setInterval(updateRemainingClock, 30_000);
  }

  function stopTimers() {
    clearInterval(refreshTimer);
    clearInterval(idleCheckTimer);
    clearInterval(clockTimer);
    refreshTimer = null;
    idleCheckTimer = null;
    clockTimer = null;
  }

  function clearSession(message = '') {
    accessToken.value = null;
    user.value = null;
    pinLocked.value = false;
    shiftExpiresAt.value = 0;
    stopTimers();
    authMessage.value = message;
  }

  function setSession(data, preserveShiftClock = false) {
    accessToken.value = data.accessToken;
    user.value = data.user;
    authMessage.value = '';
    if (!preserveShiftClock || !shiftExpiresAt.value) {
      shiftExpiresAt.value = Date.now() + SHIFT_DURATION_MS;
    }
    startTimers();
  }

  /** Làm mới Access JWT 15 phút từ cookie HttpOnly MC_SHIFT (không gửi header Authorization). */
  async function refreshSession() {
    if (inflightRefresh) return inflightRefresh;
    inflightRefresh = (async () => {
      try {
        const res = await fetch('/api/auth/refresh', {
          method: 'POST',
          credentials: 'same-origin',
          headers: { 'X-Requested-With': 'MarketChain' },
        });
        if (!res.ok) return false;
        const data = await res.json();
        if (!data?.accessToken) return false;
        setSession(data, true);
        return true;
      } catch {
        return false;
      } finally {
        inflightRefresh = null;
      }
    })();
    return inflightRefresh;
  }

  async function bootstrapSession() {
    bootstrapping.value = true;
    try {
      await refreshSession();
    } finally {
      bootstrapping.value = false;
    }
  }

  async function refreshProfile() {
    if (!accessToken.value) return;
    try {
      const res = await fetch('/api/auth/me', {
        headers: { Authorization: `Bearer ${accessToken.value}` },
      });
      if (res.ok) {
        user.value = await res.json();
      }
    } catch {
      // bỏ qua lỗi mạng tạm thời
    }
  }

  function lockWithPin() {
    if (!isAuthenticated.value) return;
    pinLocked.value = true;
  }

  function unlockScreen() {
    pinLocked.value = false;
    lastActivityAt = Date.now();
  }

  return {
    user,
    accessToken,
    authMessage,
    pinLocked,
    bootstrapping,
    remainingShiftText,
    isAuthenticated,
    role,
    isAdmin,
    isManagerOrAdmin,
    roleLabel,
    idleLockMinutes,
    clearSession,
    setSession,
    refreshSession,
    bootstrapSession,
    refreshProfile,
    lockWithPin,
    unlockScreen,
  };
});
