package su.weavedwires.iroh.vpn.net;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.GZIPInputStream;

import su.weavedwires.iroh.vpn.constant.Constant;
import su.weavedwires.iroh.vpn.model.Connection;
import su.weavedwires.iroh.vpn.model.IrohSocksLink;
import su.weavedwires.iroh.vpn.model.SubscriptionParser;

public class SubscriptionFetcher {
    private static final String CHARSET_TAG = "charset=";
    private static final String GZIP = "gzip";

    private final SubscriptionParser parser = new SubscriptionParser();
    private volatile HttpURLConnection active;

    public FetchedSubscription fetch(String link) throws IOException {
        URL current = toUrl(link);
        int hop = 0;

        while (true) {
            HttpURLConnection connection = open(current);
            active = connection;
            try {
                int code = connection.getResponseCode();
                if (isRedirect(code)) {
                    if (hop++ >= Constant.FETCH_MAX_REDIRECTS) {
                        throw new IOException("too many redirects");
                    }
                    Hop next = resolveRedirect(current, connection.getHeaderField("Location"));
                    if (next.connection != null) {
                        return FetchedSubscription.single(next.connection);
                    }
                    current = next.url;
                    continue;
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    throw new IOException("HTTP " + code);
                }
                return readSubscription(current, connection);
            } finally {
                connection.disconnect();
                active = null;
            }
        }
    }

    public void cancel() {
        HttpURLConnection connection = active;
        if (connection != null) {
            connection.disconnect();
        }
    }

    private FetchedSubscription readSubscription(URL url, HttpURLConnection connection) throws IOException {
        String contentType = connection.getContentType();
        if (!isPlainText(contentType)) {
            throw new IOException("unexpected content type: " + contentType);
        }

        String body = new String(readBody(connection), charsetOf(contentType));
        SubscriptionParser.Result parsed = parser.parse(body);
        if (parsed.isEmpty()) {
            throw new IOException("subscription has no connections");
        }
        return FetchedSubscription.subscription(
                url,
                parsed.hasTitle() ? parsed.getTitle() : null,
                parsed.getSkipped(),
                parsed.getConnections());
    }

    private byte[] readBody(HttpURLConnection connection) throws IOException {
        InputStream stream = connection.getInputStream();
        try {
            if (isGzip(connection.getContentEncoding())) {
                stream = new GZIPInputStream(stream);
            }
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int total = 0;
            int read;
            while ((read = stream.read(buffer)) != -1) {
                total += read;
                if (total > Constant.FETCH_MAX_BODY_BYTES) {
                    throw new IOException("subscription body is too large");
                }
                body.write(buffer, 0, read);
            }
            return body.toByteArray();
        } finally {
            stream.close();
        }
    }

    private Hop resolveRedirect(URL base, String location) throws IOException {
        if (location == null || location.trim().isEmpty()) {
            throw new IOException("redirect without location");
        }
        String target = location.trim();

        if (IrohSocksLink.matches(target)) {
            try {
                return Hop.connection(new IrohSocksLink(target).toConnection());
            } catch (IllegalArgumentException e) {
                throw new IOException("invalid irohsocks link", e);
            }
        }

        URL next;
        try {
            next = new URL(base, target);
        } catch (MalformedURLException e) {
            throw new IOException("invalid redirect target: " + target, e);
        }
        if (!isHttp(next)) {
            throw new IOException("unsupported redirect scheme: " + next.getProtocol());
        }
        return Hop.url(next);
    }

    private static HttpURLConnection open(URL url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(Constant.FETCH_TIMEOUT_MS);
        connection.setReadTimeout(Constant.FETCH_TIMEOUT_MS);
        connection.setUseCaches(false);
        connection.setRequestProperty("User-Agent", Constant.FETCH_USER_AGENT);
        return connection;
    }

    private static URL toUrl(String link) throws IOException {
        if (link == null) {
            throw new IOException("empty link");
        }
        URL url;
        try {
            url = new URL(link.trim());
        } catch (MalformedURLException e) {
            throw new IOException("invalid link", e);
        }
        if (!isHttp(url)) {
            throw new IOException("unsupported scheme: " + url.getProtocol());
        }
        return url;
    }

    private static boolean isHttp(URL url) {
        String protocol = url.getProtocol();
        return "http".equalsIgnoreCase(protocol) || "https".equalsIgnoreCase(protocol);
    }

    private static boolean isRedirect(int code) {
        return code == HttpURLConnection.HTTP_MOVED_PERM
                || code == HttpURLConnection.HTTP_MOVED_TEMP
                || code == HttpURLConnection.HTTP_SEE_OTHER
                || code == 307
                || code == 308;
    }

    private static boolean isPlainText(String contentType) {
        if (contentType == null) {
            return false;
        }
        String mime = contentType;
        int params = mime.indexOf(';');
        if (params >= 0) {
            mime = mime.substring(0, params);
        }
        return mime.trim().toLowerCase(Locale.ROOT).startsWith("text/");
    }

    private static boolean isGzip(String encoding) {
        return encoding != null && encoding.toLowerCase(Locale.ROOT).contains(GZIP);
    }

    private static Charset charsetOf(String contentType) {
        if (contentType != null) {
            int start = contentType.toLowerCase(Locale.ROOT).indexOf(CHARSET_TAG);
            if (start >= 0) {
                String value = contentType.substring(start + CHARSET_TAG.length()).trim();
                int end = value.indexOf(';');
                if (end >= 0) {
                    value = value.substring(0, end);
                }
                value = value.replace("\"", "").trim();
                try {
                    return Charset.forName(value);
                } catch (RuntimeException ignored) {
                }
            }
        }
        return StandardCharsets.UTF_8;
    }

    private static class Hop {
        private final URL url;
        private final Connection connection;

        private Hop(URL url, Connection connection) {
            this.url = url;
            this.connection = connection;
        }

        static Hop url(URL url) {
            return new Hop(url, null);
        }

        static Hop connection(Connection connection) {
            return new Hop(null, connection);
        }
    }
}
