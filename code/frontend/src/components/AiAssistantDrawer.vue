<script setup>
import { computed, nextTick, ref, watch } from 'vue';
import { apiFetch, isImeComposing } from '../api/http';
import { useAuthStore } from '../stores/auth';
import { useWorkspaceStore } from '../stores/workspace';

const auth = useAuthStore();
const workspace = useWorkspaceStore();

const drawerRef = ref(null);
const feedRef = ref(null);
const question = ref('');
const busy = ref(false);
const aiStatus = ref(null);
const messages = ref([
  {
    role: 'assistant',
    text: 'Chào Quản lý! Bạn có thể hỏi nhanh doanh thu hôm nay, gợi ý điều chuyển kho giữa các chi nhánh hoặc dự báo nhập hàng 7 ngày tới.',
    mode: null,
  },
]);

const engineBadge = computed(() => {
  const st = aiStatus.value;
  if (!st) return 'Tự động';
  if (Array.isArray(st.activeProviders) && st.activeProviders.length > 0) {
    return st.activeProviders.join(' + ');
  }
  if (st.ollamaReachable) return 'OLLAMA LAN';
  return 'NỘI BỘ (LOCAL)';
});

async function refreshAiStatus() {
  if (!auth.isAuthenticated) return;
  try {
    aiStatus.value = await apiFetch('/api/pos/ai/status');
  } catch {
    aiStatus.value = null;
  }
}

watch(
  () => workspace.aiDrawerOpen,
  async (open) => {
    await nextTick();
    const el = drawerRef.value;
    if (!el) return;
    if (open && auth.isManagerOrAdmin) {
      refreshAiStatus();
      if (typeof el.showPopover === 'function') {
        try {
          if (!el.matches(':popover-open')) el.showPopover();
        } catch {
          el.setAttribute('open', '');
        }
      } else {
        el.setAttribute('open', '');
      }
    } else if (typeof el.hidePopover === 'function') {
      try {
        if (el.matches(':popover-open')) el.hidePopover();
      } catch {
        el.removeAttribute('open');
      }
    } else {
      el.removeAttribute('open');
    }
  },
  { immediate: true }
);

async function ask(presetText) {
  if (busy.value) return;
  const q = (presetText ?? question.value).trim();
  if (!q) return;

  const history = messages.value
    .slice(1)
    .slice(-6)
    .map((m) => ({ role: m.role, text: m.text }));

  messages.value.push({ role: 'user', text: q });
  if (!presetText) question.value = '';
  busy.value = true;
  await nextTick();
  if (feedRef.value) feedRef.value.scrollTop = feedRef.value.scrollHeight;

  try {
    const res = await apiFetch('/api/management/ai/chat', {
      method: 'POST',
      body: { question: q, history },
    });
    messages.value.push({
      role: 'assistant',
      text: res?.answer || 'Chưa có dữ liệu phản hồi.',
      mode: res?.mode || 'LOCAL',
    });
  } catch (err) {
    messages.value.push({
      role: 'assistant',
      text: err.message || 'Không kết nối được trợ lý phân tích.',
      mode: 'ERROR',
    });
  } finally {
    busy.value = false;
    await nextTick();
    if (feedRef.value) feedRef.value.scrollTop = feedRef.value.scrollHeight;
  }
}

// Modern Web Guidance: IME-safe Enter submit (không gửi nhầm khi đang gõ bộ gõ tiếng Việt/CJK)
function onInputKeydown(event) {
  if (event.key === 'Enter') {
    event.preventDefault();
    if (isImeComposing(event)) return;
    ask();
  }
}
</script>

<template>
  <!-- Modern Web Guidance Rule 2: <dialog popover="manual"> nổi trên Top Layer mà không làm đơ (inert) bảng phía sau -->
  <dialog
    v-if="auth.isManagerOrAdmin"
    ref="drawerRef"
    popover="manual"
    aria-labelledby="ai-drawer-title"
    class="ai-drawer"
  >
    <div class="ai-head">
      <div>
        <div class="ai-title-row">
          <h2 id="ai-drawer-title">Trợ lý số liệu cửa hàng</h2>
          <span class="ai-engine-pill">{{ engineBadge }}</span>
        </div>
        <span>Tra cứu doanh thu, dự báo 7 ngày và điều chuyển kho nội bộ</span>
      </div>
      <button type="button" class="ai-close" @click="workspace.aiDrawerOpen = false">
        Đóng
      </button>
    </div>

    <div class="ai-prompts">
      <button type="button" :disabled="busy" @click="ask('Có gợi ý điều chuyển chi nhánh nào hôm nay không?')">
        Gợi ý điều chuyển kho
      </button>
      <button type="button" :disabled="busy" @click="ask('Tổng quan doanh thu hôm nay và mặt hàng bán chạy?')">
        Doanh thu hôm nay
      </button>
      <button type="button" :disabled="busy" @click="ask('Dự báo mặt hàng cần ưu tiên nhập thêm 7 ngày tới?')">
        Dự báo nhập 7 ngày
      </button>
    </div>

    <div ref="feedRef" class="ai-feed" role="log" aria-live="polite">
      <div
        v-for="(m, idx) in messages"
        :key="idx"
        :class="['ai-msg', m.role === 'user' ? 'ai-user' : 'ai-bot']"
      >
        <div v-if="m.role === 'assistant' && m.mode && m.mode !== 'ERROR'" class="ai-mode-tag">
          Nguồn: {{ m.mode }}
        </div>
        <div class="ai-text">{{ m.text }}</div>
      </div>
    </div>

    <form class="ai-form" @submit.prevent="ask()">
      <label for="ai-question-input" class="visually-hidden">Câu hỏi cho trợ lý cửa hàng</label>
      <input
        id="ai-question-input"
        v-model="question"
        type="text"
        placeholder="Hỏi doanh thu, tồn kho hoặc điều chuyển..."
        :disabled="busy"
        @keydown="onInputKeydown"
      />
      <button type="submit" class="mc-btn mc-btn-primary" :disabled="busy">
        {{ busy ? '...' : 'Hỏi' }}
      </button>
    </form>
  </dialog>
</template>

<style scoped>
.ai-drawer {
  margin: 0;
  inset: 16px 16px 24px auto;
  width: min(390px, calc(100vw - 32px));
  height: calc(100vh - 40px);
  padding: 0;
  border: 1px solid var(--mc-border);
  border-radius: 10px;
  background: var(--mc-surface);
  color: var(--mc-ink);
  box-shadow: 0 20px 42px rgba(9, 30, 58, 0.24);
  overflow: hidden;
}
.ai-drawer:is(:popover-open, [open]) {
  display: flex;
  flex-direction: column;
}
.ai-head {
  background: var(--mc-navy);
  color: #ffffff;
  padding: 14px 16px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.ai-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.ai-head h2 {
  margin: 0;
  font-size: 14px;
  font-weight: 700;
}
.ai-engine-pill {
  display: inline-block !important;
  margin-top: 0 !important;
  padding: 2px 7px;
  border-radius: 999px;
  background: rgba(96, 165, 250, 0.24);
  border: 1px solid rgba(147, 197, 253, 0.45);
  color: #e0f2fe !important;
  font-size: 10.5px !important;
  font-weight: 700;
  letter-spacing: 0.02em;
}
.ai-head span {
  display: block;
  margin-top: 2px;
  font-size: 11.5px;
  color: #bfdbfe;
}
.ai-close {
  border: 1px solid rgba(255, 255, 255, 0.25);
  background: rgba(255, 255, 255, 0.08);
  color: #ffffff;
  border-radius: 6px;
  padding: 5px 10px;
  font-size: 12px;
  font-weight: 600;
}
.ai-prompts {
  padding: 10px 12px;
  border-bottom: 1px solid var(--mc-rule);
  background: var(--mc-canvas);
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.ai-prompts button {
  border: 1px solid var(--mc-border);
  background: var(--mc-surface);
  color: var(--mc-ink);
  border-radius: 6px;
  padding: 5px 9px;
  font-size: 12px;
  font-weight: 600;
}
.ai-prompts button:hover:not(:disabled) {
  border-color: var(--mc-primary);
  color: var(--mc-primary);
}
.ai-feed {
  flex: 1;
  overflow-y: auto;
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.ai-msg {
  padding: 10px 12px;
  border-radius: 8px;
  font-size: 13px;
  line-height: 1.55;
  max-width: 92%;
}
.ai-mode-tag {
  font-size: 10.5px;
  font-weight: 700;
  color: var(--mc-primary);
  margin-bottom: 4px;
  text-transform: uppercase;
  letter-spacing: 0.03em;
}
.ai-text {
  white-space: pre-wrap;
}
.ai-bot {
  align-self: flex-start;
  background: var(--mc-canvas);
  border: 1px solid var(--mc-rule);
  color: var(--mc-ink);
}
.ai-user {
  align-self: flex-end;
  background: var(--mc-primary);
  color: #ffffff;
}
.ai-form {
  padding: 10px 12px;
  border-top: 1px solid var(--mc-rule);
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  gap: 8px;
}
</style>
