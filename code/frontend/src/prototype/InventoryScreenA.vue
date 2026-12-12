<!-- PROTOTYPE (throwaway): Screen 5 in Style A - Multi-Warehouse Stock, AI Forecast Transfer (Feature 12), Zero-Touch Receipt OCR (Feature 13) & Store Idle Policy -->
<script setup>
import { computed, reactive, ref } from 'vue';
import AppShellA from './AppShellA.vue';
import {
  activeRole,
  addAuditLog,
  adjustInventory,
  formatVnd,
  getWarehouseStock,
  nowStamp,
  protoState,
  setActorRole,
  triggerZeroTouchReceiptEvent,
} from './store';

defineProps({
  remainingText: { type: String, required: true },
});
const emit = defineEmits(['logout']);

const warehouseFilter = ref('ALL');
const searchQuery = ref('');
const invFeedback = ref('');
const invErr = ref(false);

// Cảnh báo & Đề xuất điều chuyển AI dựa trên sức bán 7 ngày tại CH-Q1 (Feature 12)
const aiTransferSuggestions = computed(() =>
  protoState.skus
    .map((sku) => {
      const q1Stock = getWarehouseStock(2, sku.id);
      const centralStock = getWarehouseStock(1, sku.id);
      const hoursLeft = Math.max(1, Math.round((q1Stock / Math.max(1, sku.avgDailySalesQ1)) * 24));
      const suggestedQty = Math.max(15, sku.avgDailySalesQ1 * 3 - q1Stock);
      return {
        sku,
        q1Stock,
        centralStock,
        hoursLeft,
        suggestedQty,
      };
    })
    .filter((item) => item.q1Stock <= item.sku.minStockLevel && item.centralStock >= item.suggestedQty)
);

function approveAiTransfer(sug) {
  const okOut = adjustInventory(1, sug.sku.id, -sug.suggestedQty);
  if (!okOut) return;
  adjustInventory(2, sug.sku.id, sug.suggestedQty);
  const code = `PCK-AI-${Math.floor(100 + Math.random() * 899)}`;
  protoState.stockVouchers.unshift({
    id: Date.now(),
    code,
    type: 'TRANSFER',
    sourceText: 'KHO-TONG -> CH-Q1 (Đề xuất AI)',
    summary: `${sug.sku.productName} (${sug.suggestedQty} ${sug.sku.unit})`,
    actor: protoState.currentUser.accountName,
    createdAt: nowStamp(),
  });
  addAuditLog('AI_STOCK_TRANSFER', code, `Duyệt đề xuất AI điều chuyển ${sug.suggestedQty} ${sug.sku.unit} "${sug.sku.productName}" từ KHO-TONG về CH-Q1`);
  invErr.value = false;
  invFeedback.value = `Đã lập & duyệt phiếu điều chuyển ${code}: chuyển ${sug.suggestedQty} ${sug.sku.unit} "${sug.sku.productName}" về CH-Q1.`;
  protoState.lastActionNote = `Duyệt điều chuyển AI ${code}`;
}

// Duyệt phiếu nhập kho AI Không chạm (Feature 13)
function approveZeroTouchReceipt(rcp) {
  if (rcp.status === 'APPROVED') return;
  for (const item of rcp.items) {
    adjustInventory(rcp.targetWarehouseId, item.skuId, Number(item.qty || 0));
    const sku = protoState.skus.find((s) => s.id === item.skuId);
    if (sku) sku.lastImportPrice = Number(item.importPrice || sku.lastImportPrice);
  }
  rcp.status = 'APPROVED';
  const wh = protoState.warehouses.find((w) => w.id === rcp.targetWarehouseId);
  const vCode = `PNK-ZT-${String(rcp.id).slice(-3)}`;
  protoState.stockVouchers.unshift({
    id: Date.now(),
    code: vCode,
    type: 'IMPORT',
    sourceText: `${rcp.supplier} -> ${wh ? wh.code : 'KHO-TONG'} (AI Không chạm)`,
    summary: rcp.items
      .map((i) => {
        const s = protoState.skus.find((x) => x.id === i.skuId);
        return `${s ? s.productName : i.rawText} (${i.qty})`;
      })
      .join(', '),
    actor: protoState.currentUser.accountName,
    createdAt: nowStamp(),
  });
  addAuditLog('ZERO_TOUCH_APPROVE', vCode, `Duyệt phiếu nhập AI Không chạm từ ảnh ${rcp.fileName} vào ${wh ? wh.code : 'KHO-TONG'}`);
  invErr.value = false;
  invFeedback.value = `Đã duyệt phiếu nhập ${vCode} từ ảnh "${rcp.fileName}" và cộng tồn kho tự động.`;
  protoState.lastActionNote = `Duyệt phiếu AI Không chạm ${vCode}`;
}

// Bảng tồn kho đa điểm
const stockRows = computed(() => {
  const q = searchQuery.value.trim().toLowerCase();
  return protoState.inventory
    .filter((inv) => warehouseFilter.value === 'ALL' || String(inv.warehouseId) === warehouseFilter.value)
    .map((inv) => {
      const wh = protoState.warehouses.find((w) => w.id === inv.warehouseId);
      const sku = protoState.skus.find((s) => s.id === inv.skuId);
      return {
        invId: inv.id,
        warehouseId: inv.warehouseId,
        warehouseCode: wh ? wh.code : 'KHO',
        warehouseName: wh ? wh.name : '',
        skuId: inv.skuId,
        skuCode: sku ? sku.code : '',
        productName: sku ? sku.productName : '',
        variant: sku ? sku.variant : '',
        unit: sku ? sku.unit : '',
        minStockLevel: sku ? sku.minStockLevel : 10,
        unitPrice: sku ? sku.unitPrice : 0,
        quantity: inv.quantity,
        version: inv.version,
      };
    })
    .filter(
      (r) =>
        !q ||
        r.skuCode.toLowerCase().includes(q) ||
        r.productName.toLowerCase().includes(q) ||
        r.warehouseCode.toLowerCase().includes(q)
    );
});

// Phiếu Nhập / Chuyển kho thủ công (Feature 5)
const manualVoucher = reactive({
  type: 'TRANSFER', // 'IMPORT' | 'TRANSFER'
  fromWarehouseId: 1,
  toWarehouseId: 2,
  supplierName: 'Nhà cung cấp Unilever Việt Nam',
  skuId: 101,
  quantity: 20,
});

function submitManualVoucher() {
  const qty = Number(manualVoucher.quantity || 0);
  const sku = protoState.skus.find((s) => s.id === Number(manualVoucher.skuId));
  if (!sku || qty <= 0) {
    invErr.value = true;
    invFeedback.value = 'Số lượng lập phiếu phải lớn hơn 0.';
    return;
  }
  const toWh = protoState.warehouses.find((w) => w.id === Number(manualVoucher.toWarehouseId));
  if (manualVoucher.type === 'TRANSFER') {
    if (manualVoucher.fromWarehouseId === manualVoucher.toWarehouseId) {
      invErr.value = true;
      invFeedback.value = 'Kho xuất và kho nhận phải khác nhau.';
      return;
    }
    const fromWh = protoState.warehouses.find((w) => w.id === Number(manualVoucher.fromWarehouseId));
    const ok = adjustInventory(fromWh.id, sku.id, -qty);
    if (!ok) {
      invErr.value = true;
      invFeedback.value = `Tồn kho tại ${fromWh.code} không đủ ${qty} ${sku.unit.toLowerCase()} để xuất chuyển.`;
      return;
    }
    adjustInventory(toWh.id, sku.id, qty);
    const code = `PCK-20261205-${Math.floor(10 + Math.random() * 89)}`;
    protoState.stockVouchers.unshift({
      id: Date.now(),
      code,
      type: 'TRANSFER',
      sourceText: `${fromWh.code} -> ${toWh.code}`,
      summary: `${sku.productName} (${qty} ${sku.unit})`,
      actor: protoState.currentUser.accountName,
      createdAt: nowStamp(),
    });
    addAuditLog('STOCK_TRANSFER', code, `Chuyển ${qty} ${sku.unit} "${sku.productName}" từ ${fromWh.code} sang ${toWh.code}`);
    invErr.value = false;
    invFeedback.value = `Đã hoàn tất phiếu chuyển kho ${code}.`;
  } else {
    adjustInventory(toWh.id, sku.id, qty);
    const code = `PNK-20261205-${Math.floor(10 + Math.random() * 89)}`;
    protoState.stockVouchers.unshift({
      id: Date.now(),
      code,
      type: 'IMPORT',
      sourceText: `${manualVoucher.supplierName} -> ${toWh.code}`,
      summary: `${sku.productName} (${qty} ${sku.unit})`,
      actor: protoState.currentUser.accountName,
      createdAt: nowStamp(),
    });
    addAuditLog('STOCK_IMPORT', code, `Nhập ${qty} ${sku.unit} "${sku.productName}" vào ${toWh.code}`);
    invErr.value = false;
    invFeedback.value = `Đã hoàn tất phiếu nhập kho ${code}.`;
  }
}

function updateStoreLockPolicy(wh, val) {
  wh.idleLockMinutes = Number(val);
  addAuditLog('STORE_POLICY', wh.code, `Đổi cấu hình tự khóa màn hình chờ sang ${wh.idleLockMinutes === 0 ? 'Tắt tự khóa trong ca' : wh.idleLockMinutes + ' phút'}`);
  invErr.value = false;
  invFeedback.value = `Đã lưu cấu hình khóa màn hình chờ cho ${wh.code}.`;
}
</script>

<template>
  <AppShellA
    title="Kho đa điểm, Dự báo Tồn &amp; Duyệt Phiếu Giao Hàng"
    subtitle="Tự động đọc ảnh phiếu giao hàng từ máy scan kho, cảnh báo mặt hàng sắp cạn kệ và điều chuyển hàng giữa Kho Tổng với các cửa hàng."
    :remaining-text="remainingText"
    @logout="emit('logout')"
  >
    <template #actions>
      <button
        v-if="activeRole !== 'STAFF'"
        type="button"
        class="inv-sim-btn"
        @click="triggerZeroTouchReceiptEvent"
      >
        Thử nghiệm: Máy scan kho vừa chụp phiếu mới
      </button>
    </template>

    <div v-if="activeRole === 'STAFF'" class="inv-restricted">
      <h2>Giới hạn quyền truy cập</h2>
      <p>Phân hệ điều phối kho và duyệt phiếu giao hàng dành cho Quản lý cửa hàng và Quản trị viên.</p>
      <div class="inv-switch-btns">
        <button type="button" @click="setActorRole('MANAGER')">Xem dưới quyền Quản lý</button>
        <button type="button" class="inv-primary-btn" @click="setActorRole('ADMIN')">Xem dưới quyền Quản trị viên</button>
      </div>
    </div>

    <div v-else>
      <div class="inv-tabs-bar">
        <div class="inv-tabs" role="tablist">
          <button
            type="button"
            role="tab"
            :aria-selected="protoState.selectedInventoryTab === 'zero-touch'"
            :class="['inv-tab', { 'inv-tab-active': protoState.selectedInventoryTab === 'zero-touch' }]"
            @click="protoState.selectedInventoryTab = 'zero-touch'"
          >
            Phiếu giao hàng tự đọc ({{ protoState.zeroTouchReceipts.length }})
          </button>
          <button
            type="button"
            role="tab"
            :aria-selected="protoState.selectedInventoryTab === 'forecast'"
            :class="['inv-tab', { 'inv-tab-active': protoState.selectedInventoryTab === 'forecast' }]"
            @click="protoState.selectedInventoryTab = 'forecast'"
          >
            Cảnh báo cạn kệ &amp; Tồn kho ({{ aiTransferSuggestions.length }} mặt hàng)
          </button>
          <button
            type="button"
            role="tab"
            :aria-selected="protoState.selectedInventoryTab === 'vouchers'"
            :class="['inv-tab', { 'inv-tab-active': protoState.selectedInventoryTab === 'vouchers' }]"
            @click="protoState.selectedInventoryTab = 'vouchers'"
          >
            Phiếu Kho &amp; Cấu hình Cửa hàng
          </button>
        </div>
      </div>

      <p v-if="invFeedback" :class="['inv-msg', invErr ? 'inv-msg-err' : 'inv-msg-ok']">{{ invFeedback }}</p>

      <!-- TAB 1: NHẬP KHO KHÔNG CHẠM (ZERO-TOUCH RECEIPT INGESTION - FEATURE 13) -->
      <div v-if="protoState.selectedInventoryTab === 'zero-touch'" class="inv-zt-list">
        <article v-for="rcp in protoState.zeroTouchReceipts" :key="rcp.id" class="inv-zt-card">
          <div class="inv-zt-head">
            <div>
              <div class="inv-zt-title">
                <strong>{{ rcp.supplier }}</strong>
                <span :class="['inv-pill', rcp.status === 'DRAFT' ? 'inv-pill-draft' : 'inv-pill-ok']">
                  {{ rcp.status === 'DRAFT' ? 'Phiếu nháp chờ duyệt' : 'Đã duyệt cộng tồn kho' }}
                </span>
              </div>
              <div class="inv-zt-meta inv-tabular">
                Ảnh gốc từ máy scan: <strong>{{ rcp.fileName }}</strong> | Tiếp nhận lúc {{ rcp.detectedAt }}
              </div>
            </div>

            <div class="inv-zt-actions">
              <select v-model.number="rcp.targetWarehouseId" :disabled="rcp.status === 'APPROVED'">
                <option v-for="w in protoState.warehouses" :key="w.id" :value="w.id">Nhập vào: {{ w.code }}</option>
              </select>
              <button
                v-if="rcp.status === 'DRAFT'"
                type="button"
                class="inv-primary-btn"
                @click="approveZeroTouchReceipt(rcp)"
              >
                Duyệt nhập kho
              </button>
            </div>
          </div>

          <p class="inv-zt-warn">{{ rcp.warningSummary }}</p>

          <div class="inv-table-wrap">
            <table class="inv-table">
              <thead>
                <tr>
                  <th>Tên hàng đọc trên phiếu giấy</th>
                  <th>Khớp mã SKU hệ thống</th>
                  <th class="inv-right">Số lượng</th>
                  <th class="inv-right">Giá nhập mới</th>
                  <th class="inv-right">Giá kỳ trước</th>
                  <th>Đối chiếu giá &amp; tên hàng</th>
                </tr>
              </thead>
              <tbody>
                <tr
                  v-for="(item, idx) in rcp.items"
                  :key="idx"
                  :class="{ 'inv-row-warn': item.confidence === 'LOW' }"
                >
                  <td>{{ item.rawText }}</td>
                  <td>
                    <select v-model.number="item.skuId" :disabled="rcp.status === 'APPROVED'">
                      <option v-for="s in protoState.skus" :key="s.id" :value="s.id">
                        {{ s.code }} - {{ s.productName }} ({{ s.unit }})
                      </option>
                    </select>
                  </td>
                  <td class="inv-right">
                    <input
                      v-model.number="item.qty"
                      type="number"
                      min="1"
                      class="inv-num-input inv-tabular"
                      :disabled="rcp.status === 'APPROVED'"
                    />
                  </td>
                  <td class="inv-right">
                    <input
                      v-model.number="item.importPrice"
                      type="number"
                      step="500"
                      class="inv-price-input inv-tabular"
                      :disabled="rcp.status === 'APPROVED'"
                    />
                  </td>
                  <td class="inv-right inv-tabular">{{ formatVnd(item.prevPrice) }}</td>
                  <td>
                    <span v-if="item.importPrice > item.prevPrice" class="inv-tag-hike inv-tabular">
                      Tăng +{{ formatVnd(item.importPrice - item.prevPrice) }}
                    </span>
                    <span v-else-if="item.confidence === 'LOW'" class="inv-tag-low">
                      Chữ viết tắt, cần kiểm tra SKU
                    </span>
                    <span v-else class="inv-tag-match">Khớp chính xác</span>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </article>
      </div>

      <!-- TAB 2: DỰ BÁO ĐỨT HÀNG & BẢNG TỒN KHO ĐA ĐIỂM (FEATURES 5 & 12) -->
      <div v-else-if="protoState.selectedInventoryTab === 'forecast'">
        <section v-if="aiTransferSuggestions.length" class="inv-forecast-box" aria-label="Đề xuất điều chuyển kho">
          <div class="inv-fc-head">
            <strong>Mặt hàng sắp hết trên kệ tại Cửa hàng Quận 1 (CH-Q1)</strong>
            <span>Tính từ sức bán thực tế 7 ngày qua và lượng hàng sẵn có tại Kho Tổng Thủ Đức</span>
          </div>
          <div class="inv-fc-list">
            <div v-for="sug in aiTransferSuggestions" :key="sug.sku.id" class="inv-fc-row">
              <div>
                <strong>{{ sug.sku.productName }} ({{ sug.sku.variant }})</strong>
                <span class="inv-tabular">
                  Tồn CH-Q1: <b class="inv-low">{{ sug.q1Stock }} {{ sug.sku.unit }}</b> (tối thiểu {{ sug.sku.minStockLevel }}, đủ bán khoảng {{ sug.hoursLeft }} giờ) | Kho Tổng còn: <b>{{ sug.centralStock }} {{ sug.sku.unit }}</b>
                </span>
              </div>
              <button type="button" class="inv-primary-btn" @click="approveAiTransfer(sug)">
                Chuyển ngay {{ sug.suggestedQty }} {{ sug.sku.unit }} về CH-Q1
              </button>
            </div>
          </div>
        </section>

        <div class="inv-filters">
          <select v-model="warehouseFilter" aria-label="Lọc theo kho">
            <option value="ALL">Tất cả kho &amp; cửa hàng</option>
            <option v-for="wh in protoState.warehouses" :key="wh.id" :value="String(wh.id)">
              {{ wh.code }} ({{ wh.name }})
            </option>
          </select>
          <input v-model="searchQuery" type="text" placeholder="Tìm mã SKU, tên sản phẩm hoặc mã kho..." />
        </div>

        <div class="inv-table-wrap">
          <table class="inv-table">
            <thead>
              <tr>
                <th>Điểm lưu trữ</th>
                <th>Mã vạch SKU</th>
                <th>Sản phẩm &amp; quy cách</th>
                <th class="inv-right">Ngưỡng tối thiểu</th>
                <th class="inv-right">Tồn thực tế</th>
                <th class="inv-center">Lượt cập nhật</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in stockRows" :key="row.invId">
                <td>
                  <strong class="inv-code">{{ row.warehouseCode }}</strong>
                  <span class="inv-sub">{{ row.warehouseName }}</span>
                </td>
                <td class="inv-tabular">{{ row.skuCode }}</td>
                <td>
                  <div class="inv-prod">{{ row.productName }}</div>
                  <div class="inv-sub">{{ row.variant }} ({{ row.unit }})</div>
                </td>
                <td class="inv-right inv-tabular">{{ row.minStockLevel }}</td>
                <td class="inv-right inv-tabular">
                  <strong :class="row.quantity <= row.minStockLevel ? 'inv-low' : 'inv-ok'">
                    {{ row.quantity }} {{ row.unit }}
                  </strong>
                </td>
                <td class="inv-center inv-tabular inv-ver">v{{ row.version }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>

      <!-- TAB 3: PHIẾU KHO THỦ CÔNG & CẤU HÌNH KHÓA MÀN HÌNH CHỜ THEO CỬA HÀNG -->
      <div v-else class="inv-split-2">
        <section>
          <h2 class="inv-sec-h">Lập phiếu Nhập kho / Điều chuyển thủ công</h2>
          <form class="inv-form" @submit.prevent="submitManualVoucher">
            <div class="inv-grid-2">
              <div class="inv-field">
                <label>Loại chứng từ</label>
                <select v-model="manualVoucher.type">
                  <option value="TRANSFER">Phiếu chuyển kho nội bộ</option>
                  <option value="IMPORT">Phiếu nhập hàng từ Nhà cung cấp</option>
                </select>
              </div>
              <div class="inv-field">
                <label>Kho nhận hàng</label>
                <select v-model.number="manualVoucher.toWarehouseId">
                  <option v-for="w in protoState.warehouses" :key="w.id" :value="w.id">{{ w.code }} - {{ w.name }}</option>
                </select>
              </div>
            </div>

            <div v-if="manualVoucher.type === 'TRANSFER'" class="inv-field">
              <label>Kho xuất hàng</label>
              <select v-model.number="manualVoucher.fromWarehouseId">
                <option v-for="w in protoState.warehouses" :key="w.id" :value="w.id">{{ w.code }} - {{ w.name }}</option>
              </select>
            </div>
            <div v-else class="inv-field">
              <label>Tên nhà cung cấp</label>
              <input v-model="manualVoucher.supplierName" type="text" />
            </div>

            <div class="inv-grid-2">
              <div class="inv-field">
                <label>Mặt hàng SKU</label>
                <select v-model.number="manualVoucher.skuId">
                  <option v-for="s in protoState.skus" :key="s.id" :value="s.id">{{ s.productName }} ({{ s.unit }})</option>
                </select>
              </div>
              <div class="inv-field">
                <label>Số lượng</label>
                <input v-model.number="manualVoucher.quantity" type="number" min="1" class="inv-tabular" />
              </div>
            </div>

            <button type="submit" class="inv-primary-btn">Lưu chứng từ &amp; Cập nhật tồn kho</button>
          </form>

          <h3 class="inv-sub-h">Chính sách tự khóa màn hình chờ theo điểm bán (Feature 1)</h3>
          <div class="inv-table-wrap">
            <table class="inv-table">
              <thead>
                <tr>
                  <th>Điểm kho / Cửa hàng</th>
                  <th>Loại</th>
                  <th>Chế độ tự khóa màn hình chờ</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="wh in protoState.warehouses" :key="wh.id">
                  <td>
                    <strong class="inv-code">{{ wh.code }}</strong>
                    <span class="inv-sub">{{ wh.name }}</span>
                  </td>
                  <td>{{ wh.type === 'CENTRAL' ? 'Kho Tổng' : 'Cửa hàng bán lẻ' }}</td>
                  <td>
                    <select
                      :value="wh.idleLockMinutes"
                      :disabled="activeRole !== 'ADMIN'"
                      @change="updateStoreLockPolicy(wh, $event.target.value)"
                    >
                      <option :value="0">Tắt tự khóa trong ca (Dành cho điểm vắng khách)</option>
                      <option :value="30">Khóa PIN sau 30 phút không thao tác</option>
                      <option :value="60">Khóa PIN sau 60 phút không thao tác</option>
                    </select>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </section>

        <section class="inv-right-col">
          <h2 class="inv-sec-h">Sổ chứng từ Nhập / Chuyển kho ({{ protoState.stockVouchers.length }})</h2>
          <div class="inv-table-wrap">
            <table class="inv-table">
              <thead>
                <tr>
                  <th>Số phiếu &amp; Thời gian</th>
                  <th>Luồng hàng</th>
                  <th>Chi tiết mặt hàng</th>
                  <th>Người duyệt</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="v in protoState.stockVouchers" :key="v.id">
                  <td class="inv-tabular">
                    <strong class="inv-code">{{ v.code }}</strong>
                    <span class="inv-sub">{{ v.createdAt }}</span>
                  </td>
                  <td>{{ v.sourceText }}</td>
                  <td>{{ v.summary }}</td>
                  <td>{{ v.actor }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </section>
      </div>
    </div>
  </AppShellA>
</template>

<style scoped>
.inv-tabular { font-variant-numeric: tabular-nums; }
.inv-mono { font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace; font-size: 12px; }
.inv-sim-btn {
  height: 38px;
  padding: 0 14px;
  border: 0;
  border-radius: 7px;
  background: #0059fd;
  color: #ffffff;
  font-size: 12px;
  font-weight: 600;
}
.inv-sim-btn:hover { background: #0047cc; }
.inv-restricted { max-width: 520px; padding: 20px 0; }
.inv-switch-btns { display: flex; gap: 10px; margin-top: 14px; }
.inv-switch-btns button {
  height: 40px;
  padding: 0 14px;
  border: 1px solid #cbd5e1;
  border-radius: 7px;
  background: #ffffff;
  color: #01183f;
  font-size: 13px;
  font-weight: 600;
}
.inv-primary-btn {
  height: 38px;
  padding: 0 14px;
  border: 0 !important;
  border-radius: 7px;
  background: #0059fd !important;
  color: #ffffff !important;
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
}
.inv-primary-btn:hover { background: #0047cc !important; }
.inv-tabs-bar { margin-bottom: 16px; }
.inv-tabs { display: flex; flex-wrap: wrap; gap: 6px; }
.inv-tab {
  border: 1px solid #cbd5e1;
  background: #ffffff;
  color: #475569;
  padding: 8px 14px;
  border-radius: 7px;
  font-size: 13px;
  font-weight: 600;
}
.inv-tab-active {
  background: #0059fd;
  border-color: #0059fd;
  color: #ffffff;
}
.inv-msg { margin: 0 0 14px; padding: 10px 14px; border-radius: 7px; font-size: 12px; }
.inv-msg-ok { background: #eff6ff; border: 1px solid #bfdbfe; color: #1e3a8a; }
.inv-msg-err { background: #fef2f2; border: 1px solid #fecaca; color: #991b1b; }

.inv-zt-list { display: flex; flex-direction: column; gap: 18px; }
.inv-zt-card {
  border: 1px solid #cbd5e1;
  border-radius: 8px;
  padding: 16px 18px;
  background: #ffffff;
}
.inv-zt-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  flex-wrap: wrap;
  gap: 12px;
}
.inv-zt-title { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; font-size: 15px; }
.inv-pill { padding: 3px 8px; border-radius: 5px; font-size: 12px; font-weight: 700; }
.inv-pill-draft { background: #eff6ff; color: #0059fd; }
.inv-pill-ok { background: #ecfdf5; color: #047857; }
.inv-zt-meta { margin-top: 4px; font-size: 12px; color: #475569; }
.inv-zt-actions { display: flex; align-items: center; gap: 8px; }
.inv-zt-actions select,
.inv-table select {
  height: 36px;
  padding: 0 10px;
  border: 1px solid #cbd5e1;
  border-radius: 6px;
  background: #ffffff !important;
  color: #01183f !important;
  font-size: 12px;
}
.inv-zt-warn {
  margin: 12px 0;
  padding: 9px 12px;
  border-radius: 6px;
  background: #fffbeb;
  border: 1px solid #fde68a;
  color: #92400e;
  font-size: 12px;
}
.inv-row-warn { background: #fffdf5; }
.inv-num-input {
  width: 72px;
  height: 34px;
  padding: 0 8px;
  border: 1px solid #cbd5e1;
  border-radius: 5px;
  text-align: right;
  background: #ffffff !important;
  color: #01183f !important;
}
.inv-price-input {
  width: 106px;
  height: 34px;
  padding: 0 8px;
  border: 1px solid #cbd5e1;
  border-radius: 5px;
  text-align: right;
  background: #ffffff !important;
  color: #01183f !important;
}
.inv-tag-hike { color: #b91c1c; font-weight: 700; font-size: 12px; }
.inv-tag-low { color: #b45309; font-weight: 700; font-size: 12px; }
.inv-tag-match { color: #047857; font-weight: 600; font-size: 12px; }

.inv-forecast-box {
  margin-bottom: 18px;
  padding: 15px 18px;
  border: 1px solid #93c5fd;
  border-radius: 8px;
  background: #eff6ff;
}
.inv-fc-head strong { display: block; font-size: 14px; color: #091e3a; }
.inv-fc-head span { display: block; font-size: 12px; color: #475569; margin-top: 2px; }
.inv-fc-list { margin-top: 12px; display: flex; flex-direction: column; gap: 10px; }
.inv-fc-row {
  padding: 10px 12px;
  border-radius: 7px;
  background: #ffffff;
  border: 1px solid #bfdbfe;
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  font-size: 13px;
}
.inv-fc-row span { display: block; font-size: 12px; color: #475569; margin-top: 3px; }

.inv-filters { display: flex; flex-wrap: wrap; gap: 10px; margin-bottom: 14px; }
.inv-filters select,
.inv-filters input {
  height: 40px;
  padding: 0 12px;
  border: 1px solid #cbd5e1;
  border-radius: 7px;
  font-size: 13px;
  background: #ffffff !important;
  color: #01183f !important;
}
.inv-filters input { flex: 1; min-width: 240px; }
.inv-table-wrap { border: 1px solid #e2e8f0; border-radius: 8px; overflow-x: auto; }
.inv-table { width: 100%; border-collapse: collapse; font-size: 12px; text-align: left; }
.inv-table th {
  background: #f8fafc;
  color: #091e3a;
  font-weight: 600;
  padding: 10px 13px;
  border-bottom: 1px solid #e2e8f0;
}
.inv-table td { padding: 10px 13px; border-bottom: 1px solid #f1f5f9; vertical-align: middle; }
.inv-table tbody tr:last-child td { border-bottom: 0; }
.inv-code { display: block; font-weight: 700; color: #01183f; }
.inv-prod { font-weight: 600; color: #01183f; font-size: 13px; }
.inv-sub { display: block; font-size: 12px; color: #64748b; margin-top: 2px; }
.inv-right { text-align: right; }
.inv-center { text-align: center; }
.inv-ok { color: #01183f; }
.inv-low { color: #b91c1c; font-weight: 700; }
.inv-ver { color: #64748b; }

.inv-split-2 { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1.15fr); gap: 28px; align-items: start; }
.inv-split-2 > section { min-width: 0; }
.inv-sec-h { margin: 0 0 12px; font-size: 16px; color: #01183f; }
.inv-sub-h { margin: 24px 0 10px; font-size: 15px; color: #01183f; }
.inv-form { display: flex; flex-direction: column; gap: 12px; }
.inv-grid-2 { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 10px; }
.inv-field label { display: block; font-size: 12px; font-weight: 600; margin-bottom: 5px; }
.inv-field input,
.inv-field select {
  width: 100%;
  height: 40px;
  padding: 0 11px;
  border: 1px solid #cbd5e1;
  border-radius: 7px;
  background: #ffffff !important;
  color: #01183f !important;
  font-size: 13px;
}
.inv-right-col { border-left: 1px solid #e2e8f0; padding-left: 24px; }
@media (max-width: 1040px) {
  .inv-split-2 { grid-template-columns: 1fr; }
  .inv-right-col { border-left: 0; border-top: 1px solid #e2e8f0; padding-left: 0; padding-top: 22px; }
}
</style>
