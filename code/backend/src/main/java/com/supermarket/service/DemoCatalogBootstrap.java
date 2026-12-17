package com.supermarket.service;

import com.supermarket.domain.*;
import com.supermarket.repository.*;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Khởi tạo dữ liệu mẫu chuỗi siêu thị Market Chain (kho tổng + cửa hàng bán lẻ, danh mục,
 * nhà cung cấp, mặt hàng kèm VAT, hội viên và hoá đơn lịch sử) khi chạy trên PostgreSQL trống.
 */
@Component @Order(2)
public class DemoCatalogBootstrap implements ApplicationRunner {
    private final CategoryRepository categories;
    private final SupplierRepository suppliers;
    private final ProductRepository products;
    private final SkuRepository skus;
    private final WarehouseRepository warehouses;
    private final InventoryRepository inventory;
    private final CustomerRepository customers;
    private final EmployeeRepository employees;
    private final InvoiceRepository invoices;
    private final InvoiceLineRepository lines;
    private final PaymentRepository payments;
    private final Environment env;

    public DemoCatalogBootstrap(CategoryRepository categories, SupplierRepository suppliers, ProductRepository products,
                                SkuRepository skus, WarehouseRepository warehouses, InventoryRepository inventory,
                                CustomerRepository customers, EmployeeRepository employees, InvoiceRepository invoices,
                                InvoiceLineRepository lines, PaymentRepository payments, Environment env) {
        this.categories = categories; this.suppliers = suppliers; this.products = products; this.skus = skus;
        this.warehouses = warehouses; this.inventory = inventory; this.customers = customers;
        this.employees = employees; this.invoices = invoices; this.lines = lines;
        this.payments = payments; this.env = env;
    }

    @Override @Transactional
    public void run(ApplicationArguments args) {
        String url = env.getProperty("spring.datasource.url", "");
        if (url.startsWith("jdbc:h2:mem:")) return;

        var retailQ1 = warehouses.findFirstByTypeOrderByIdAsc(Warehouse.Type.RETAIL)
                .or(warehouses::findFirstByOrderByIdAsc)
                .orElseGet(() -> saveWarehouse("MAIN", "Cửa hàng Market Chain Quận 1", Warehouse.Type.RETAIL, 30));
        Warehouse central = warehouses.existsByCode("KHO-TONG") ? null
                : saveWarehouse("KHO-TONG", "Kho Tổng Thủ Đức", Warehouse.Type.CENTRAL, 30);
        if (!warehouses.existsByCode("CH-Q7")) {
            saveWarehouse("CH-Q7", "Cửa hàng Market Chain Quận 7", Warehouse.Type.RETAIL, 30);
        }

        if (customers.count() == 0) {
            saveCustomer("Phạm Thị Mai", "0903128456", 45);
            saveCustomer("Ngô Bích Ngọc", "0987654321", 120);
        }

        if (products.count() == 0) {
            var catBeverage = saveCategory("Đồ uống & Sữa");
            var catFood = saveCategory("Thực phẩm khô & Gia vị");
            var catSnack = saveCategory("Bánh kẹo & Ăn vặt");
            var catHome = saveCategory("Hóa mỹ phẩm & Gia dụng");

            saveSupplier("Công ty CP Sữa Việt Nam (Vinamilk)", "02854155555", "Quận 7, TP.HCM");
            saveSupplier("Công ty CP Hàng tiêu dùng Masan", "02862563862", "Quận 1, TP.HCM");
            saveSupplier("Công ty TNHH Nước Giải Khát Suntory PepsiCo", "02838219437", "Quận 1, TP.HCM");

            saveItem(retailQ1, central, catBeverage, "Sữa tươi tiệt trùng Vinamilk 100%", "8934673100113", "Lốc 4 hộp 180ml", "lốc", 32000, 8, 48, 15);
            saveItem(retailQ1, central, catBeverage, "Nước ngọt Coca-Cola", "8935049501503", "Lon 320ml", "lon", 10500, 10, 120, 24);
            saveItem(retailQ1, central, catBeverage, "Nước khoáng LaVie", "8935001711049", "Chai 500ml", "chai", 6000, 8, 90, 24);
            saveItem(retailQ1, central, catBeverage, "Trà Ô Long Tea+ Plus", "8934588233074", "Chai 450ml", "chai", 11000, 10, 8, 20);
            saveItem(retailQ1, central, catFood, "Mì Hảo Hảo tôm chua cay", "8934563138165", "Gói 75g", "gói", 4500, 8, 200, 50);
            saveItem(retailQ1, central, catFood, "Dầu ăn thực vật Neptune Light", "8934707022183", "Chai 1 lít", "chai", 56000, 8, 25, 10);
            saveItem(retailQ1, central, catFood, "Nước mắm Nam Ngư Đệ Nhị", "8936017362052", "Chai 900ml", "chai", 42000, 8, 6, 12);
            saveItem(retailQ1, central, catFood, "Gạo ST25 Ông Cua", "8938505071015", "Túi 5kg", "túi", 175000, 8, 18, 8);
            saveItem(retailQ1, central, catSnack, "Bánh quy Oreo Vani", "8934680021111", "Gói 119.6g", "gói", 17500, 8, 35, 12);
            saveItem(retailQ1, central, catSnack, "Snack khoai tây Lay's Classic", "8936079121415", "Gói 52g", "gói", 12000, 8, 5, 15);
            saveItem(retailQ1, central, catHome, "Nước rửa chén Sunlight Chanh", "8934868133056", "Túi 750g", "túi", 28000, 10, 30, 10);
            saveItem(retailQ1, central, catHome, "Khăn giấy lụa Pulppy", "8935012501110", "Hộp 180 tờ", "hộp", 22000, 10, 7, 12);
        }

        var emp = employees.findAll().stream().findFirst().orElse(null);
        var allSkus = skus.findAllByOrderByIdAsc();
        if (emp != null && invoices.count() < 6 && allSkus.size() >= 12) {
            seedPaidInvoice(retailQ1, emp, Duration.ofDays(20), Payment.Method.CASH, new Sku[]{allSkus.get(0), allSkus.get(4), allSkus.get(8)}, new int[]{3, 20, 4});
            seedPaidInvoice(retailQ1, emp, Duration.ofDays(13), Payment.Method.TRANSFER, new Sku[]{allSkus.get(1), allSkus.get(4), allSkus.get(9)}, new int[]{12, 30, 6});
            seedPaidInvoice(retailQ1, emp, Duration.ofDays(8), Payment.Method.CASH, new Sku[]{allSkus.get(0), allSkus.get(3), allSkus.get(6), allSkus.get(10)}, new int[]{5, 10, 4, 3});
            seedPaidInvoice(retailQ1, emp, Duration.ofDays(4), Payment.Method.TRANSFER, new Sku[]{allSkus.get(1), allSkus.get(4), allSkus.get(9), allSkus.get(11)}, new int[]{18, 40, 8, 5});
            seedPaidInvoice(retailQ1, emp, Duration.ofDays(2), Payment.Method.CASH, new Sku[]{allSkus.get(2), allSkus.get(5), allSkus.get(7)}, new int[]{24, 3, 2});
            seedPaidInvoice(retailQ1, emp, Duration.ofHours(2), Payment.Method.TRANSFER, new Sku[]{allSkus.get(0), allSkus.get(3), allSkus.get(4), allSkus.get(8)}, new int[]{4, 8, 25, 5});
        }
    }

    private Warehouse saveWarehouse(String code, String name, Warehouse.Type type, int idleMinutes) {
        var w = new Warehouse(); w.code = code; w.name = name; w.type = type; w.idleLockMinutes = idleMinutes;
        return warehouses.save(w);
    }
    private void saveCustomer(String fullName, String phone, int points) {
        var c = new Customer(); c.fullName = fullName; c.phone = phone; c.points = points;
        customers.save(c);
    }
    private Category saveCategory(String name) {
        var c = new Category(); c.name = name; return categories.save(c);
    }
    private void saveSupplier(String name, String phone, String address) {
        var s = new Supplier(); s.name = name; s.phone = phone; s.address = address; suppliers.save(s);
    }
    private Sku saveItem(Warehouse wh, Warehouse central, Category cat, String name, String code, String variant,
                         String unit, long price, int vatRate, int qty, int minQty) {
        var p = new Product(); p.name = name; p.category = cat; p.active = true; products.save(p);
        var s = new Sku(); s.product = p; s.code = code; s.variant = variant; s.unit = unit;
        s.unitPrice = BigDecimal.valueOf(price); s.vatRate = vatRate; skus.save(s);
        var inv = new Inventory(); inv.warehouse = wh; inv.sku = s; inv.quantity = qty; inv.minQuantity = minQty;
        inventory.save(inv);
        if (central != null) {
            var centralInv = new Inventory();
            centralInv.warehouse = central; centralInv.sku = s; centralInv.quantity = qty * 3; centralInv.minQuantity = minQty * 2;
            inventory.save(centralInv);
        }
        return s;
    }
    private void seedPaidInvoice(Warehouse wh, Employee emp, Duration ago, Payment.Method method, Sku[] items, int[] qtys) {
        var t = Instant.now().minus(ago);
        var inv = new Invoice(); inv.warehouse = wh; inv.employee = emp; inv.createdAt = t; inv.paidAt = t; inv.status = Invoice.Status.PAID;
        invoices.save(inv);
        var total = BigDecimal.ZERO;
        for (int i = 0; i < items.length; i++) {
            var l = new InvoiceLine(); l.invoice = inv; l.sku = items[i]; l.quantity = qtys[i];
            l.unitPrice = items[i].unitPrice; l.vatRate = items[i].vatRate;
            lines.save(l);
            total = total.add(l.unitPrice.multiply(BigDecimal.valueOf(qtys[i])));
        }
        inv.subtotal = total;
        inv.total = total;
        var pay = new Payment(); pay.invoice = inv; pay.method = method; pay.amount = total; pay.received = total;
        pay.createdAt = t; payments.save(pay);
    }
}
