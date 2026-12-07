package su.weavedwires.iroh.vpn.ping;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

import su.weavedwires.iroh.vpn.constant.Constant;
import su.weavedwires.iroh.vpn.model.Connection;
import su.weavedwires.iroh.vpn.proxy.ProxyNativeTool;
import su.weavedwires.iroh.vpn.repository.SettingsRepository;

public class PingProbe {
    private static final int LISTEN_WAIT_MILLIS = 5000;
    private static final int LISTEN_POLL_MILLIS = 50;

    private final File workDir;
    private final File binary;
    private final SettingsRepository settings;
    private final Socks5Probe probe = new Socks5Probe();

    public PingProbe(File workDir, File binary, SettingsRepository settings) {
        this.workDir = workDir;
        this.binary = binary;
        this.settings = settings;
    }

    public PingResult measure(Connection connection) {
        if (connection == null || connection.getTicket() == null || connection.getTicket().isEmpty()) {
            return PingResult.error("no ticket");
        }

        int port;
        try {
            port = freePort();
        } catch (IOException e) {
            return PingResult.error(e.getMessage());
        }

        ProxyNativeTool tunnel = new ProxyNativeTool(workDir, binary);
        try {
            tunnel.start(new InetSocketAddress(Constant.LOCAL_HOST_ADDRESS, port), settings.getDnsServers(),
                    connection.getTicket());
            if (!awaitListen(port)) {
                return PingResult.error("tunnel did not start");
            }
            int millis = probe.measure(
                    new InetSocketAddress(Constant.LOCAL_HOST_ADDRESS, port),
                    connection.getUser(),
                    connection.getPassword(),
                    Constant.PING_HOST,
                    Constant.PING_PORT,
                    Constant.PING_TIMEOUT_MS);
            return PingResult.of(millis);
        } catch (IOException e) {
            return PingResult.error(e.getMessage());
        } finally {
            tunnel.stop();
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 4, Constant.LOCAL_HOST_ADDRESS)) {
            socket.setReuseAddress(true);
            return socket.getLocalPort();
        }
    }

    private static boolean awaitListen(int port) {
        long deadline = System.currentTimeMillis() + LISTEN_WAIT_MILLIS;
        while (System.currentTimeMillis() < deadline) {
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(Constant.LOCAL_HOST_ADDRESS, port), LISTEN_POLL_MILLIS);
                return true;
            } catch (IOException ignored) {
                try {
                    Thread.sleep(LISTEN_POLL_MILLIS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return false;
    }
}
