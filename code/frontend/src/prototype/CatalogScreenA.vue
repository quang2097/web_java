<!-- PROTOTYPE (throwaway): Screen 4 in Style A - Categories, Products & SKU Variants Management (Feature 4) -->
<script setup>
import { computed, reactive, ref } from 'vue';
import AppShellA from './AppShellA.vue';
import { activeRole, addAuditLog, formatVnd, protoState, setActorRole } from './store';

defineProps({
  remainingText: { type: String, required: true },
});
const emit = defineEmits(['logout']);

const filterCat = ref('ALL');
const searchSku = ref('');
const catFeedback = ref('');
const skuFeedback = ref('');
const skuErr = ref(false);

const newCat = reactive({ code: '', name: '' });

const newSku = reactive({
  categoryId: 1,
  code: '',
  productName: '',
  variant: '',
  unit: 'Hộp',
  unitPrice: 35000,
  vatRate: 8,
  minStockLevel: 12,
});

const editedPrices = reactive({});

const filteredSkus = computed(() => {
  const q = searchSku.value.trim().toLowerCase();
  return protoState.skus
    .filter((s) => filterCat.value === 'ALL' || String(s.categoryId) === filterCat.value)
    .filter(
      (s) =>
        !q ||
        s.code.toLowerCase().includes(q) ||
        s.productName.toLowerCase().includes(q)
    )
    .map((s) => {
      const cat = protoState.categories.find((c) => c.id === s.categoryId);
      return {
        ...s,
        categoryName: cat ? cat.name : 'Chưa phân loại',
      };
    });
});

function addCategory() {
  const code = newCat.code.trim().toUpperCase();
  const name = newCat.name.trim();
  if (!code || !name) return;
  if (protoState.categories.some((c) => c.code === code)) {
    catFeedback.value = `Mã ngành hàng ${code} đã tồn tại.`;
    return;
  }
  protoState.categories.push({
    id: Date.now(),
    code,
    name,
    skuCount: 0,
  });
  addAuditLog('CATEGORY_CREATE', code, `Thêm ngành hàng mới: ${name}`);
  catFeedback.value = `Đã thêm ngành hàng ${name} (${code}).`;
  newCat.code = '';
  newCat.name = '';
}

function addNewSku() {
  const code = newSku.code.trim();
  const name = newSku.productName.trim();
  if (code.length < 6 || !name) {
    skuErr.value = true;
    skuFeedback.value = 'Nhập mã vạch SKU (tối thiểu 6 ký tự) và tên sản phẩm.';
    return;
  }
  if (protoState.skus.some((s) => s.code === code)) {
    skuErr.value = true;
    skuFeedback.value = `Mã vạch ${code} đã tồn tại trên một biến thể khác.`;
    return;
  }
  const created = {
    id: Date.now(),
    categoryId: Number(newSku.categoryId),
    code,
    productName: name,
    variant: newSku.variant.trim() || 'Quy cách tiêu chuẩn',
    unit: newSku.unit.trim() || 'Cái',
    unitPrice: Number(newSku.unitPrice || 0),
    lastImportPrice: Math.round(Number(newSku.unitPrice || 0) * 0.8),
    vatRate: Number(newSku.vatRate || 8),
    minStockLevel: Number(newSku.minStockLevel || 10),
    active: true,
    avgDailySalesQ1: 5,
  };
  protoState.skus.unshift(created);
  const cat = protoState.categories.find((c) => c.id === created.categoryId);
  if (cat) cat.skuCount += 1;
  addAuditLog('SKU_CREATE', code, `Thêm SKU "${name}" giá bán ${formatVnd(created.unitPrice)}, VAT ${created.vatRate}%`);
  skuErr.value = false;
  skuFeedback.value = `Đã thêm SKU ${code} (${name}) vào danh mục bán hàng.`;
  protoState.lastActionNote = `Tạo SKU ${code}`;
  newSku.code = '';
  newSku.productName = '';
  newSku.variant = '';
}

function savePriceUpdate(sku) {
  const raw = editedPrices[sku.id];
  if (raw === undefined || raw === '') return;
  const nextPrice = Number(raw);
  if (Number.isNaN(nextPrice) || nextPrice <= 0) return;
  const oldPrice = sku.unitPrice;
  sku.unitPrice = nextPrice;
  delete editedPrices[sku.id];
  addAuditLog(
    'PRICE_UPDATE',
    sku.code,
    `Cập nhật giá bán "${sku.productName}" từ ${formatVnd(oldPrice)} sang ${formatVnd(nextPrice)}`
  );
  skuErr.value = false;
  skuFeedback.value = `Đã cập nhật giá bán của ${sku.productName} thành ${formatVnd(nextPrice)} và ghi Audit Log.`;
}

function toggleSkuActive(sku) {
  sku.active = !sku.active;
  addAuditLog('SKU_STATUS', sku.code, `${sku.active ? 'Mở bán lại' : 'Ngừng kinh doanh'} mặt hàng "${sku.productName}"`);
}
</script>

<template>
  <AppShellA
    title="Ngành hàng, Sản phẩm &amp; Biến thể SKU"
    subtitle="Quản lý danh mục ngành hàng, mã vạch Barcode, quy cách đóng gói, thuế suất VAT và ngưỡng tồn kho tối thiểu."
    :remaining-text="remainingText"
    @logout="emit('logout')"
  >
    <div v-if="activeRole === 'STAFF'" class="cat-restricted">
      <h2>Giới hạn quyền truy cập</h2>
      <p>Nhân viên thu ngân chỉ tra cứu và quét mã tại màn hình POS. Chuyển sang vai trò Quản lý hoặc Quản trị viên để chỉnh sửa danh mục SKU.</p>
      <div class="cat-switch-row">
        <button type="button" @click="setActorRole('MANAGER')">Xem dưới quyền Quản lý</button>
        <button type="button" class="cat-primary-btn" @click="setActorRole('ADMIN')">Xem dưới quyền Quản trị viên</button>
      </div>
    </div>

    <div v-else class="cat-layout">
      <!-- Cột trái: Ngành hàng & Form thêm SKU -->
      <section class="cat-left" aria-label="Tạo ngành hàng và thêm SKU mới">
        <h2 class="cat-h2">Thêm biến thể SKU mới</h2>
        <form class="cat-form" @submit.prevent="addNewSku" novalidate>
          <div class="cat-grid-2">
            <div class="cat-field">
              <label for="sk-cat">Ngành hàng</label>
              <select id="sk-cat" v-model="newSku.categoryId">
                <option v-for="c in protoState.categories" :key="c.id" :value="c.id">{{ c.name }}</option>
              </select>
            </div>
            <div class="cat-field">
              <label for="sk-code">Mã vạch (Barcode)</label>
              <input id="sk-code" v-model="newSku.code" placeholder="Ví dụ: 8936012345678" class="cat-tabular" required />
            </div>
          </div>

          <div class="cat-field">
            <label for="sk-name">Tên thương mại sản phẩm</label>
            <input id="sk-name" v-model="newSku.productName" placeholder="Ví dụ: Nước mắm Nam Ngư Phú Quốc" required />
          </div>

          <div class="cat-grid-2">
            <div class="cat-field">
              <label for="sk-var">Quy cách đóng gói</label>
              <input id="sk-var" v-model="newSku.variant" placeholder="Chai 750ml / Lốc 4 hộp" />
            </div>
            <div class="cat-field">
              <label for="sk-unit">Đơn vị tính</label>
              <input id="sk-unit" v-model="newSku.unit" placeholder="Chai / Lốc / Túi" />
            </div>
          </div>

          <div class="cat-grid-3">
            <div class="cat-field">
              <label for="sk-price">Giá bán lẻ (VNĐ)</label>
              <input id="sk-price" v-model.number="newSku.unitPrice" type="number" step="500" class="cat-tabular" />
            </div>
            <div class="cat-field">
              <label for="sk-vat">VAT (%)</label>
              <select id="sk-vat" v-model.number="newSku.vatRate">
                <option :value="0">0%</option>
                <option :value="8">8%</option>
                <option :value="10">10%</option>
              </select>
            </div>
            <div class="cat-field">
              <label for="sk-min">Tồn tối thiểu</label>
              <input id="sk-min" v-model.number="newSku.minStockLevel" type="number" min="1" class="cat-tabular" />
            </div>
          </div>

          <p v-if="skuFeedback" :class="['cat-msg', skuErr ? 'cat-msg-err' : 'cat-msg-ok']">{{ skuFeedback }}</p>

          <button type="submit" class="cat-primary-btn">Lưu biến thể SKU</button>
        </form>

        <div class="cat-divider"></div>

        <h3 class="cat-h3">Danh mục ngành hàng ({{ protoState.categories.length }})</h3>
        <form class="cat-inline-form" @submit.prevent="addCategory">
          <input v-model="newCat.code" placeholder="Mã (VD: BANH-KEO)" />
          <input v-model="newCat.name" placeholder="Tên ngành hàng" />
          <button type="submit">Thêm</button>
        </form>
        <p v-if="catFeedback" class="cat-small-note">{{ catFeedback }}</p>

        <ul class="cat-list">
          <li v-for="c in protoState.categories" :key="c.id">
            <span><strong>{{ c.code }}</strong> - {{ c.name }}</span>
            <span class="cat-tabular">{{ c.skuCount }} SKU</span>
          </li>
        </ul>
      </section>

      <!-- Cột phải: Bảng SKU hiện hành & Đổi giá có ghi Audit Log -->
      <section class="cat-right" aria-label="Bảng biến thể SKU">
        <div class="cat-filter-bar">
          <select v-model="filterCat" aria-label="Lọc ngành hàng">
            <option value="ALL">Tất cả ngành hàng</option>
            <option v-for="c in protoState.categories" :key="c.id" :value="String(c.id)">{{ c.name }}</option>
          </select>
          <input v-model="searchSku" type="text" placeholder="Tìm theo mã vạch hoặc tên mặt hàng..." />
        </div>

        <div class="cat-table-wrap">
          <table class="cat-table">
            <thead>
              <tr>
                <th>Mã vạch &amp; Mặt hàng</th>
                <th>Ngành hàng</th>
                <th class="cat-r">VAT</th>
                <th class="cat-r">Tồn tối thiểu</th>
                <th class="cat-r">Giá bán hiện tại</th>
                <th>Điều chỉnh giá nhanh</th>
                <th class="cat-c">Trạng thái</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="sku in filteredSkus" :key="sku.id">
                <td>
                  <strong class="cat-prod">{{ sku.productName }}</strong>
                  <span class="cat-meta cat-tabular">{{ sku.code }} | {{ sku.variant }} ({{ sku.unit }})</span>
                </td>
                <td>{{ sku.categoryName }}</td>
                <td class="cat-r cat-tabular">{{ sku.vatRate }}%</td>
                <td class="cat-r cat-tabular">{{ sku.minStockLevel }}</td>
                <td class="cat-r cat-tabular"><strong>{{ formatVnd(sku.unitPrice) }}</strong></td>
                <td>
                  <div class="cat-price-edit">
                    <input
                      v-model="editedPrices[sku.id]"
                      type="number"
                      step="500"
                      :placeholder="String(sku.unitPrice)"
                      class="cat-tabular"
                    />
                    <button type="button" @click="savePriceUpdate(sku)">Lưu</button>
                  </div>
                </td>
                <td class="cat-c">
                  <button
                    type="button"
                    :class="['cat-status-btn', sku.active ? 'cat-on' : 'cat-off']"
                    @click="toggleSkuActive(sku)"
                  >
                    {{ sku.active ? 'Đang bán' : 'Ngừng bán' }}
                  </button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </div>
  </AppShellA>
</template>

<style scoped>
.cat-tabular { font-variant-numeric: tabular-nums; }
.cat-restricted { max-width: 520px; padding: 20px 0; }
.cat-restricted h2 { margin: 0; font-size: 20px; }
.cat-restricted p { margin: 8px 0 16px; font-size: 14px; color: #475569; line-height: 1.55; }
.cat-switch-row { display: flex; gap: 10px; }
.cat-switch-row button {
  height: 40px;
  padding: 0 14px;
  border: 1px solid #cbd5e1;
  border-radius: 7px;
  background: #ffffff;
  color: #01183f;
  font-size: 13px;
  font-weight: 600;
}
.cat-layout {
  display: grid;
  grid-template-columns: minmax(0, 0.95fr) minmax(0, 1.55fr);
  gap: 28px;
  align-items: start;
}
.cat-left, .cat-right { min-width: 0; }
.cat-h2 { margin: 0 0 14px; font-size: 17px; color: #01183f; }
.cat-h3 { margin: 0 0 10px; font-size: 15px; color: #01183f; }
.cat-form { display: flex; flex-direction: column; gap: 12px; }
.cat-grid-2 { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 10px; }
.cat-grid-3 { display: grid; grid-template-columns: minmax(0, 1.2fr) minmax(0, 0.8fr) minmax(0, 0.9fr); gap: 10px; }
.cat-field label { display: block; font-size: 12px; font-weight: 600; color: #01183f; margin-bottom: 5px; }
.cat-field input,
.cat-field select {
  width: 100%;
  min-width: 0;
  height: 40px;
  padding: 0 11px;
  border: 1px solid #cbd5e1;
  border-radius: 7px;
  background: #ffffff !important;
  color: #01183f !important;
  font-size: 13px;
}
.cat-primary-btn {
  height: 42px;
  padding: 0 16px;
  border: 0 !important;
  border-radius: 7px;
  background: #0059fd !important;
  color: #ffffff !important;
  font-size: 13px;
  font-weight: 600;
}
.cat-primary-btn:hover { background: #0047cc !important; }
.cat-msg { margin: 0; padding: 9px 12px; border-radius: 7px; font-size: 12px; }
.cat-msg-ok { background: #eff6ff; border: 1px solid #bfdbfe; color: #1e3a8a; }
.cat-msg-err { background: #fef2f2; border: 1px solid #fecaca; color: #991b1b; }
.cat-divider { margin: 22px 0; border-top: 1px solid #e2e8f0; }
.cat-inline-form { display: grid; grid-template-columns: minmax(0, 0.85fr) minmax(0, 1.15fr) auto; gap: 6px; }
.cat-inline-form input {
  width: 100%;
  min-width: 0;
  height: 38px;
  padding: 0 10px;
  border: 1px solid #cbd5e1;
  border-radius: 6px;
  background: #ffffff !important;
  color: #01183f !important;
  font-size: 12px;
}
.cat-inline-form button {
  height: 38px;
  padding: 0 12px;
  border: 1px solid #0059fd;
  border-radius: 6px;
  background: #eff6ff;
  color: #0059fd;
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
}
.cat-small-note { margin: 6px 0 0; font-size: 12px; color: #0059fd; }
.cat-list {
  list-style: none;
  padding: 0;
  margin: 12px 0 0;
  border-top: 1px solid #e2e8f0;
}
.cat-list li {
  display: flex;
  justify-content: space-between;
  padding: 8px 0;
  border-bottom: 1px solid #f1f5f9;
  font-size: 12px;
}

.cat-right { border-left: 1px solid #e2e8f0; padding-left: 24px; }
.cat-filter-bar { display: flex; flex-wrap: wrap; gap: 10px; margin-bottom: 14px; }
.cat-filter-bar select,
.cat-filter-bar input {
  height: 40px;
  padding: 0 12px;
  border: 1px solid #cbd5e1;
  border-radius: 7px;
  background: #ffffff !important;
  color: #01183f !important;
  font-size: 13px;
}
.cat-filter-bar input { flex: 1; min-width: 220px; }
.cat-table-wrap { border: 1px solid #e2e8f0; border-radius: 8px; overflow-x: auto; }
.cat-table { width: 100%; border-collapse: collapse; font-size: 12px; text-align: left; }
.cat-table th {
  background: #f8fafc;
  color: #091e3a;
  font-weight: 600;
  padding: 10px 12px;
  border-bottom: 1px solid #e2e8f0;
}
.cat-table td { padding: 10px 12px; border-bottom: 1px solid #f1f5f9; vertical-align: middle; }
.cat-table tbody tr:last-child td { border-bottom: 0; }
.cat-prod { display: block; font-size: 13px; color: #01183f; }
.cat-meta { display: block; color: #64748b; margin-top: 2px; }
.cat-r { text-align: right; }
.cat-c { text-align: center; }
.cat-price-edit { display: flex; gap: 5px; }
.cat-price-edit input {
  width: 92px;
  height: 32px;
  padding: 0 8px;
  border: 1px solid #cbd5e1;
  border-radius: 5px;
  background: #ffffff !important;
  color: #01183f !important;
  font-size: 12px;
}
.cat-price-edit button {
  height: 32px;
  padding: 0 9px;
  border: 1px solid #cbd5e1;
  border-radius: 5px;
  background: #f8fafc;
  color: #01183f;
  font-size: 12px;
  font-weight: 600;
}
.cat-price-edit button:hover { border-color: #0059fd; color: #0059fd; }
.cat-status-btn {
  padding: 4px 8px;
  border-radius: 5px;
  font-size: 12px;
  font-weight: 600;
  border: 1px solid transparent;
}
.cat-on { background: #eff6ff; color: #0059fd; border-color: #bfdbfe; }
.cat-off { background: #f1f5f9; color: #64748b; border-color: #cbd5e1; }
@media (max-width: 1060px) {
  .cat-layout { grid-template-columns: 1fr; }
  .cat-right { border-left: 0; border-top: 1px solid #e2e8f0; padding-left: 0; padding-top: 22px; }
}
</style>
