package su.weavedwires.iroh.vpn.ping;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

public class Socks5Probe {
    private static final int VERSION = 5;
    private static final int METHOD_NO_AUTH = 0x00;
    private static final int METHOD_PASSWORD = 0x02;
    private static final int METHOD_REJECTED = 0xFF;
    private static final int COMMAND_CONNECT = 0x01;
    private static final int ATYP_IPV4 = 0x01;
    private static final int ATYP_DOMAIN = 0x03;
    private static final int ATYP_IPV6 = 0x04;
    private static final int REPLY_SUCCEEDED = 0x00;
    private static final int AUTH_VERSION = 0x01;
    private static final int AUTH_SUCCEEDED = 0x00;

    public int measure(InetSocketAddress proxy, String user, String password, String host, int port, int timeoutMillis)
            throws IOException {
        Socket socket = new Socket();
        try {
            socket.setSoTimeout(timeoutMillis);
            socket.connect(proxy, timeoutMillis);

            InputStream input = socket.getInputStream();
            OutputStream output = socket.getOutputStream();

            handshake(input, output, user, password);

            long startedAt = System.nanoTime();
            sendConnect(output, host, port);
            readReply(input);
            sendRequest(output, host);
            readFirstByte(input);
            long elapsed = System.nanoTime() - startedAt;

            return (int) (elapsed / 1000000L);
        } finally {
            socket.close();
        }
    }

    private static void handshake(InputStream input, OutputStream output, String user, String password)
            throws IOException {
        boolean withAuth = user != null && !user.isEmpty();

        if (withAuth) {
            output.write(new byte[]{VERSION, 2, (byte) METHOD_NO_AUTH, (byte) METHOD_PASSWORD});
        } else {
            output.write(new byte[]{VERSION, 1, (byte) METHOD_NO_AUTH});
        }
        output.flush();

        byte[] reply = new byte[2];
        readFully(input, reply);
        if ((reply[0] & 0xFF) != VERSION) {
            throw new IOException("unexpected socks version");
        }

        int method = reply[1] & 0xFF;
        if (method == METHOD_NO_AUTH) {
            return;
        }
        if (method == METHOD_REJECTED) {
            throw new IOException("socks auth rejected");
        }
        if (method != METHOD_PASSWORD || !withAuth) {
            throw new IOException("unsupported socks auth method: " + method);
        }
        authenticate(input, output, user, password == null ? "" : password);
    }

    private static void authenticate(InputStream input, OutputStream output, String user, String password)
            throws IOException {
        byte[] userBytes = user.getBytes(StandardCharsets.UTF_8);
        byte[] passwordBytes = password.getBytes(StandardCharsets.UTF_8);
        if (userBytes.length > 255 || passwordBytes.length > 255) {
            throw new IOException("socks credentials are too long");
        }

        ByteArrayOutputStream packet = new ByteArrayOutputStream();
        packet.write(AUTH_VERSION);
        packet.write(userBytes.length);
        packet.write(userBytes, 0, userBytes.length);
        packet.write(passwordBytes.length);
        packet.write(passwordBytes, 0, passwordBytes.length);
        output.write(packet.toByteArray());
        output.flush();

        byte[] reply = new byte[2];
        readFully(input, reply);
        if ((reply[1] & 0xFF) != AUTH_SUCCEEDED) {
            throw new IOException("socks credentials rejected");
        }
    }

    private static void sendConnect(OutputStream output, String host, int port) throws IOException {
        byte[] hostBytes = host.getBytes(StandardCharsets.US_ASCII);
        if (hostBytes.length > 255) {
            throw new IOException("host is too long");
        }

        ByteArrayOutputStream packet = new ByteArrayOutputStream();
        packet.write(VERSION);
        packet.write(COMMAND_CONNECT);
        packet.write(0);
        packet.write(ATYP_DOMAIN);
        packet.write(hostBytes.length);
        packet.write(hostBytes, 0, hostBytes.length);
        packet.write((port >> 8) & 0xFF);
        packet.write(port & 0xFF);
        output.write(packet.toByteArray());
        output.flush();
    }

    private static void readReply(InputStream input) throws IOException {
        byte[] head = new byte[4];
        readFully(input, head);
        if ((head[0] & 0xFF) != VERSION) {
            throw new IOException("unexpected socks version in reply");
        }
        if ((head[1] & 0xFF) != REPLY_SUCCEEDED) {
            throw new IOException("socks connect failed: " + (head[1] & 0xFF));
        }

        int addressType = head[3] & 0xFF;
        int addressLength;
        switch (addressType) {
            case ATYP_IPV4:
                addressLength = 4;
                break;
            case ATYP_IPV6:
                addressLength = 16;
                break;
            case ATYP_DOMAIN:
                byte[] length = new byte[1];
                readFully(input, length);
                addressLength = length[0] & 0xFF;
                break;
            default:
                throw new IOException("unsupported address type: " + addressType);
        }
        readFully(input, new byte[addressLength + 2]);
    }

    private static void sendRequest(OutputStream output, String host) throws IOException {
        String request = "GET /generate_204 HTTP/1.1\r\n"
                + "Host: " + host + "\r\n"
                + "Connection: close\r\n"
                + "\r\n";
        output.write(request.getBytes(StandardCharsets.US_ASCII));
        output.flush();
    }

    private static void readFirstByte(InputStream input) throws IOException {
        if (input.read() < 0) {
            throw new IOException("empty response");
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
