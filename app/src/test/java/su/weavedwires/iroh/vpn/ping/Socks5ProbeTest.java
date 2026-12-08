package su.weavedwires.iroh.vpn.ping;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

public class Socks5ProbeTest {
    private static final int METHOD_NO_AUTH = 0x00;
    private static final int METHOD_PASSWORD = 0x02;
    private static final int METHOD_REJECTED = 0xFF;

    private ServerSocket server;
    private Thread worker;
    private volatile boolean running = true;
    private volatile int greetingDelayMillis;
    private volatile boolean rejectMethods;

    @Before
    public void startProxyStub() throws IOException {
        server = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
        worker = new Thread(this::serve);
        worker.setDaemon(true);
        worker.start();
    }

    @After
    public void stopProxyStub() throws IOException {
        running = false;
        server.close();
    }

    @Test
    public void measuresRoundTripThroughPasswordAuth() throws Exception {
        int millis = new Socks5Probe().measure(
                new InetSocketAddress(InetAddress.getByName("127.0.0.1"), server.getLocalPort()),
                "user",
                "pass",
                "connectivitycheck.gstatic.com",
                80,
                3000);

        assertTrue(millis >= 0);
    }

    @Test
    public void measuresRoundTripWithoutCredentials() throws Exception {
        int millis = new Socks5Probe().measure(
                new InetSocketAddress(InetAddress.getByName("127.0.0.1"), server.getLocalPort()),
                null,
                null,
                "connectivitycheck.gstatic.com",
                80,
                3000);

        assertTrue(millis >= 0);
    }

    @Test
    public void reportsTheFailingStage() throws Exception {
        rejectMethods = true;

        try {
            new Socks5Probe().measure(
                    new InetSocketAddress(InetAddress.getByName("127.0.0.1"), server.getLocalPort()),
                    null,
                    null,
                    "connectivitycheck.gstatic.com",
                    80,
                    3000);
            fail("expected the proxy reply to be reported");
        } catch (IOException e) {
            assertTrue(e.getMessage(), e.getMessage().startsWith("socks greeting: "));
            assertTrue(e.getMessage(), e.getMessage().contains("rejected"));
        }
    }

    @Test
    public void requestTimeoutStartsAfterTheHandshake() throws Exception {
        // The greeting reply stands in for the tunnel setup: it takes longer than the
        // request timeout but is still inside the setup timeout.
        greetingDelayMillis = 1000;

        int millis = new Socks5Probe().measure(
                new InetSocketAddress(InetAddress.getByName("127.0.0.1"), server.getLocalPort()),
                null,
                null,
                "connectivitycheck.gstatic.com",
                80,
                200);

        assertTrue(millis >= 0);
    }

    private void serve() {
        while (running) {
            try (Socket client = server.accept()) {
                handle(client);
            } catch (IOException ignored) {
                return;
            }
        }
    }

    private void handle(Socket client) throws IOException {
        InputStream input = client.getInputStream();
        OutputStream output = client.getOutputStream();

        byte[] greeting = new byte[2];
        readFully(input, greeting);
        byte[] methods = new byte[greeting[1] & 0xFF];
        readFully(input, methods);

        boolean authOffered = false;
        for (byte method : methods) {
            if ((method & 0xFF) == METHOD_PASSWORD) {
                authOffered = true;
            }
        }

        if (rejectMethods) {
            output.write(new byte[]{5, (byte) METHOD_REJECTED});
            output.flush();
            return;
        }

        delayGreeting();

        if (authOffered) {
            output.write(new byte[]{5, METHOD_PASSWORD});
            output.flush();

            byte[] authHead = new byte[2];
            readFully(input, authHead);
            byte[] user = new byte[authHead[1] & 0xFF];
            readFully(input, user);
            byte[] lengthByte = new byte[1];
            readFully(input, lengthByte);
            readFully(input, new byte[lengthByte[0] & 0xFF]);
            output.write(new byte[]{1, 0});
            output.flush();
        } else {
            output.write(new byte[]{5, METHOD_NO_AUTH});
            output.flush();
        }

        byte[] connect = new byte[4];
        readFully(input, connect);
        int addressType = connect[3] & 0xFF;
        if (addressType == 3) {
            byte[] length = new byte[1];
            readFully(input, length);
            readFully(input, new byte[length[0] & 0xFF]);
        } else if (addressType == 1) {
            readFully(input, new byte[4]);
        } else {
            readFully(input, new byte[16]);
        }
        readFully(input, new byte[2]);

        output.write(new byte[]{5, 0, 0, 1, 127, 0, 0, 1, 0, 80});
        output.flush();

        readRequest(input);

        output.write("HTTP/1.1 204 No Content\r\nContent-Length: 0\r\n\r\n"
                .getBytes(StandardCharsets.US_ASCII));
        output.flush();
    }

    private void delayGreeting() {
        if (greetingDelayMillis <= 0) {
            return;
        }
        try {
            Thread.sleep(greetingDelayMillis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void readRequest(InputStream input) throws IOException {
        int matched = 0;
        int previous = 0;
        while (matched < 2) {
            int current = input.read();
            if (current < 0) {
                throw new IOException("unexpected end of request");
            }
            if (current == '\n' && previous == '\r') {
                matched++;
            } else if (current != '\r' && current != '\n') {
                matched = 0;
            }
            previous = current;
        }
    }

    private static void readFully(InputStream input, byte[] target) throws IOException {
        int offset = 0;
        while (offset < target.length) {
            int read = input.read(target, offset, target.length - offset);
            if (read < 0) {
                throw new IOException("unexpected end of stream");
            }
            offset += read;
        }
    }
}
