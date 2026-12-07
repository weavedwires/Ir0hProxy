package su.weavedwires.iroh.vpn.nativ;

public class BinaryVersion {
    private static final String VERSION_PATTERN = "\\d+(\\.\\d+)+.*";
    public static final BinaryVersion UNKNOWN = new BinaryVersion(null);

    private final String value;

    private BinaryVersion(String value) {
        this.value = value;
    }

    public static BinaryVersion parse(String output) {
        for (String line : output.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            for (String token : trimmed.split("\\s+")) {
                String candidate = stripPrefix(token);
                if (candidate.matches(VERSION_PATTERN)) {
                    return new BinaryVersion(candidate);
                }
            }
            return new BinaryVersion(trimmed);
        }
        return UNKNOWN;
    }

    public boolean isKnown() {
        return value != null;
    }

    public String getValue() {
        return value;
    }

    private static String stripPrefix(String token) {
        return token.startsWith("v") ? token.substring(1) : token;
    }
}
