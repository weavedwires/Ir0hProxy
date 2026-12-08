package su.weavedwires.iroh.vpn.ping;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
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

    public int measure(InetSocketAddress proxy, String user, String password, String host, int port,
                       int requestTimeoutMillis) throws IOException {
        Socket socket = new Socket();
        try {
            try {
                // The tunnel can take as long as it needs to come up: only the request below is timed.
                socket.connect(proxy);
            } catch (IOException e) {
                throw failure("connect to proxy " + proxy, e);
            }

            InputStream input = socket.getInputStream();
            OutputStream output = socket.getOutputStream();

            boolean withAuth;
            try {
                withAuth = greet(input, output, user);
            } catch (IOException e) {
                throw failure("socks greeting", e);
            }
            if (withAuth) {
                try {
                    authenticate(input, output, user, password);
                } catch (IOException e) {
                    throw failure("socks auth", e);
                }
            }

            // The tunnel setup (QUIC dial, SOCKS greeting) happens above: the request
            // timeout and the reported latency must both start only here.
            long startedAt = System.nanoTime();
            socket.setSoTimeout(requestTimeoutMillis);

            try {
                sendConnect(output, host, port);
            } catch (IOException e) {
                throw failure("socks connect request", e, requestTimeoutMillis);
            }
            try {
                readReply(input);
            } catch (IOException e) {
                throw failure("socks connect to " + host + ":" + port, e, requestTimeoutMillis);
            }
            try {
                sendRequest(output, host);
            } catch (IOException e) {
                throw failure("http request", e, requestTimeoutMillis);
            }
            try {
                readFirstByte(input);
            } catch (IOException e) {
                throw failure("http response", e, requestTimeoutMillis);
            }
            long elapsed = System.nanoTime() - startedAt;

            return (int) (elapsed / 1000000L);
        } finally {
            socket.close();
        }
    }

    private static IOException failure(String stage, IOException cause) {
        return new IOException(stage + ": " + describe(cause), cause);
    }

    private static IOException failure(String stage, IOException cause, int timeoutMillis) {
        String reason = cause instanceof SocketTimeoutException
                ? "no response within " + timeoutMillis + " ms"
                : describe(cause);
        return new IOException(stage + ": " + reason, cause);
    }

    private static String describe(IOException cause) {
        String message = cause.getMessage();
        return message == null || message.isEmpty() ? cause.getClass().getSimpleName() : message;
    }

    /**
     * Sends the method negotiation and returns whether password auth is required.
     */
    private static boolean greet(InputStream input, OutputStream output, String user) throws IOException {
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
            throw new IOException("unexpected socks version " + (reply[0] & 0xFF));
        }

        int method = reply[1] & 0xFF;
        if (method == METHOD_NO_AUTH) {
            return false;
        }
        if (method == METHOD_REJECTED) {
            throw new IOException("all auth methods were rejected");
        }
        if (method != METHOD_PASSWORD || !withAuth) {
            throw new IOException("unexpected auth method " + method);
        }
        return true;
    }

    private static void authenticate(InputStream input, OutputStream output, String user, String password)
            throws IOException {
        byte[] userBytes = user.getBytes(StandardCharsets.UTF_8);
        byte[] passwordBytes = (password == null ? "" : password).getBytes(StandardCharsets.UTF_8);
        if (userBytes.length > 255 || passwordBytes.length > 255) {
            throw new IOException("credentials are longer than 255 bytes");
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
            throw new IOException("credentials rejected (status " + (reply[1] & 0xFF) + ")");
        }
    }

    private static void sendConnect(OutputStream output, String host, int port) throws IOException {
        byte[] hostBytes = host.getBytes(StandardCharsets.US_ASCII);
        if (hostBytes.length > 255) {
            throw new IOException("host name is longer than 255 bytes");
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
            throw new IOException("unexpected socks version " + (head[0] & 0xFF));
        }
        int status = head[1] & 0xFF;
        if (status != REPLY_SUCCEEDED) {
            throw new IOException("proxy refused the connection: " + replyName(status));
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
                throw new IOException("unsupported address type " + addressType);
        }
        readFully(input, new byte[addressLength + 2]);
    }

    private static String replyName(int status) {
        switch (status) {
            case 0x01:
                return "general failure";
            case 0x02:
                return "connection not allowed";
            case 0x03:
                return "network unreachable";
            case 0x04:
                return "host unreachable";
            case 0x05:
                return "connection refused";
            case 0x06:
                return "TTL expired";
            case 0x07:
                return "command not supported";
            case 0x08:
                return "address type not supported";
            default:
                return "status " + status;
        }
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
            throw new IOException("empty response from proxy");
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
