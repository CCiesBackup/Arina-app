package de.uni_hamburg.study;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Component
class LiveUpdates {
    private final Set<SseEmitter> clients = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean dirty = new AtomicBoolean();

    SseEmitter connect() {
        var emitter = new SseEmitter(55_000L);
        emitter.onCompletion(() -> clients.remove(emitter));
        emitter.onTimeout(() -> { clients.remove(emitter); emitter.complete(); });
        emitter.onError(error -> clients.remove(emitter));
        clients.add(emitter);
        send(emitter, "update");
        return emitter;
    }

    void changed() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { dirty.set(true); }
            });
        } else {
            dirty.set(true);
        }
    }

    @Scheduled(fixedRate = 1000)
    void flush() {
        if (dirty.getAndSet(false)) clients.forEach(client -> send(client, "update"));
    }

    @Scheduled(fixedRate = 15000)
    void keepAlive() { clients.forEach(client -> send(client, "heartbeat")); }

    private void send(SseEmitter emitter, String event) {
        try { emitter.send(SseEmitter.event().name(event).data("1").reconnectTime(1500)); }
        catch (IOException | IllegalStateException error) { clients.remove(emitter); }
    }
}
