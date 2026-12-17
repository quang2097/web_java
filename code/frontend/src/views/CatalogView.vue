<script setup>
import { computed, onMounted, reactive, ref } from 'vue';
import { apiFetch, formatVnd } from '../api/http';

const activeTab = ref('products'); // 'products' | 'categories' | 'suppliers'
const categories = ref([]);
const products = ref([]);
const suppliers = ref([]);
const filterQ = ref('');
const busy = ref(false);
const notice = ref('');
const isError = ref(false);

// Form thêm mặt hàng & SKU đầu tiên
const newProd = reactive({
  name: '',
  categoryId: null,
  code: '',
  variant: '',
  unit: 'cái',
  unitPrice: 35000,
  vatRate: 8,
});

// Form thêm biến thể SKU cho sản phẩm đã có
const extraSkuProductId = ref(null);
const extraSku = reactive({
  code: '',
  variant: '',
  unit: 'lốc',
  unitPrice: 30000,
  vatRate: 8,
});

// Chỉnh giá / VAT trực tiếp trên từng dòng SKU (ghi PRICE_UPDATE vào Audit Log)
const skuEdits = reactive({});

// Danh mục & Nhà cung cấp
const catForm = reactive({ id: null, name: '' });
const supForm = reactive({ id: null, name: '', phone: '', address: '' });

const filteredProducts = computed(() => {
  const q = filterQ.value.trim().toLowerCase();
  if (!q) return products.value;
  return products.value.filter(
    (p) =>
      p.name.toLowerCase().includes(q) ||
      (p.categoryName || '').toLowerCase().includes(q) ||
      (p.skus || []).some((s) => s.code.toLowerCase().includes(q) || (s.variant || '').toLowerCase().includes(q))
  );
});

onMounted(loadAll);

function setNotice(msg, err = false) {
  notice.value = msg;
  isError.value = err;
}

async function loadAll() {
  try {
    const [cats, prods, sups] = await Promise.all([
      apiFetch('/api/pos/categories'),
      apiFetch('/api/management/products'),
      apiFetch('/api/management/suppliers'),
    ]);
    categories.value = Array.isArray(cats) ? cats : [];
    products.value = Array.isArray(prods) ? prods : [];
    suppliers.value = Array.isArray(sups) ? sups : [];
    for (const p of products.value) {
      for (const s of p.skus || []) {
        skuEdits[s.id] = {
          code: s.code,
          variant: s.variant || '',
          unit: s.unit || 'cái',
          unitPrice: Number(s.unitPrice),
          vatRate: Number(s.vatRate ?? 0),
        };
      }
    }
  } catch (err) {
    setNotice(err.message, true);
  }
}

async function createProduct() {
  if (busy.value) return;
  busy.value = true;
  try {
    await apiFetch('/api/management/products', {
      method: 'POST',
      body: {
        name: newProd.name.trim(),
        categoryId: newProd.categoryId || null,
        active: true,
        skus: [
          {
            code: newProd.code.trim(),
            variant: newProd.variant.trim(),
            unit: newProd.unit.trim() || 'cái',
            unitPrice: Number(newProd.unitPrice || 0),
            vatRate: Number(newProd.vatRate ?? 8),
          },
        ],
      },
    });
    newProd.name = '';
    newProd.code = '';
    newProd.variant = '';
    await loadAll();
    setNotice('Đã tạo sản phẩm và mã SKU mới.');
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

async function toggleProductActive(prod) {
  if (busy.value) return;
  busy.value = true;
  try {
    await apiFetch(`/api/management/products/${prod.id}`, {
      method: 'PUT',
      body: {
        name: prod.name,
        description: prod.description,
        categoryId: prod.categoryId,
        imageUrl: prod.imageUrl,
        active: !prod.active,
      },
    });
    await loadAll();
    setNotice(`Đã chuyển trạng thái "${prod.name}".`);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

async function saveSkuEdit(sku) {
  if (busy.value) return;
  const edit = skuEdits[sku.id];
  if (!edit) return;
  busy.value = true;
  try {
    await apiFetch(`/api/management/skus/${sku.id}`, {
      method: 'PUT',
      body: {
        code: edit.code.trim(),
        variant: edit.variant.trim(),
        unit: edit.unit.trim() || 'cái',
        unitPrice: Number(edit.unitPrice || 0),
        vatRate: Number(edit.vatRate ?? 0),
      },
    });
    await loadAll();
    setNotice(`Đã cập nhật SKU ${edit.code} (${formatVnd(edit.unitPrice)}, VAT ${edit.vatRate}%).`);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

async function addVariantSku() {
  if (busy.value || !extraSkuProductId.value) return;
  busy.value = true;
  try {
    await apiFetch(`/api/management/products/${extraSkuProductId.value}/skus`, {
      method: 'POST',
      body: {
        code: extraSku.code.trim(),
        variant: extraSku.variant.trim(),
        unit: extraSku.unit.trim() || 'lốc',
        unitPrice: Number(extraSku.unitPrice || 0),
        vatRate: Number(extraSku.vatRate ?? 8),
      },
    });
    extraSku.code = '';
    extraSku.variant = '';
    extraSkuProductId.value = null;
    await loadAll();
    setNotice('Đã thêm biến thể quy cách mới cho sản phẩm.');
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

async function saveCategory() {
  if (busy.value) return;
  busy.value = true;
  try {
    if (catForm.id) {
      await apiFetch(`/api/management/categories/${catForm.id}`, {
        method: 'PUT',
        body: { name: catForm.name.trim() },
      });
    } else {
      await apiFetch('/api/management/categories', {
        method: 'POST',
        body: { name: catForm.name.trim() },
      });
    }
    catForm.id = null;
    catForm.name = '';
    await loadAll();
    setNotice('Đã lưu ngành hàng.');
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

async function removeCategory(cat) {
  if (busy.value) return;
  busy.value = true;
  try {
    await apiFetch(`/api/management/categories/${cat.id}`, { method: 'DELETE' });
    await loadAll();
    setNotice(`Đã xóa ngành hàng "${cat.name}".`);
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}

async function saveSupplier() {
  if (busy.value) return;
  busy.value = true;
  try {
    const body = {
      name: supForm.name.trim(),
      phone: supForm.phone.trim(),
      address: supForm.address.trim(),
    };
    if (supForm.id) {
      await apiFetch(`/api/management/suppliers/${supForm.id}`, { method: 'PUT', body });
    } else {
      await apiFetch('/api/management/suppliers', { method: 'POST', body });
    }
    supForm.id = null;
    supForm.name = '';
    supForm.phone = '';
    supForm.address = '';
    await loadAll();
    setNotice('Đã lưu thông tin nhà cung cấp.');
  } catch (err) {
    setNotice(err.message, true);
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <div class="cat-root">
    <div class="cat-toolbar">
      <div class="mc-tabs">
        <button
          type="button"
          :class="['mc-tab', { 'mc-tab-active': activeTab === 'products' }]"
          @click="activeTab = 'products'"
        >
          Sản phẩm &amp; Biến thể SKU ({{ products.length }})
        </button>
        <button
          type="button"
          :class="['mc-tab', { 'mc-tab-active': activeTab === 'categories' }]"
          @click="activeTab = 'categories'"
        >
          Ngành hàng ({{ categories.length }})
        </button>
        <button
          type="button"
          :class="['mc-tab', { 'mc-tab-active': activeTab === 'suppliers' }]"
          @click="activeTab = 'suppliers'"
        >
          Nhà cung cấp ({{ suppliers.length }})
        </button>
      </div>
    </div>

    <div v-if="notice" :class="['mc-alert', isError ? 'mc-alert-error' : 'mc-alert-success']">
      {{ notice }}
    </div>

    <!-- Tab 1: Sản phẩm & Biến thể SKU -->
    <template v-if="activeTab === 'products'">
      <section class="mc-panel">
        <div class="mc-panel-head">
          <div>
            <h2>Khai báo sản phẩm &amp; mã vạch SKU mới</h2>
            <p>Mã SKU gồm 3 đến 64 ký tự chữ không dấu, số, dấu gạch ngang hoặc gạch dưới.</p>
          </div>
        </div>

        <form class="cat-create-grid" @submit.prevent="createProduct">
          <div class="mc-field">
            <label for="np-name">Tên sản phẩm</label>
            <input id="np-name" v-model="newProd.name" type="text" placeholder="Ví dụ: Sữa tươi Vinamilk 100%" required />
          </div>
          <div class="mc-field">
            <label for="np-cat">Ngành hàng</label>
            <select id="np-cat" v-model="newProd.categoryId">
              <option :value="null">-- Chọn ngành hàng --</option>
              <option v-for="c in categories" :key="c.id" :value="c.id">{{ c.name }}</option>
            </select>
          </div>
          <div class="mc-field">
            <label for="np-code">Mã vạch / SKU</label>
            <input
              id="np-code"
              v-model="newProd.code"
              type="text"
              pattern="[A-Za-z0-9_\-]{3,64}"
              placeholder="8934673100113"
              class="mc-tabular"
              required
            />
          </div>
          <div class="mc-field">
            <label for="np-var">Quy cách</label>
            <input id="np-var" v-model="newProd.variant" type="text" placeholder="Lốc 4 hộp x 180ml" />
          </div>
          <div class="mc-field">
            <label for="np-unit">Đơn vị</label>
            <input id="np-unit" v-model="newProd.unit" type="text" placeholder="lốc, hộp, chai" required />
          </div>
          <div class="mc-field">
            <label for="np-price">Giá bán lẻ (VNĐ)</label>
            <input
              id="np-price"
              v-model.number="newProd.unitPrice"
              type="number"
              min="0"
              step="500"
              class="mc-tabular"
              required
            />
          </div>
          <div class="mc-field">
            <label for="np-vat">Thuế GTGT</label>
            <select id="np-vat" v-model.number="newProd.vatRate" class="mc-tabular">
              <option :value="0">0%</option>
              <option :value="8">8%</option>
              <option :value="10">10%</option>
            </select>
          </div>
          <div class="mc-field" style="justify-content: flex-end">
            <button type="submit" class="mc-btn mc-btn-primary" :disabled="busy">
              Lưu sản phẩm
            </button>
          </div>
        </form>
      </section>

      <!-- Thêm biến thể quy cách cho sản phẩm đang chọn -->
      <section v-if="extraSkuProductId" class="mc-panel">
        <div class="mc-panel-head">
          <h2>Thêm quy cách đóng gói mới cho sản phẩm #{{ extraSkuProductId }}</h2>
          <button type="button" class="mc-btn mc-btn-sm" @click="extraSkuProductId = null">Đóng</button>
        </div>
        <form class="mc-form-row" @submit.prevent="addVariantSku">
          <div class="mc-field">
            <label>Mã vạch SKU mới</label>
            <input v-model="extraSku.code" type="text" pattern="[A-Za-z0-9_\-]{3,64}" class="mc-tabular" required />
          </div>
          <div class="mc-field">
            <label>Quy cách</label>
            <input v-model="extraSku.variant" type="text" placeholder="Thùng 12 lốc" required />
          </div>
          <div class="mc-field">
            <label>Đơn vị</label>
            <input v-model="extraSku.unit" type="text" required />
          </div>
          <div class="mc-field">
            <label>Giá bán (VNĐ)</label>
            <input v-model.number="extraSku.unitPrice" type="number" min="0" step="500" class="mc-tabular" required />
          </div>
          <div class="mc-field">
            <label>VAT</label>
            <select v-model.number="extraSku.vatRate" class="mc-tabular">
              <option :value="0">0%</option>
              <option :value="8">8%</option>
              <option :value="10">10%</option>
            </select>
          </div>
          <button type="submit" class="mc-btn mc-btn-primary" :disabled="busy">Thêm SKU</button>
        </form>
      </section>

      <section class="mc-panel">
        <div class="mc-panel-head">
          <div>
            <h2>Bảng giá &amp; Thuế suất toàn chuỗi</h2>
            <p>Mọi thao tác điều chỉnh đơn giá bán đều tự động ghi nhận vào sổ Audit Log.</p>
          </div>
          <input
            v-model="filterQ"
            type="search"
            placeholder="Lọc theo tên hàng, mã vạch hoặc ngành hàng..."
            style="width: min(320px, 100%)"
          />
        </div>

        <div tabindex="0" role="region" aria-label="Bảng sản phẩm và SKU" class="mc-table-wrap">
          <table class="mc-table">
            <thead>
              <tr>
                <th>Sản phẩm / Ngành hàng</th>
                <th>Mã SKU</th>
                <th>Quy cách &amp; ĐVT</th>
                <th class="mc-text-right">Giá bán lẻ (VNĐ)</th>
                <th>VAT</th>
                <th class="mc-text-right">Tổng tồn</th>
                <th>Trạng thái</th>
                <th class="mc-text-right">Thao tác</th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="filteredProducts.length === 0">
                <td colspan="8" class="mc-empty">Chưa có sản phẩm nào khớp bộ lọc.</td>
              </tr>
              <template v-for="p in filteredProducts" :key="p.id">
                <tr v-for="(s, idx) in p.skus" :key="s.id">
                  <td>
                    <strong>{{ p.name }}</strong>
                    <div style="font-size: 12px; color: var(--mc-subtle)">
                      {{ p.categoryName || 'Chưa phân nhóm' }}
                    </div>
                  </td>
                  <td class="mc-tabular"><strong>{{ s.code }}</strong></td>
                  <td>
                    <input
                      v-if="skuEdits[s.id]"
                      v-model="skuEdits[s.id].variant"
                      type="text"
                      style="width: 135px; min-height: 32px; padding: 4px 8px"
                    />
                    <span style="margin-left: 6px; color: var(--mc-subtle)">({{ s.unit }})</span>
                  </td>
                  <td class="mc-text-right">
                    <input
                      v-if="skuEdits[s.id]"
                      v-model.number="skuEdits[s.id].unitPrice"
                      type="number"
                      min="0"
                      step="500"
                      class="mc-tabular mc-text-right"
                      style="width: 118px; min-height: 32px; padding: 4px 8px"
                    />
                  </td>
                  <td>
                    <select
                      v-if="skuEdits[s.id]"
                      v-model.number="skuEdits[s.id].vatRate"
                      class="mc-tabular"
                      style="min-height: 32px; padding: 4px 8px"
                    >
                      <option :value="0">0%</option>
                      <option :value="8">8%</option>
                      <option :value="10">10%</option>
                    </select>
                  </td>
                  <td class="mc-text-right mc-tabular">{{ s.stock }}</td>
                  <td>
                    <span :class="['mc-badge', p.active ? 'mc-badge-green' : 'mc-badge-red']">
                      {{ p.active ? 'Đang bán' : 'Ngừng bán' }}
                    </span>
                  </td>
                  <td class="mc-text-right">
                    <div style="display: inline-flex; gap: 6px; flex-wrap: wrap; justify-content: flex-end">
                      <button
                        type="button"
                        class="mc-btn mc-btn-primary mc-btn-sm"
                        :disabled="busy"
                        @click="saveSkuEdit(s)"
                      >
                        Lưu giá
                      </button>
                      <button
                        v-if="idx === 0"
                        type="button"
                        class="mc-btn mc-btn-sm"
                        @click="extraSkuProductId = p.id"
                      >
                        + SKU
                      </button>
                      <button
                        v-if="idx === 0"
                        type="button"
                        class="mc-btn mc-btn-sm"
                        :disabled="busy"
                        @click="toggleProductActive(p)"
                      >
                        {{ p.active ? 'Ngừng' : 'Mở bán' }}
                      </button>
                    </div>
                  </td>
                </tr>
              </template>
            </tbody>
          </table>
        </div>
      </section>
    </template>

    <!-- Tab 2: Ngành hàng -->
    <section v-else-if="activeTab === 'categories'" class="mc-panel">
      <div class="mc-panel-head">
        <div>
          <h2>Quản lý nhóm ngành hàng</h2>
          <p>Phân loại sản phẩm trên kệ thu ngân và báo cáo doanh thu.</p>
        </div>
      </div>

      <form class="mc-form-row" style="margin-bottom: 16px" @submit.prevent="saveCategory">
        <div class="mc-field">
          <label for="cat-name">{{ catForm.id ? 'Đổi tên ngành hàng' : 'Tên ngành hàng mới' }}</label>
          <input id="cat-name" v-model="catForm.name" type="text" placeholder="Ví dụ: Sữa & Chế phẩm sữa" required />
        </div>
        <div style="display: flex; gap: 8px">
          <button type="submit" class="mc-btn mc-btn-primary" :disabled="busy">
            {{ catForm.id ? 'Cập nhật' : 'Thêm ngành hàng' }}
          </button>
          <button
            v-if="catForm.id"
            type="button"
            class="mc-btn"
            @click="catForm.id = null; catForm.name = ''"
          >
            Hủy sửa
          </button>
        </div>
      </form>

      <div tabindex="0" role="region" aria-label="Danh sách ngành hàng" class="mc-table-wrap">
        <table class="mc-table">
          <thead>
            <tr>
              <th>ID</th>
              <th>Tên ngành hàng</th>
              <th class="mc-text-right">Thao tác</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="c in categories" :key="c.id">
              <td class="mc-tabular">#{{ c.id }}</td>
              <td><strong>{{ c.name }}</strong></td>
              <td class="mc-text-right">
                <div style="display: inline-flex; gap: 6px">
                  <button
                    type="button"
                    class="mc-btn mc-btn-sm"
                    @click="catForm.id = c.id; catForm.name = c.name"
                  >
                    Đổi tên
                  </button>
                  <button
                    type="button"
                    class="mc-btn mc-btn-danger mc-btn-sm"
                    :disabled="busy"
                    @click="removeCategory(c)"
                  >
                    Xóa
                  </button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <!-- Tab 3: Nhà cung cấp -->
    <section v-else class="mc-panel">
      <div class="mc-panel-head">
        <div>
          <h2>Danh bạ Nhà cung cấp</h2>
          <p>Dùng để khớp tự động tên nhà cung cấp khi AI đọc ảnh phiếu giao hàng.</p>
        </div>
      </div>

      <form class="mc-form-row" style="margin-bottom: 16px" @submit.prevent="saveSupplier">
        <div class="mc-field">
          <label>Tên công ty / Nhà cung cấp</label>
          <input v-model="supForm.name" type="text" placeholder="Công ty CP Sữa Việt Nam Vinamilk" required />
        </div>
        <div class="mc-field">
          <label>Số điện thoại</label>
          <input v-model="supForm.phone" type="tel" placeholder="02854155555" class="mc-tabular" />
        </div>
        <div class="mc-field">
          <label>Địa chỉ</label>
          <input v-model="supForm.address" type="text" placeholder="Quận 7, TP.HCM" />
        </div>
        <div style="display: flex; gap: 8px">
          <button type="submit" class="mc-btn mc-btn-primary" :disabled="busy">
            {{ supForm.id ? 'Lưu thay đổi' : 'Thêm nhà cung cấp' }}
          </button>
          <button
            v-if="supForm.id"
            type="button"
            class="mc-btn"
            @click="supForm.id = null; supForm.name = ''; supForm.phone = ''; supForm.address = ''"
          >
            Hủy
          </button>
        </div>
      </form>

      <div tabindex="0" role="region" aria-label="Danh sách nhà cung cấp" class="mc-table-wrap">
        <table class="mc-table">
          <thead>
            <tr>
              <th>Nhà cung cấp</th>
              <th>Điện thoại</th>
              <th>Địa chỉ</th>
              <th class="mc-text-right">Thao tác</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="suppliers.length === 0">
              <td colspan="4" class="mc-empty">Chưa có nhà cung cấp nào.</td>
            </tr>
            <tr v-for="s in suppliers" :key="s.id">
              <td><strong>{{ s.name }}</strong></td>
              <td class="mc-tabular">{{ s.phone || '--' }}</td>
              <td>{{ s.address || '--' }}</td>
              <td class="mc-text-right">
                <button
                  type="button"
                  class="mc-btn mc-btn-sm"
                  @click="supForm.id = s.id; supForm.name = s.name; supForm.phone = s.phone || ''; supForm.address = s.address || ''"
                >
                  Sửa
                </button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  </div>
</template>

<style scoped>
.cat-root {
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.cat-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
}
.cat-create-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(165px, 1fr));
  gap: 12px;
}
</style>
