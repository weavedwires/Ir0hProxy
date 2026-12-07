package su.weavedwires.iroh.vpn.ping;

public class PingResult {
    private final int millis;
    private final String error;

    private PingResult(int millis, String error) {
        this.millis = millis;
        this.error = error;
    }

    public static PingResult of(int millis) {
        return new PingResult(millis, null);
    }

    public static PingResult error(String reason) {
        return new PingResult(-1, reason == null ? "error" : reason);
    }

    public boolean isMeasured() {
        return millis >= 0;
    }

    public int getMillis() {
        return millis;
    }

    public String getError() {
        return error;
    }
}
