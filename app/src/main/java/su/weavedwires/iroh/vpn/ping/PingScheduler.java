package su.weavedwires.iroh.vpn.ping;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

import su.weavedwires.iroh.vpn.model.Connection;
import su.weavedwires.iroh.vpn.repository.SettingsRepository;

public class PingScheduler {
    private static final Executor NEW_THREAD = task -> {
        Thread thread = new Thread(task, "ping");
        thread.setDaemon(true);
        thread.start();
    };

    public interface Listener {
        void onPing(Connection connection, PingResult result);
    }

    private final PingProbe probe;
    private final SettingsRepository settings;
    private final Executor mainExecutor;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    public PingScheduler(PingProbe probe, SettingsRepository settings, Executor mainExecutor) {
        this.probe = probe;
        this.settings = settings;
        this.mainExecutor = mainExecutor;
    }

    public void measureAll(List<Connection> connections, Listener listener) {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        if (connections.isEmpty()) {
            running.set(false);
            return;
        }

        CompletableFuture<Void> work = settings.isPingParallel()
                ? measureParallel(connections, listener)
                : measureSequential(connections, listener);
        work.whenComplete((ignored, error) -> running.set(false));
    }

    public void shutdown() {
        cancelled.set(true);
    }

    private CompletableFuture<Void> measureParallel(List<Connection> connections, Listener listener) {
        CompletableFuture<?>[] tasks = new CompletableFuture<?>[connections.size()];
        for (int index = 0; index < connections.size(); index++) {
            Connection connection = connections.get(index);
            tasks[index] = CompletableFuture
                    .supplyAsync(() -> cancelled.get() ? PingResult.error("cancelled") : probe.measure(connection),
                            NEW_THREAD)
                    .thenAcceptAsync(result -> {
                        if (!cancelled.get()) {
                            listener.onPing(connection, result);
                        }
                    }, mainExecutor);
        }
        return CompletableFuture.allOf(tasks);
    }

    private CompletableFuture<Void> measureSequential(List<Connection> connections, Listener listener) {
        return CompletableFuture.runAsync(() -> {
            for (Connection connection : connections) {
                if (cancelled.get()) {
                    return;
                }
                PingResult result = probe.measure(connection);
                if (cancelled.get()) {
                    return;
                }
                mainExecutor.execute(() -> listener.onPing(connection, result));
            }
        }, NEW_THREAD);
    }
}
