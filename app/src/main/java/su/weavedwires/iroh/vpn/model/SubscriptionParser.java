package su.weavedwires.iroh.vpn.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class SubscriptionParser {
    private static final Pattern TITLE = Pattern.compile("^#\\s*profile-title\\s*:\\s*(.*)$", Pattern.CASE_INSENSITIVE);

    public Result parse(String body) {
        Result result = new Result();
        if (body == null) {
            return result;
        }

        String text = body.startsWith("\uFEFF") ? body.substring(1) : body;
        for (String rawLine : text.split("\n")) {
            String line = rawLine.endsWith("\r") ? rawLine.substring(0, rawLine.length() - 1) : rawLine;
            line = line.trim();
            if (line.isEmpty()) {
                continue;
            }

            Matcher title = TITLE.matcher(line);
            if (title.matches()) {
                result.title = title.group(1).trim();
                continue;
            }
            if (line.startsWith("#")) {
                continue;
            }

            try {
                result.connections.add(new IrohSocksLink(line).toConnection());
            } catch (RuntimeException ignored) {
                result.skipped++;
            }
        }
        return result;
    }

    public static class Result {
        private String title;
        private int skipped;
        private final List<Connection> connections = new ArrayList<>();

        public String getTitle() {
            return title;
        }

        public boolean hasTitle() {
            return title != null && !title.isEmpty();
        }

        public int getSkipped() {
            return skipped;
        }

        public List<Connection> getConnections() {
            return Collections.unmodifiableList(connections);
        }

        public boolean isEmpty() {
            return connections.isEmpty();
        }
    }
}
