package com.supermarket.modules.stock;

import com.supermarket.domain.Warehouse;
import com.supermarket.modules.catalog.CatalogViews.WarehouseView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
public class StockController {
    private final StockService service;
    public StockController(StockService service) { this.service = service; }

    public record MinRequest(@Min(0) int minQuantity) {}
    public record WarehouseRequest(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,32}") String code,
                                   @NotBlank @Size(max = 120) String name,
                                   Warehouse.Type type,
                                   Integer idleLockMinutes) {}
    public record WarehousePolicyRequest(@NotNull Warehouse.Type type, @NotNull Integer idleLockMinutes) {}

    /** Cho phép thu ngân chọn cửa hàng bán lẻ khi mở ca POS. */
    @GetMapping("/api/pos/warehouses")
    public List<WarehouseView> retailWarehouses() { return service.listRetailWarehouses(); }

    @GetMapping("/api/management/inventory")
    public List<StockService.InventoryView> inventory(@RequestParam(required = false) Long warehouseId) {
        return service.listInventory(warehouseId);
    }

    @GetMapping("/api/management/inventory/low-stock")
    public List<StockService.InventoryView> lowStock(@RequestParam(required = false) Long warehouseId) {
        return service.lowStock(warehouseId);
    }

    @PutMapping("/api/management/inventory/{id}/min-quantity")
    public ResponseEntity<Void> min(@PathVariable long id, @Valid @RequestBody MinRequest r) {
        service.setMinQuantity(id, r.minQuantity());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/management/warehouses")
    public List<WarehouseView> warehouses() { return service.listWarehouses(); }

    @PostMapping("/api/management/warehouses")
    public WarehouseView createWarehouse(@Valid @RequestBody WarehouseRequest r) {
        return service.createWarehouse(r.code(), r.name(), r.type(), r.idleLockMinutes());
    }

    @PutMapping("/api/admin/warehouses/{id}/policy")
    public WarehouseView updatePolicy(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
                                      @Valid @RequestBody WarehousePolicyRequest r) {
        return service.updatePolicy(jwt.getSubject(), id, r.type(), r.idleLockMinutes());
    }

    @GetMapping("/api/management/imports")
    public List<StockService.ImportView> imports() { return service.recentImports(); }

    @PostMapping("/api/management/imports")
    public StockService.ImportView createImport(@AuthenticationPrincipal Jwt jwt, @RequestBody StockService.ImportInput r) {
        return service.createImport(jwt.getSubject(), r);
    }

    @GetMapping("/api/management/transfers")
    public List<StockService.TransferView> transfers() { return service.recentTransfers(); }

    @PostMapping("/api/management/transfers")
    public StockService.TransferView createTransfer(@AuthenticationPrincipal Jwt jwt, @RequestBody StockService.TransferInput r) {
        return service.createTransfer(jwt.getSubject(), r);
    }
}