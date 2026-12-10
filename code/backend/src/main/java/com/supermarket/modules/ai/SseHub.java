package com.supermarket.modules.ai;

import com.supermarket.common.ApiException;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Kênh đẩy thông báo thời gian thực (Server-Sent Events) cho Quản lý / Admin khi WatchService + AI
 * vừa đọc xong phiếu giao hàng mới. Xác thực qua vé sseTicket dùng 1 lần, hạn 30 giây (TDD 3.1).
 */
@Component
public class SseHub {
    public static final long TICKET_TTL_SECONDS = 30L;
    private static final long EMITTER_TIMEOUT_MS = Duration.ofMinutes(30).toMillis();
    private static final int MAX_RECENT_EVENTS = 50;

    private record TicketEntry(String accountName, Instant expiresAt) {}
    public record TicketResponse(String ticket, long expiresIn) {}
    public record EventRecord(String event, Object data, Instant createdAt) {}

    private final ConcurrentHashMap<String, TicketEntry> tickets = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<SseEmitter> emitters = new CopyOnWriteArrayList<>();
    private final ConcurrentLinkedDeque<EventRecord> recentEvents = new ConcurrentLinkedDeque<>();

    public TicketResponse issueTicket(String accountName) {
        String ticket = UUID.randomUUID().toString();
        tickets.put(ticket, new TicketEntry(accountName, Instant.now().plusSeconds(TICKET_TTL_SECONDS)));
        return new TicketResponse(ticket, TICKET_TTL_SECONDS);
    }

    public SseEmitter subscribe(String ticket) {
        var unauthorized = new ApiException(HttpStatus.UNAUTHORIZED,
                "Vé kết nối SSE không hợp lệ, đã dùng hoặc đã quá hạn 30 giây.");
        if (ticket == null || ticket.isBlank()) throw unauthorized;
        var entry = tickets.remove(ticket.trim()); // Single-use: xóa ngay khi khớp lần đầu
        if (entry == null || !entry.expiresAt().isAfter(Instant.now())) throw unauthorized;

        var emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        emitters.add(emitter);
        emitter.onCompletion(() -> emitters.remove(emitter));
        emitter.onTimeout(() -> emitters.remove(emitter));
        emitter.onError(ex -> emitters.remove(emitter));
        try {
            emitter.send(SseEmitter.event()
                    .name("CONNECTED")
                    .data(Map.of("accountName", entry.accountName(), "connectedAt", Instant.now().toString())));
        } catch (IOException e) {
            emitters.remove(emitter);
        }
        return emitter;
    }

    public void broadcast(String eventName, Object payload) {
        var record = new EventRecord(eventName, payload, Instant.now());
        recentEvents.addFirst(record);
        while (recentEvents.size() > MAX_RECENT_EVENTS) {
            recentEvents.pollLast();
        }
        for (var emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name(eventName).data(payload));
            } catch (Exception e) {
                emitters.remove(emitter);
            }
        }
    }

    public List<EventRecord> recentEvents() {
        return List.copyOf(recentEvents);
    }

    public void clearRecentEvents() {
        recentEvents.clear();
    }

    @Scheduled(fixedDelay = 60_000)
    public void cleanExpiredTickets() {
        var now = Instant.now();
        tickets.entrySet().removeIf(e -> !e.getValue().expiresAt().isAfter(now));
    }
}
