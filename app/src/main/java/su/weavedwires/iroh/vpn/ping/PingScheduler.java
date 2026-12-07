package su.weavedwires.iroh.vpn.ping;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import su.weavedwires.iroh.vpn.model.Connection;
import su.weavedwires.iroh.vpn.repository.SettingsRepository;

public class PingScheduler {
    private static final int PARALLEL_PROBES = 4;

    public interface Listener {
        void onPing(Connection connection, PingResult result);
    }

    private final PingProbe probe;
    private final Executor mainExecutor;
    private final ExecutorService pool;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    public PingScheduler(PingProbe probe, SettingsRepository settings, Executor mainExecutor) {
        this.probe = probe;
        this.mainExecutor = mainExecutor;
        int threads = settings.isPingParallel() ? PARALLEL_PROBES : 1;
        this.pool = Executors.newFixedThreadPool(threads);
    }

    public void measureAll(List<Connection> connections, Listener listener) {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        if (connections.isEmpty()) {
            running.set(false);
            return;
        }

        CompletableFuture<?>[] tasks = new CompletableFuture<?>[connections.size()];
        for (int index = 0; index < connections.size(); index++) {
            Connection connection = connections.get(index);
            tasks[index] = CompletableFuture
                    .supplyAsync(() -> cancelled.get() ? PingResult.error("cancelled") : probe.measure(connection), pool)
                    .thenAcceptAsync(result -> {
                        if (!cancelled.get()) {
                            listener.onPing(connection, result);
                        }
                    }, mainExecutor);
        }
        CompletableFuture.allOf(tasks).whenComplete((ignored, error) -> running.set(false));
    }

    public void shutdown() {
        cancelled.set(true);
        pool.shutdownNow();
    }
}
