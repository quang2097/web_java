<!-- PROTOTYPE (throwaway): Bottom-centre 8-screen & actor switcher for Style A full-app prototype -->
<script setup>
import { computed, onMounted, onUnmounted } from 'vue';
import { activeRole, protoState, ROLE_LABELS, SCREENS, setActorRole, setScreen } from './store';

const currentIndex = computed(() => {
  const idx = SCREENS.findIndex((s) => s.key === protoState.screen);
  return idx === -1 ? 0 : idx;
});

const currentScreenObj = computed(() => SCREENS[currentIndex.value]);

const draftZtCount = computed(
  () => protoState.zeroTouchReceipts.filter((r) => r.status === 'DRAFT').length
);

const cartCount = computed(() =>
  protoState.cart.reduce((sum, item) => sum + item.quantity, 0)
);

function prevScreen() {
  const nextIdx = (currentIndex.value - 1 + SCREENS.length) % SCREENS.length;
  setScreen(SCREENS[nextIdx].key, `Lật sang ${SCREENS[nextIdx].name}`);
}

function nextScreen() {
  const nextIdx = (currentIndex.value + 1) % SCREENS.length;
  setScreen(SCREENS[nextIdx].key, `Lật sang ${SCREENS[nextIdx].name}`);
}

function onKeydown(event) {
  const el = event.target;
  if (
    el &&
    (el.tagName === 'INPUT' ||
      el.tagName === 'TEXTAREA' ||
      el.tagName === 'SELECT' ||
      el.isContentEditable)
  ) {
    return;
  }
  if (event.key === 'ArrowLeft') {
    event.preventDefault();
    prevScreen();
  } else if (event.key === 'ArrowRight') {
    event.preventDefault();
    nextScreen();
  }
}

onMounted(() => window.addEventListener('keydown', onKeydown));
onUnmounted(() => window.removeEventListener('keydown', onKeydown));
</script>

<template>
  <aside class="ps-dock" aria-label="Bộ chuyển đổi 8 màn hình mẫu (chỉ hiển thị khi chạy thử)">
    <div class="ps-main-row">
      <button type="button" class="ps-arrow" aria-label="Màn hình trước" @click="prevScreen">
        &larr;
      </button>
      <span class="ps-label">
        <strong>{{ currentScreenObj.num }}/8</strong> ({{ currentScreenObj.name }})
      </span>
      <button type="button" class="ps-arrow" aria-label="Màn hình tiếp theo" @click="nextScreen">
        &rarr;
      </button>

      <span class="ps-divider" aria-hidden="true"></span>

      <div class="ps-screens" role="group" aria-label="Chọn nhanh màn hình">
        <button
          v-for="s in SCREENS"
          :key="s.key"
          type="button"
          :class="['ps-btn', { 'ps-active': s.key === protoState.screen }]"
          @click="setScreen(s.key, `Mở ${s.name}`)"
        >
          {{ s.num }}. {{ s.name }}
        </button>
      </div>

      <span class="ps-divider" aria-hidden="true"></span>

      <div class="ps-roles" role="group" aria-label="Đổi vai trò kiểm thử">
        <span class="ps-role-hint">Vai trò:</span>
        <button
          type="button"
          :class="['ps-btn', { 'ps-active': activeRole === 'STAFF' }]"
          @click="setActorRole('STAFF')"
        >
          NV
        </button>
        <button
          type="button"
          :class="['ps-btn', { 'ps-active': activeRole === 'MANAGER' }]"
          @click="setActorRole('MANAGER')"
        >
          QL
        </button>
        <button
          type="button"
          :class="['ps-btn', { 'ps-active': activeRole === 'ADMIN' }]"
          @click="setActorRole('ADMIN')"
        >
          Admin
        </button>
      </div>
    </div>

    <output class="ps-readout" aria-live="polite">
      PROTOTYPE Style A (#0059FD) | vai trò={{ ROLE_LABELS[activeRole] }} | giỏ POS={{ cartCount }} | phiếu AI nháp={{ draftZtCount }} | {{ protoState.lastActionNote }}
    </output>
  </aside>
</template>

<style scoped>
.ps-dock {
  position: fixed;
  bottom: 10px;
  left: 50%;
  transform: translateX(-50%);
  z-index: 9999;
  max-width: calc(100vw - 16px);
  background: #090d16;
  color: #f8fafc;
  border: 1px solid rgba(148, 163, 184, 0.32);
  border-radius: 14px;
  padding: 6px 11px 5px;
  box-shadow: 0 14px 34px rgba(2, 6, 23, 0.45);
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 3px;
  font-size: 12px;
}
.ps-main-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  justify-content: center;
  gap: 4px;
}
.ps-arrow {
  width: 26px;
  height: 25px;
  border-radius: 6px;
  border: 1px solid rgba(148, 163, 184, 0.3);
  background: rgba(255, 255, 255, 0.08);
  color: #ffffff;
  font-weight: 700;
  display: grid;
  place-items: center;
}
.ps-arrow:hover { background: rgba(255, 255, 255, 0.18); }
.ps-label {
  padding: 0 4px;
  white-space: nowrap;
  color: #e2e8f0;
}
.ps-label strong { color: #60a5fa; }
.ps-divider {
  width: 1px;
  height: 15px;
  background: rgba(148, 163, 184, 0.28);
  margin: 0 2px;
}
.ps-screens, .ps-roles {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  justify-content: center;
  gap: 3px;
}
.ps-role-hint { color: #94a3b8; margin-right: 2px; }
.ps-btn {
  border: 1px solid transparent;
  background: rgba(255, 255, 255, 0.06);
  color: #cbd5e1;
  border-radius: 6px;
  padding: 3px 6px;
  font-size: 12px;
  white-space: nowrap;
}
.ps-btn:hover {
  background: rgba(255, 255, 255, 0.14);
  color: #ffffff;
}
.ps-active {
  background: rgba(0, 89, 253, 0.38);
  border-color: rgba(96, 165, 250, 0.75);
  color: #ffffff;
  font-weight: 600;
}
.ps-readout {
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  font-size: 12px;
  color: #94a3b8;
  text-align: center;
}
@media (max-width: 900px) {
  .ps-screens, .ps-divider { display: none; }
}
</style>
