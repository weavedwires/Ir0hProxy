package su.weavedwires.iroh.vpn.net;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

public class SubscriptionFetcherTest {
    private static final String TEXT_PLAIN = "text/plain; charset=utf-8";

    private final Map<String, Response> routes = new HashMap<>();
    private ServerSocket server;
    private Thread worker;
    private volatile boolean running = true;
    private String base;

    @Before
    public void startServer() throws IOException {
        routes.put("/redirect", Response.redirect("irohsocks://user:pass@ticket-single#Single"));
        routes.put("/chain", Response.redirect("/document"));
        routes.put("/document", Response.ok(TEXT_PLAIN,
                "#profile-title: Chain\n"
                        + "irohsocks://u:p@ticket-one#One\n"
                        + "irohsocks://u:p@ticket-two#Two\n"));
        routes.put("/json", Response.ok("application/json", "{\"a\":1}"));
        routes.put("/empty", Response.ok("text/plain", "#profile-title: Empty\n"));
        routes.put("/loop", Response.redirect("/loop"));
        routes.put("/gzip", Response.gzip("irohsocks://u:p@ticket-zip#Zipped\n"));

        server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        base = "http://127.0.0.1:" + server.getLocalPort();
        worker = new Thread(this::serve);
        worker.setDaemon(true);
        worker.start();
    }

    @After
    public void stopServer() throws IOException {
        running = false;
        server.close();
    }

    @Test
    public void resolvesSingleLinkRedirect() throws IOException {
        FetchedSubscription fetched = new SubscriptionFetcher().fetch(base + "/redirect");

        assertTrue(fetched.isSingle());
        assertNull(fetched.getUrl());
        assertEquals("ticket-single", fetched.getSingle().getTicket());
        assertEquals("Single", fetched.getSingle().getName());
    }

    @Test
    public void followsRedirectAndParsesDocument() throws IOException {
        FetchedSubscription fetched = new SubscriptionFetcher().fetch(base + "/chain");

        assertFalse(fetched.isSingle());
        assertEquals("Chain", fetched.getTitle());
        assertEquals(2, fetched.getConnections().size());
        assertEquals("ticket-two", fetched.getConnections().get(1).getTicket());
        assertTrue(fetched.getUrl().toExternalForm().endsWith("/document"));
    }

    @Test
    public void readsGzippedBody() throws IOException {
        FetchedSubscription fetched = new SubscriptionFetcher().fetch(base + "/gzip");

        assertEquals(1, fetched.getConnections().size());
        assertEquals("Zipped", fetched.getConnections().get(0).getName());
    }

    @Test
    public void rejectsNotPlainText() {
        expectFailure(base + "/json");
    }

    @Test
    public void rejectsDocumentWithoutConnections() {
        expectFailure(base + "/empty");
    }

    @Test
    public void rejectsRedirectLoop() {
        expectFailure(base + "/loop");
    }

    @Test
    public void rejectsUnknownPath() {
        expectFailure(base + "/missing");
    }

    @Test
    public void rejectsInvalidLink() {
        expectFailure("not a link");
    }

    private void expectFailure(String link) {
        try {
            new SubscriptionFetcher().fetch(link);
            fail("expected IOException");
        } catch (IOException expected) {
        }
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

        String path = readPath(input);
        Response response = routes.get(path);
        if (response == null) {
            response = Response.status(404, "text/plain", "not found".getBytes(StandardCharsets.UTF_8));
        }
        output.write(response.render());
        output.flush();
    }

    private static String readPath(InputStream input) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int[] tail = new int[4];
        while (true) {
            int current = input.read();
            if (current < 0) {
                throw new IOException("unexpected end of request");
            }
            head.write(current);
            tail[0] = tail[1];
            tail[1] = tail[2];
            tail[2] = tail[3];
            tail[3] = current;
            if (tail[0] == '\r' && tail[1] == '\n' && tail[2] == '\r' && tail[3] == '\n') {
                break;
            }
        }

        String request = new String(head.toByteArray(), StandardCharsets.US_ASCII);
        String line = request.substring(0, request.indexOf("\r\n"));
        int start = line.indexOf(' ') + 1;
        int end = line.lastIndexOf(' ');
        return end > start ? line.substring(start, end) : "/";
    }

    private static class Response {
        private final int code;
        private final String contentType;
        private final String location;
        private final String encoding;
        private final byte[] body;

        private Response(int code, String contentType, String location, String encoding, byte[] body) {
            this.code = code;
            this.contentType = contentType;
            this.location = location;
            this.encoding = encoding;
            this.body = body;
        }

        static Response redirect(String location) {
            return new Response(302, null, location, null, new byte[0]);
        }

        static Response ok(String contentType, String text) {
            return new Response(200, contentType, null, null, text.getBytes(StandardCharsets.UTF_8));
        }

        static Response status(int code, String contentType, byte[] body) {
            return new Response(code, contentType, null, null, body);
        }

        static Response gzip(String text) throws IOException {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try (GZIPOutputStream gzip = new GZIPOutputStream(buffer)) {
                gzip.write(text.getBytes(StandardCharsets.UTF_8));
            }
            return new Response(200, "text/plain", null, "gzip", buffer.toByteArray());
        }

        byte[] render() {
            StringBuilder head = new StringBuilder();
            head.append("HTTP/1.1 ").append(code).append(" Status\r\n");
            if (contentType != null) {
                head.append("Content-Type: ").append(contentType).append("\r\n");
            }
            if (location != null) {
                head.append("Location: ").append(location).append("\r\n");
            }
            if (encoding != null) {
                head.append("Content-Encoding: ").append(encoding).append("\r\n");
            }
            head.append("Content-Length: ").append(body.length).append("\r\n");
            head.append("Connection: close\r\n\r\n");

            byte[] header = head.toString().getBytes(StandardCharsets.US_ASCII);
            byte[] rendered = new byte[header.length + body.length];
            System.arraycopy(header, 0, rendered, 0, header.length);
            System.arraycopy(body, 0, rendered, header.length, body.length);
            return rendered;
        }
    }
}
