package su.weavedwires.iroh.vpn.ping;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.ScheduledFuture;

import su.weavedwires.iroh.vpn.constant.Constant;
import su.weavedwires.iroh.vpn.model.Connection;
import su.weavedwires.iroh.vpn.proxy.ProxyNativeTool;

/**
 * One tunnel per ticket, shared by every ping in flight. Starting a tunnel means a fresh iroh
 * endpoint with a fresh identity; doing that for every tap in parallel overwhelms the relay and
 * the forwarded stream gets closed before the SOCKS greeting.
 */
final class PingTunnel {
    private static final int START_ATTEMPTS = 3;
    private static final long START_COOLDOWN_MILLIS = 2000L;
    private static final long IDLE_STOP_MILLIS = 5000L;

    private final PingProbe owner;
    private final String ticket;
    private final Object lock = new Object();

    private ProxyNativeTool tool;
    private int port = -1;
    private boolean startedRelayOnly;
    private int users;
    private ScheduledFuture<?> stopTask;
    private String startFailure;
    private long startFailureAt;

    PingTunnel(PingProbe owner, String ticket) {
        this.owner = owner;
        this.ticket = ticket;
    }

    PingResult measure(Connection connection) {
        int tunnelPort;
        synchronized (lock) {
            users++;
            cancelStopLocked();
            boolean relayOnly = owner.relayOnly();
            if (tool != null && (!tool.isRunning() || startedRelayOnly != relayOnly)) {
                // The settings changed while this tunnel was alive: --no-direct is fixed at
                // process start, so the old tunnel must be replaced to keep the setting honest.
                stopLocked();
            }
            if (tool == null) {
                String failure = startLocked(relayOnly);
                if (failure != null) {
                    users--;
                    if (users == 0) {
                        scheduleStopLocked();
                    }
                    return PingProbe.error(connection, failure);
                }
            }
            tunnelPort = port;
        }

        try {
            return owner.measureThrough(tunnelPort, connection);
        } finally {
            synchronized (lock) {
                users--;
                if (users == 0) {
                    scheduleStopLocked();
                }
            }
        }
    }

    void stop() {
        synchronized (lock) {
            cancelStopLocked();
            stopLocked();
        }
    }

    /**
     * @return a reason when the tunnel could not be started, {@code null} when it is listening.
     */
    private String startLocked(boolean relayOnly) {
        long now = System.currentTimeMillis();
        if (startFailure != null && now - startFailureAt < START_COOLDOWN_MILLIS) {
            return startFailure;
        }

        stopLocked();

        ProxyNativeTool candidate = owner.newTool();
        String failure = null;
        int candidatePort = -1;
        for (int attempt = 0; attempt < START_ATTEMPTS; attempt++) {
            candidatePort = PingProbe.reservePort(candidatePort);
            if (candidatePort < 0) {
                failure = "no free port in " + PingProbe.PORT_RANGE_START + ".."
                        + (PingProbe.PORT_RANGE_START + PingProbe.PORT_RANGE_SIZE - 1);
                break;
            }
            try {
                candidate.startTcp(new InetSocketAddress(Constant.LOCAL_HOST_ADDRESS, candidatePort),
                        owner.dnsServers(), ticket, relayOnly);
            } catch (IOException e) {
                failure = "start tunnel: " + PingProbe.reason(e);
                break;
            }
            if (PingProbe.awaitListen(candidate, candidatePort)) {
                tool = candidate;
                port = candidatePort;
                startedRelayOnly = relayOnly;
                startFailure = null;
                return null;
            }
            if (candidate.isRunning()) {
                // Still starting after the wait: a retry would only wait again.
                failure = "tunnel did not start within " + PingProbe.LISTEN_WAIT_MILLIS + " ms";
                break;
            }
            failure = "tunnel did not start" + PingProbe.tunnelDetail(candidate);
        }

        candidate.stop();
        startFailure = failure;
        startFailureAt = System.currentTimeMillis();
        return failure;
    }

    private void scheduleStopLocked() {
        cancelStopLocked();
        stopTask = owner.schedule(this::stopIfIdle, IDLE_STOP_MILLIS);
    }

    private void cancelStopLocked() {
        if (stopTask != null) {
            stopTask.cancel(false);
            stopTask = null;
        }
    }

    private void stopIfIdle() {
        synchronized (lock) {
            if (users > 0) {
                return;
            }
            stopTask = null;
            stopLocked();
        }
    }

    private void stopLocked() {
        if (tool == null) {
            return;
        }
        tool.stop();
        tool = null;
        port = -1;
    }
}
