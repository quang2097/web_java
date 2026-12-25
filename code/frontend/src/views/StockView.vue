<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { apiFetch, formatDateTime, formatVnd } from '../api/http';
import { useWorkspaceStore } from '../stores/workspace';

const workspace = useWorkspaceStore();

const warehouses = ref([]);
const suppliers = ref([]);
const allSkus = ref([]);
const inventoryRows = ref([]);
const ingestions = ref([]);
const transferSuggestions = ref([]);
const transfers = ref([]);
const imports = ref([]);

const selectedWhFilter = ref(null);
const busy = ref(false);
const notice = ref('');
const isError = ref(false);

// Bản chỉnh sửa cho từng phiếu giao hàng AI Không chạm trước khi bấm Duyệt
const draftEdits = reactive({});
const uploadWhId = ref(null);

// Form tạo kho mới
const showNewWh = ref(false);
const newWh = reactive({ code: '', name: '', type: 'RETAIL', idleLockMinutes: 30 });

// Form điều chuyển kho nội bộ
const transferForm = reactive({
  fromWarehouseId: null,
  toWarehouseId: null,
  note: '',
  lines: [{ skuId: null, quantity: 10 }],
});

// Form nhập kho thủ công
const importForm = reactive({
  warehouseId: null,
  supplierId: null,
  note: '',
  lines: [{ skuId: null, quantity: 20, unitCost: 25000 }],
});

const lowStockCount = computed(() => inventoryRows.value.filter((i) => i.low).length);

onMounted(loadAll);

// Tự làm mới danh sách phiếu giao hàng AI mỗi khi SseHub bắn sự kiện RECEIPT_PARSED
watch(
  () => workspace.ingestionRevision,
  () => {
    loadIngestions();
    loadInventory();
  }
);

function setNotice(msg, err = false) {
  notice.value = msg;
  isError.value = err;
}

async function loadAll() {
  try {
    const [whs, sups, prods] = await Promise.all([
      apiFetch('/api/management/warehouses'),
      apiFetch('/api/management/suppliers'),
      apiFetch('/api/management/products'),
    ]);
    warehouses.value = Array.isArray(whs) ? whs : [];
    suppliers.value = Array.isArray(sups) ? sups : [];
    const flatSkus = [];
    for (const p of Array.isArray(prods) ? prods : []) {
      for (const s of p.skus || []) {
        flatSkus.push({ ...s, displayName: `${p.name} ${s.variant || ''}`.trim() });
      }
    }
    allSkus.value = flatSkus;

    if (warehouses.value.length > 0) {
      const central = warehouses.value.find((w) => w.type === 'CENTRAL') || warehouses.value[0];
      const retail = warehouses.value.find((w) => w.type === 'RETAIL' && w.id !== central.id) || warehouses.value[0];
      if (!uploadWhId.value) uploadWhId.value = central.id;
      if (!importForm.warehouseId) importForm.warehouseId = central.id;
      if (!transferForm.fromWarehouseId) transferForm.fromWarehouseId = central.id;
      if (!transferForm.toWarehouseId) transferForm.toWarehouseId = retail.id;
    }
    if (allSkus.value.length > 0) {
      if (!transferForm.lines[0].skuId) transferForm.lines[0].skuId = allSkus.value[0].id;
      if (!importForm.lines[0].skuId) importForm.lines[0].skuId = allSkus.value[0].id;
    }

    await Promise.all([
      loadIngestions(),
      loadInventory(),
      loadTransfersAndSuggestions(),
      loadImports(),
    ]);
  } catch (err) {
    setNotice(err.message, true);
  }
}

async function loadIngestions() {
  const list = await apiFetch('/api/management/receipt-ingestions');
  ingestions.value = Array.isArray(list) ? list : [];
  for (const ing of ingestions.value) {
    if (ing.status === 'DRAFT' && !draftEdits[ing.id]) {
      draftEdits[ing.id] = {
        warehouseId: ing.targetWarehouseId || uploadWhId.value,
        supplierId: ing.matchedSupplierId || null,
        note: '',
        lines: (ing.lines || []).map((l) => ({
          id: l.id,
          rawName: l.rawName,
          confidence: l.confidence,
          skuId: l.matchedSkuId || null,
          quantity: Number(l.quantity || 1),
          unitCost: Number(l.unitCost || 0),
          prevUnitCost: l.prevUnitCost,
          lineWarning: l.lineWarning,
        })),
      };
    }
  }
  await workspace.refreshBadges();
}

async function loadInventory() {
  const qs = selectedWhFilter.value ? `?warehouseId=${selectedWhFilter.value}` : '';
  const list = await apiFetch(`/api/management/inventory${qs}`);
  inventoryRows.value = Array.isArray(list) ? list : [];
}

async function loadTransfersAndSuggestions() {
  const [sugs, hist] = await Promise.all([
    apiFetch('/api/management/reports/transfer-suggestions'),
    apiFetch('/api/management/transfers'),
  ]);
  transferSuggestions.value = Array.isArray(sugs) ? sugs : [];
  transfers.value = Array.isArray(hist) ? hist : [];
}

async function loadImports() {
  const list = await apiFetch('/api/management/imports');
  imports.value = Array.isArray(list) ? list : [];
}

// 1. Tải ảnh phiếu giao hàng (nén tối ưu <= 1280px giữ rõ nét chữ số) & Duyệt phiếu AI Không chạm
async function compressReceiptImage(file, maxEdge = 1280, quality = 0.86) {
  if (typeof document === 'undefined' || typeof createImageBitmap !== 'function') return file;
  if (file.size <= 300 * 1024) return file;
  let bitmap = null;
  try {
    bitmap = await createImageBitmap(file);
    const scale = Math.min(1, maxEdge / Math.max(bitmap.width, bitmap.height, 1));
    const w = Math.max(1, Math.round(bitmap.width * scale));
    const h = Math.max(1, Math.round(bitmap.height * scale));
    const canvas = document.createElement('canvas');
    canvas.width = w;
    canvas.height = h;
    const ctx = canvas.getContext('2d');
    if (!ctx) return file;
    ctx.drawImage(bitmap, 0, 0, w, h);
    const blob = await new Promise((resolve) => canvas.toBlob(resolve, 'image/jpeg', quality));
    if (!blob || blob.size >= file.size) return file;
    const baseName = (file.name || 'receipt').replace(/\.[^.]+$/, '');
    return new File([blob], `${baseName}.jpg`, { type: 'image/jpeg' });
  } catch {
    return file;
  } finally {
    if (bitmap && typeof bitmap.close === 'function') bitmap.close();
  }
}

async function onUploadReceipt(event) {
  const file = event.target.files?.[0];
  event.target.value = '';
  if (!file || busy.value) return;
  busy.value = true;
  try {
    const optimized = await compressReceiptImage(file);
    const fd = new FormData();
    fd.append('image', optimized);
    if (uploadWhId.value) fd.append('warehouseId', String(uploadWhId.value));
    const res = await apiFetch('/api/management/receipt-ingestions/upload', {
      method: 'POST',
      body: fd,
    });
    await loadIngestions();
    if (res?.duplicate) {
      setNotice(`Tệp ảnh này trùng lặp với phiếu #${res.ingestion?.id} đã có trong hệ thống.`, true);
    } else {
      setNotice(`Đã tự đọc xong phiếu nháp #${res?.ingestion?.id} (${res?.ingestion?.engineUsed}).`);
    }
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

async function approveIngestion(ing) {
  if (busy.value) return;
  const edit = draftEdits[ing.id];
  if (!edit) return;
  if (edit.lines.some((l) => !l.skuId)) {
    setNotice('Hãy chọn đầy đủ mã SKU cho tất cả các dòng hàng trước khi duyệt nhập kho.', true);
    return;
  }
  busy.value = true;
  try {
    const res = await apiFetch(`/api/management/receipt-ingestions/${ing.id}/approve`, {
      method: 'POST',
      body: {
        warehouseId: edit.warehouseId,
        supplierId: edit.supplierId || null,
        note: edit.note.trim() || null,
        lines: edit.lines.map((l) => ({
          skuId: l.skuId,
          quantity: Number(l.quantity),
          unitCost: Number(l.unitCost),
        })),
      },
    });
    delete draftEdits[ing.id];
    await Promise.all([loadIngestions(), loadInventory(), loadImports(), loadTransfersAndSuggestions()]);
    setNotice(`Đã duyệt phiếu AI #${ing.id} thành phiếu nhập kho chính thức #${res.approvedReceiptId}.`);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

async function rejectIngestion(ing) {
  if (busy.value) return;
  busy.value = true;
  try {
    await apiFetch(`/api/management/receipt-ingestions/${ing.id}/reject`, { method: 'POST' });
    delete draftEdits[ing.id];
    await loadIngestions();
    setNotice(`Đã từ chối phiếu giao hàng tạm #${ing.id}.`);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

// 2. Tồn kho đa điểm & Tạo kho mới
async function updateMinQty(row, newMin) {
  try {
    await apiFetch(`/api/management/inventory/${row.id}/min-quantity`, {
      method: 'PUT',
      body: { minQuantity: Math.max(0, Number(newMin || 0)) },
    });
    await Promise.all([loadInventory(), loadTransfersAndSuggestions()]);
    setNotice(`Đã cập nhật ngưỡng tồn tối thiểu của ${row.productName} tại ${row.warehouseCode}.`);
  } catch (err) {
    setNotice(err.message, true);
  }
}

async function createWarehouse() {
  if (busy.value) return;
  busy.value = true;
  try {
    const created = await apiFetch('/api/management/warehouses', {
      method: 'POST',
      body: {
        code: newWh.code.trim().toUpperCase(),
        name: newWh.name.trim(),
        type: newWh.type,
        idleLockMinutes: Number(newWh.idleLockMinutes),
      },
    });
    newWh.code = '';
    newWh.name = '';
    showNewWh.value = false;
    await loadAll();
    setNotice(`Đã thêm kho/cửa hàng ${created.code} (${created.name}).`);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

// 3. Điều chuyển kho nội bộ (1 chạm từ gợi ý AI hoặc lập phiếu tay)
async function executeSuggestedTransfer(sug) {
  if (busy.value) return;
  busy.value = true;
  try {
    const res = await apiFetch('/api/management/transfers', {
      method: 'POST',
      body: {
        fromWarehouseId: sug.fromWarehouseId,
        toWarehouseId: sug.toWarehouseId,
        note: `Điều chuyển theo gợi ý tồn thấp: ${sug.reason}`,
        lines: [{ skuId: sug.skuId, quantity: sug.suggestedQuantity }],
      },
    });
    await Promise.all([loadInventory(), loadTransfersAndSuggestions()]);
    setNotice(`Đã lập phiếu điều chuyển ${res.code} (${sug.suggestedQuantity} ${sug.unit} ${sug.skuName}).`);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

async function submitTransfer() {
  if (busy.value) return;
  busy.value = true;
  try {
    const res = await apiFetch('/api/management/transfers', {
      method: 'POST',
      body: {
        fromWarehouseId: transferForm.fromWarehouseId,
        toWarehouseId: transferForm.toWarehouseId,
        note: transferForm.note.trim(),
        lines: transferForm.lines.map((l) => ({
          skuId: l.skuId,
          quantity: Number(l.quantity),
        })),
      },
    });
    transferForm.note = '';
    transferForm.lines = [{ skuId: allSkus.value[0]?.id || null, quantity: 10 }];
    await Promise.all([loadInventory(), loadTransfersAndSuggestions()]);
    setNotice(`Đã hoàn tất phiếu điều chuyển ${res.code} (${res.fromWarehouseCode} -> ${res.toWarehouseCode}).`);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

// 4. Nhập kho thủ công
async function submitManualImport() {
  if (busy.value) return;
  busy.value = true;
  try {
    const res = await apiFetch('/api/management/imports', {
      method: 'POST',
      body: {
        warehouseId: importForm.warehouseId,
        supplierId: importForm.supplierId || null,
        note: importForm.note.trim(),
        lines: importForm.lines.map((l) => ({
          skuId: l.skuId,
          quantity: Number(l.quantity),
          unitCost: Number(l.unitCost),
        })),
      },
    });
    importForm.note = '';
    await Promise.all([loadInventory(), loadImports(), loadTransfersAndSuggestions()]);
    setNotice(`Đã lập phiếu nhập kho #${res.id} tổng trị giá ${formatVnd(res.total)}.`);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <div class="st-root">
    <div class="st-top">
      <div class="mc-tabs">
        <button
          type="button"
          :class="['mc-tab', { 'mc-tab-active': workspace.activeStockTab === 'zero-touch' }]"
          @click="workspace.activeStockTab = 'zero-touch'"
        >
          Phiếu giao hàng AI Không chạm ({{ workspace.draftIngestionCount }})
        </button>
        <button
          type="button"
          :class="['mc-tab', { 'mc-tab-active': workspace.activeStockTab === 'inventory' }]"
          @click="workspace.activeStockTab = 'inventory'"
        >
          Tồn kho Đa điểm ({{ lowStockCount }} cảnh báo)
        </button>
        <button
          type="button"
          :class="['mc-tab', { 'mc-tab-active': workspace.activeStockTab === 'transfers' }]"
          @click="workspace.activeStockTab = 'transfers'"
        >
          Điều chuyển Nội bộ ({{ transferSuggestions.length }} gợi ý)
        </button>
        <button
          type="button"
          :class="['mc-tab', { 'mc-tab-active': workspace.activeStockTab === 'imports' }]"
          @click="workspace.activeStockTab = 'imports'"
        >
          Nhập kho Thủ công
        </button>
      </div>
    </div>

    <div v-if="notice" :class="['mc-alert', isError ? 'mc-alert-error' : 'mc-alert-success']">
      {{ notice }}
    </div>

    <!-- TAB 1: Nhập kho AI Không chạm (WatchService + Ollama Qwen2.5-VL / Fallback + SHA-256) -->
    <template v-if="workspace.activeStockTab === 'zero-touch'">
      <section class="mc-panel">
        <div class="mc-panel-head">
          <div>
            <h2>Hàng đợi phiếu giao hàng tự động (AI)</h2>
            <p>
              Phiếu giao hàng từ máy scan tại cổng nhập kho sẽ tự động đổ về hàng đợi, hoặc bạn có thể tải ảnh trực tiếp tại đây.
              Hệ thống tự kiểm tra trùng lặp phiếu và chỉ cộng tồn kho sau khi thủ kho xác nhận duyệt.
            </p>
          </div>
          <div style="display: flex; align-items: center; gap: 8px; flex-wrap: wrap">
            <select v-model="uploadWhId" aria-label="Kho đích khi tải ảnh">
              <option v-for="w in warehouses" :key="w.id" :value="w.id">
                Kho nhận: {{ w.code }}
              </option>
            </select>
            <label class="mc-btn mc-btn-primary">
              <span>{{ busy ? 'Đang phân tích...' : 'Tải ảnh phiếu giao hàng' }}</span>
              <input
                type="file"
                accept=".jpg,.jpeg,.png,.webp"
                hidden
                :disabled="busy"
                @change="onUploadReceipt"
              />
            </label>
          </div>
        </div>

        <div v-if="ingestions.length === 0" class="mc-empty">
          Chưa có phiếu giao hàng nào trong hàng đợi. Hãy quét phiếu từ máy scan cổng kho hoặc bấm Tải ảnh phiếu giao hàng.
        </div>

        <div v-else class="st-ing-list">
          <article v-for="ing in ingestions" :key="ing.id" class="st-ing-card">
            <div class="st-ing-head">
              <div>
                <strong class="mc-tabular">#{{ ing.id }} - {{ ing.fileName }}</strong>
                <span
                  :class="[
                    'mc-badge',
                    ing.status === 'DRAFT'
                      ? 'mc-badge-amber'
                      : ing.status === 'APPROVED'
                        ? 'mc-badge-green'
                        : 'mc-badge-red',
                  ]"
                  style="margin-left: 8px"
                >
                  {{ ing.status === 'DRAFT' ? 'Chờ duyệt' : ing.status === 'APPROVED' ? 'Đã nhập kho' : 'Đã từ chối' }}
                </span>
                <span class="mc-badge mc-badge-blue" style="margin-left: 6px">
                  {{ ing.engineUsed === 'LOCAL_FALLBACK' ? 'Phân tích nội bộ' : 'AI nhận diện ảnh' }}
                </span>
                <div class="st-ing-meta mc-tabular">
                  Mã kiểm tra: {{ ing.fileSha256.slice(0, 12) }} · {{ formatDateTime(ing.createdAt) }}
                </div>
              </div>

              <div v-if="ing.status === 'DRAFT' && draftEdits[ing.id]" class="st-ing-controls">
                <select v-model="draftEdits[ing.id].warehouseId" aria-label="Kho nhập">
                  <option v-for="w in warehouses" :key="w.id" :value="w.id">
                    Nhập vào: {{ w.code }}
                  </option>
                </select>
                <select v-model="draftEdits[ing.id].supplierId" aria-label="Nhà cung cấp">
                  <option :value="null">-- Nhà cung cấp --</option>
                  <option v-for="sup in suppliers" :key="sup.id" :value="sup.id">{{ sup.name }}</option>
                </select>
                <button
                  type="button"
                  class="mc-btn mc-btn-success"
                  :disabled="busy"
                  @click="approveIngestion(ing)"
                >
                  Duyệt &amp; Cộng tồn kho
                </button>
                <button
                  type="button"
                  class="mc-btn mc-btn-danger"
                  :disabled="busy"
                  @click="rejectIngestion(ing)"
                >
                  Từ chối
                </button>
              </div>
            </div>

            <div v-if="ing.warningSummary" class="mc-alert mc-alert-warn" style="margin-top: 10px">
              {{ ing.warningSummary }}
            </div>

            <!-- Dòng hàng có thể chỉnh sửa trực tiếp khi ở trạng thái DRAFT -->
            <div tabindex="0" role="region" aria-label="Chi tiết dòng phiếu giao hàng" class="mc-table-wrap" style="margin-top: 10px">
              <table class="mc-table">
                <thead>
                  <tr>
                    <th>Tên đọc trên phiếu</th>
                    <th>Độ tin cậy</th>
                    <th>Khớp mã SKU hệ thống</th>
                    <th class="mc-text-right">Số lượng</th>
                    <th class="mc-text-right">Giá nhập mới</th>
                    <th class="mc-text-right">Giá lần trước</th>
                    <th>Cảnh báo</th>
                  </tr>
                </thead>
                <tbody v-if="ing.status === 'DRAFT' && draftEdits[ing.id]">
                  <tr v-for="ln in draftEdits[ing.id].lines" :key="ln.id">
                    <td><strong>{{ ln.rawName }}</strong></td>
                    <td>
                      <span :class="['mc-badge', ln.confidence === 'HIGH' ? 'mc-badge-green' : 'mc-badge-amber']">
                        {{ ln.confidence === 'HIGH' ? 'Khớp cao' : 'Cần rà soát' }}
                      </span>
                    </td>
                    <td>
                      <select v-model="ln.skuId" style="min-height: 32px; max-width: 240px">
                        <option :value="null">-- Chọn SKU --</option>
                        <option v-for="s in allSkus" :key="s.id" :value="s.id">
                          {{ s.code }} - {{ s.displayName }}
                        </option>
                      </select>
                    </td>
                    <td class="mc-text-right">
                      <input
                        v-model.number="ln.quantity"
                        type="number"
                        min="1"
                        class="mc-tabular mc-text-right"
                        style="width: 82px; min-height: 32px"
                      />
                    </td>
                    <td class="mc-text-right">
                      <input
                        v-model.number="ln.unitCost"
                        type="number"
                        min="0"
                        step="500"
                        class="mc-tabular mc-text-right"
                        style="width: 118px; min-height: 32px"
                      />
                    </td>
                    <td class="mc-text-right mc-tabular">
                      {{ ln.prevUnitCost != null ? formatVnd(ln.prevUnitCost) : '--' }}
                    </td>
                    <td>
                      <span v-if="ln.lineWarning" class="st-warn-text">{{ ln.lineWarning }}</span>
                      <span v-else style="color: var(--mc-subtle)">Ổn định</span>
                    </td>
                  </tr>
                </tbody>
                <tbody v-else>
                  <tr v-for="ln in ing.lines" :key="ln.id">
                    <td>{{ ln.rawName }}</td>
                    <td>
                      <span :class="['mc-badge', ln.confidence === 'HIGH' ? 'mc-badge-green' : 'mc-badge-amber']">
                        {{ ln.confidence === 'HIGH' ? 'Khớp cao' : 'Cần rà soát' }}
                      </span>
                    </td>
                    <td class="mc-tabular">{{ ln.matchedSkuCode }} - {{ ln.matchedSkuName }}</td>
                    <td class="mc-text-right mc-tabular">{{ ln.quantity }}</td>
                    <td class="mc-text-right mc-tabular">{{ formatVnd(ln.unitCost) }}</td>
                    <td class="mc-text-right mc-tabular">
                      {{ ln.prevUnitCost != null ? formatVnd(ln.prevUnitCost) : '--' }}
                    </td>
                    <td>{{ ln.lineWarning || 'Đã xử lý' }}</td>
                  </tr>
                </tbody>
              </table>
            </div>
          </article>
        </div>
      </section>
    </template>

    <!-- TAB 2: Tồn kho đa điểm & Khai báo kho -->
    <template v-else-if="workspace.activeStockTab === 'inventory'">
      <section class="mc-panel">
        <div class="mc-panel-head">
          <div>
            <h2>Tồn kho theo từng điểm kho &amp; cửa hàng bán lẻ</h2>
            <p>Lọc theo kho tổng hoặc từng chi nhánh để điều chỉnh ngưỡng cảnh báo tồn tối thiểu.</p>
          </div>
          <div style="display: flex; gap: 8px; flex-wrap: wrap">
            <select v-model="selectedWhFilter" @change="loadInventory">
              <option :value="null">Tất cả kho trong chuỗi ({{ warehouses.length }})</option>
              <option v-for="w in warehouses" :key="w.id" :value="w.id">
                {{ w.code }} - {{ w.name }} ({{ w.type }})
              </option>
            </select>
            <button type="button" class="mc-btn mc-btn-navy" @click="showNewWh = !showNewWh">
              {{ showNewWh ? 'Đóng tạo kho' : '+ Thêm kho / cửa hàng' }}
            </button>
          </div>
        </div>

        <form v-if="showNewWh" class="mc-form-row" style="margin-bottom: 16px" @submit.prevent="createWarehouse">
          <div class="mc-field">
            <label>Mã kho</label>
            <input v-model="newWh.code" type="text" pattern="[A-Za-z0-9_\-]{1,32}" placeholder="CH-Q3" required />
          </div>
          <div class="mc-field">
            <label>Tên kho / cửa hàng</label>
            <input v-model="newWh.name" type="text" placeholder="Cửa hàng Market Chain Quận 3" required />
          </div>
          <div class="mc-field">
            <label>Phân loại</label>
            <select v-model="newWh.type">
              <option value="RETAIL">RETAIL (Cửa hàng bán lẻ)</option>
              <option value="CENTRAL">CENTRAL (Kho tổng phân phối)</option>
            </select>
          </div>
          <div class="mc-field">
            <label>Khóa màn hình chờ</label>
            <select v-model.number="newWh.idleLockMinutes" class="mc-tabular">
              <option :value="0">0 phút (Tắt tự khóa)</option>
              <option :value="30">30 phút</option>
              <option :value="60">60 phút</option>
            </select>
          </div>
          <button type="submit" class="mc-btn mc-btn-primary" :disabled="busy">Lưu kho mới</button>
        </form>

        <div tabindex="0" role="region" aria-label="Bảng tồn kho đa chi nhánh" class="mc-table-wrap">
          <table class="mc-table">
            <thead>
              <tr>
                <th>Điểm kho</th>
                <th>Mã SKU</th>
                <th>Mặt hàng</th>
                <th class="mc-text-right">Tồn thực tế</th>
                <th class="mc-text-right">Ngưỡng cảnh báo</th>
                <th>Tình trạng</th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="inventoryRows.length === 0">
                <td colspan="6" class="mc-empty">Chưa có dữ liệu tồn kho tại điểm đang chọn.</td>
              </tr>
              <tr v-for="r in inventoryRows" :key="r.id">
                <td>
                  <strong class="mc-tabular">{{ r.warehouseCode }}</strong>
                  <div style="font-size: 12px; color: var(--mc-subtle)">{{ r.warehouseName }}</div>
                </td>
                <td class="mc-tabular">{{ r.code }}</td>
                <td>
                  <strong>{{ r.productName }}</strong>
                  <span style="color: var(--mc-subtle)"> {{ r.variant }} ({{ r.unit }})</span>
                </td>
                <td class="mc-text-right mc-tabular"><strong>{{ r.quantity }}</strong></td>
                <td class="mc-text-right">
                  <input
                    :value="r.minQuantity"
                    type="number"
                    min="0"
                    class="mc-tabular mc-text-right"
                    style="width: 84px; min-height: 32px"
                    @change="updateMinQty(r, $event.target.value)"
                  />
                </td>
                <td>
                  <span :class="['mc-badge', r.low ? 'mc-badge-red' : 'mc-badge-green']">
                    {{ r.low ? 'Cần tiếp hàng' : 'An toàn' }}
                  </span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </template>

    <!-- TAB 3: Điều chuyển kho nội bộ chống Deadlock -->
    <template v-else-if="workspace.activeStockTab === 'transfers'">
      <section v-if="transferSuggestions.length > 0" class="mc-panel">
        <div class="mc-panel-head">
          <div>
            <h2>Đề xuất điều chuyển nhanh từ Kho Tổng / Chi nhánh dư tồn</h2>
            <p>Bấm Chuyển ngay để trừ kho xuất và cộng kho nhận nguyên tử trong 1 giao dịch.</p>
          </div>
        </div>

        <div class="st-sug-list">
          <div v-for="(sug, idx) in transferSuggestions" :key="idx" class="st-sug-item">
            <div>
              <strong>{{ sug.skuName }}</strong>
              <span class="mc-tabular"> ({{ sug.skuCode }})</span>
              <div style="font-size: 12.5px; color: var(--mc-muted)">{{ sug.reason }}</div>
            </div>
            <button
              type="button"
              class="mc-btn mc-btn-primary mc-btn-sm"
              :disabled="busy"
              @click="executeSuggestedTransfer(sug)"
            >
              Chuyển ngay {{ sug.suggestedQuantity }} {{ sug.unit }} ({{ sug.fromWarehouseCode }} -> {{ sug.toWarehouseCode }})
            </button>
          </div>
        </div>
      </section>

      <div class="mc-grid-2">
        <section class="mc-panel">
          <div class="mc-panel-head">
            <div>
              <h2>Lập phiếu điều chuyển kho nội bộ</h2>
              <p>Hệ thống tự sắp xếp khóa tồn kho tăng dần để chống Deadlock khi nhiều kho chuyển đồng thời.</p>
            </div>
          </div>

          <form class="st-form" @submit.prevent="submitTransfer">
            <div class="mc-grid-2">
              <div class="mc-field">
                <label>Kho xuất hàng</label>
                <select v-model="transferForm.fromWarehouseId" required>
                  <option v-for="w in warehouses" :key="w.id" :value="w.id">{{ w.code }} - {{ w.name }}</option>
                </select>
              </div>
              <div class="mc-field">
                <label>Kho nhận hàng</label>
                <select v-model="transferForm.toWarehouseId" required>
                  <option v-for="w in warehouses" :key="w.id" :value="w.id">{{ w.code }} - {{ w.name }}</option>
                </select>
              </div>
            </div>

            <div v-for="(ln, idx) in transferForm.lines" :key="idx" class="st-line-row">
              <select v-model="ln.skuId" required>
                <option v-for="s in allSkus" :key="s.id" :value="s.id">{{ s.code }} - {{ s.displayName }}</option>
              </select>
              <input v-model.number="ln.quantity" type="number" min="1" class="mc-tabular" required />
              <button
                v-if="transferForm.lines.length > 1"
                type="button"
                class="mc-btn mc-btn-danger mc-btn-sm"
                @click="transferForm.lines.splice(idx, 1)"
              >
                Xóa
              </button>
            </div>

            <div style="display: flex; gap: 8px">
              <button
                type="button"
                class="mc-btn mc-btn-sm"
                @click="transferForm.lines.push({ skuId: allSkus[0]?.id || null, quantity: 5 })"
              >
                + Thêm dòng hàng
              </button>
            </div>

            <div class="mc-field">
              <label>Ghi chú điều chuyển</label>
              <input v-model="transferForm.note" type="text" placeholder="Ví dụ: Tiếp hàng cuối tuần cho CH-Q1" />
            </div>

            <button type="submit" class="mc-btn mc-btn-primary" :disabled="busy">
              Xác nhận điều chuyển kho
            </button>
          </form>
        </section>

        <section class="mc-panel">
          <div class="mc-panel-head">
            <h2>Lịch sử điều chuyển gần đây</h2>
          </div>

          <div tabindex="0" role="region" aria-label="Lịch sử phiếu điều chuyển" class="mc-table-wrap">
            <table class="mc-table">
              <thead>
                <tr>
                  <th>Mã phiếu</th>
                  <th>Luồng kho</th>
                  <th>Mặt hàng</th>
                  <th>Thời gian</th>
                </tr>
              </thead>
              <tbody>
                <tr v-if="transfers.length === 0">
                  <td colspan="4" class="mc-empty">Chưa có phiếu điều chuyển nào.</td>
                </tr>
                <tr v-for="t in transfers" :key="t.id">
                  <td class="mc-tabular"><strong>{{ t.code }}</strong></td>
                  <td class="mc-tabular">{{ t.fromWarehouseCode }} -> {{ t.toWarehouseCode }}</td>
                  <td>
                    <div v-for="l in t.lines" :key="l.skuId" class="mc-tabular">
                      {{ l.name }}: <strong>{{ l.quantity }}</strong>
                    </div>
                  </td>
                  <td class="mc-tabular">{{ formatDateTime(t.createdAt) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </section>
      </div>
    </template>

    <!-- TAB 4: Nhập kho thủ công -->
    <div v-else class="mc-grid-2">
      <section class="mc-panel">
        <div class="mc-panel-head">
          <div>
            <h2>Lập phiếu nhập hàng trực tiếp</h2>
            <p>Dùng khi nhập lô hàng không có ảnh phiếu giao hàng.</p>
          </div>
        </div>

        <form class="st-form" @submit.prevent="submitManualImport">
          <div class="mc-grid-2">
            <div class="mc-field">
              <label>Kho nhận hàng</label>
              <select v-model="importForm.warehouseId" required>
                <option v-for="w in warehouses" :key="w.id" :value="w.id">{{ w.code }} - {{ w.name }}</option>
              </select>
            </div>
            <div class="mc-field">
              <label>Nhà cung cấp</label>
              <select v-model="importForm.supplierId">
                <option :value="null">-- Chọn nhà cung cấp --</option>
                <option v-for="s in suppliers" :key="s.id" :value="s.id">{{ s.name }}</option>
              </select>
            </div>
          </div>

          <div v-for="(ln, idx) in importForm.lines" :key="idx" class="st-import-row">
            <select v-model="ln.skuId" required>
              <option v-for="s in allSkus" :key="s.id" :value="s.id">{{ s.code }} - {{ s.displayName }}</option>
            </select>
            <input v-model.number="ln.quantity" type="number" min="1" placeholder="SL" class="mc-tabular" required />
            <input
              v-model.number="ln.unitCost"
              type="number"
              min="0"
              step="500"
              placeholder="Giá nhập"
              class="mc-tabular"
              required
            />
            <button
              v-if="importForm.lines.length > 1"
              type="button"
              class="mc-btn mc-btn-danger mc-btn-sm"
              @click="importForm.lines.splice(idx, 1)"
            >
              Xóa
            </button>
          </div>

          <div>
            <button
              type="button"
              class="mc-btn mc-btn-sm"
              @click="importForm.lines.push({ skuId: allSkus[0]?.id || null, quantity: 10, unitCost: 20000 })"
            >
              + Thêm dòng nhập
            </button>
          </div>

          <div class="mc-field">
            <label>Ghi chú lô nhập</label>
            <input v-model="importForm.note" type="text" placeholder="Số hóa đơn đỏ / ghi chú kiểm hàng" />
          </div>

          <button type="submit" class="mc-btn mc-btn-primary" :disabled="busy">
            Lưu phiếu nhập &amp; Cộng tồn kho
          </button>
        </form>
      </section>

      <section class="mc-panel">
        <div class="mc-panel-head">
          <h2>Lịch sử phiếu nhập kho ({{ imports.length }})</h2>
        </div>

        <div tabindex="0" role="region" aria-label="Lịch sử phiếu nhập kho" class="mc-table-wrap">
          <table class="mc-table">
            <thead>
              <tr>
                <th>Mã</th>
                <th>Kho &amp; Nhà cung cấp</th>
                <th class="mc-text-right">Tổng tiền nhập</th>
                <th>Thời gian</th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="imports.length === 0">
                <td colspan="4" class="mc-empty">Chưa có phiếu nhập kho nào.</td>
              </tr>
              <tr v-for="imp in imports" :key="imp.id">
                <td class="mc-tabular"><strong>#{{ imp.id }}</strong></td>
                <td>
                  <strong>{{ imp.warehouseName }}</strong>
                  <div style="font-size: 12px; color: var(--mc-subtle)">{{ imp.supplierName || 'Nhập lẻ' }}</div>
                </td>
                <td class="mc-text-right mc-tabular"><strong>{{ formatVnd(imp.total) }}</strong></td>
                <td class="mc-tabular">{{ formatDateTime(imp.createdAt) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.st-root {
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.st-ing-list {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.st-ing-card {
  border: 1px solid var(--mc-border);
  border-radius: 8px;
  padding: 14px 16px;
  background: var(--mc-canvas);
}
.st-ing-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
}
.st-ing-meta {
  margin-top: 4px;
  font-size: 12px;
  color: var(--mc-subtle);
}
.st-ing-controls {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.st-warn-text {
  color: var(--mc-danger);
  font-weight: 600;
  font-size: 12px;
}
.st-sug-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.st-sug-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  padding: 10px 14px;
  border: 1px solid #93c5fd;
  border-radius: 8px;
  background: var(--mc-primary-tint);
}
.st-form {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.st-line-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 100px auto;
  gap: 8px;
}
.st-import-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 88px 124px auto;
  gap: 8px;
}
</style>
