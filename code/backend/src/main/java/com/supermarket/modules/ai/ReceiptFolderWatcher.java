package com.supermarket.modules.ai;

import java.io.IOException;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Giám sát thư mục incoming-receipts/ bằng Java NIO WatchService (Quyết định 4A).
 * Khi máy scan hoặc Quản lý thả ảnh phiếu giao hàng mới vào thư mục, luồng nền đợi kích thước tệp ổn định
 * rồi tự động đưa qua ReceiptIngestionService và bắn sự kiện SSE lên trình duyệt.
 */
@Component
public class ReceiptFolderWatcher implements DisposableBean {
    private static final Logger log = LoggerFactory.getLogger(ReceiptFolderWatcher.class);

    private final ReceiptIngestionService ingestionService;
    private final boolean watcherEnabled;
    private final long stabilizeMs;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile WatchService watchService;
    private volatile Thread watcherThread;

    public ReceiptFolderWatcher(ReceiptIngestionService ingestionService,
                                @Value("${app.ai.watcher-enabled:true}") boolean watcherEnabled,
                                @Value("${app.ai.watcher-stabilize-ms:250}") long stabilizeMs) {
        this.ingestionService = ingestionService;
        this.watcherEnabled = watcherEnabled;
        this.stabilizeMs = Math.max(20L, stabilizeMs);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void startWatching() {
        if (!watcherEnabled || !running.compareAndSet(false, true)) return;
        Path dir = ingestionService.incomingDir();
        try {
            Files.createDirectories(dir);
            watchService = FileSystems.getDefault().newWatchService();
            dir.register(watchService, StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_MODIFY);
        } catch (IOException e) {
            running.set(false);
            log.warn("Không khởi tạo được WatchService cho {}: {}", dir, e.getMessage());
            return;
        }

        watcherThread = new Thread(() -> watchLoop(dir), "receipt-folder-watcher");
        watcherThread.setDaemon(true);
        watcherThread.start();
        log.info("Đang giám sát thư mục phiếu giao hàng không chạm: {}", dir);
    }

    private void watchLoop(Path dir) {
        sweepDirectory(dir);
        while (running.get()) {
            try {
                WatchKey key = watchService.poll(800, TimeUnit.MILLISECONDS);
                if (key != null) {
                    for (WatchEvent<?> event : key.pollEvents()) {
                        if (event.kind() == StandardWatchEventKinds.OVERFLOW) continue;
                        Object ctx = event.context();
                        if (ctx instanceof Path rel) {
                            processIfEligible(dir.resolve(rel));
                        }
                    }
                    key.reset();
                }
                sweepDirectory(dir);
            } catch (InterruptedException | ClosedWatchServiceException e) {
                break;
            } catch (Throwable e) {
                log.warn("Lỗi vòng lặp theo dõi phiếu giao hàng: {}", e.toString());
            }
        }
    }

    /** Quét toàn bộ tệp hợp lệ trong thư mục (bắt cả tệp đã copy sẵn trước khi ứng dụng bật). */
    public void sweepDirectory(Path dir) {
        if (!Files.isDirectory(dir)) return;
        try (var stream = Files.list(dir)) {
            stream.filter(Files::isRegularFile).forEach(this::processIfEligible);
        } catch (IOException ignored) {}
    }

    private void processIfEligible(Path path) {
        if (path == null || !Files.isRegularFile(path)) return;
        String name = path.getFileName().toString();
        if (name.startsWith(".") || name.endsWith(".tmp") || name.endsWith(".part")) return;
        if (!waitUntilStable(path)) return;
        ingestionService.ingestFromIncomingFile(path);
    }

    private boolean waitUntilStable(Path path) {
        try {
            if (!Files.exists(path)) return false;
            long size1 = Files.size(path);
            Thread.sleep(stabilizeMs);
            if (!Files.exists(path)) return false;
            long size2 = Files.size(path);
            if (size1 != size2) {
                Thread.sleep(stabilizeMs);
                if (!Files.exists(path)) return false;
                size2 = Files.size(path);
            }
            return Files.isRegularFile(path);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (IOException e) {
            return false;
        }
    }

    @Override
    public void destroy() {
        running.set(false);
        if (watchService != null) {
            try { watchService.close(); } catch (IOException ignored) {}
        }
        if (watcherThread != null) {
            watcherThread.interrupt();
        }
    }
}
