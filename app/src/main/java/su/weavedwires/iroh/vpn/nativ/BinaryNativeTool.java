package su.weavedwires.iroh.vpn.nativ;

import android.os.Build;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import su.weavedwires.iroh.vpn.nativ.error.NativeError;

public class BinaryNativeTool extends NativeTool {
    private static final String VERSION_FLAG = "--version";
    private static final long GRACEFUL_STOP_TIMEOUT_MS = 2000L;
    private static final long FORCED_STOP_TIMEOUT_MS = 500L;
    private static final long EXIT_POLL_INTERVAL_MS = 50L;
    private static final long VERSION_TIMEOUT_MS = 3000L;

    private final String tag = getClass().getSimpleName();
    private final File workDir;
    private final File binary;
    private Process process;
    private AtomicBoolean stopExpected;
    private volatile String lastOutput;

    public BinaryNativeTool(File workDir, File binary) {
        this.workDir = workDir;
        this.binary = binary;
    }

    protected synchronized void runProcess(CmdBuilder cmd) throws IOException {
        Log.i(tag, "starting: " + cmd);

        if (process != null) {
            Log.w(tag, "process already exists, stopping it before start");
            stopLocked();
        }

        ProcessBuilder pb = new ProcessBuilder(cmd.toList());
        pb.redirectErrorStream(true);
        pb.directory(workDir);

        Process started = pb.start();
        AtomicBoolean expectedStop = new AtomicBoolean(false);
        process = started;
        stopExpected = expectedStop;
        lastOutput = null;
        setRunning(true);

        // Per-process executor: a finished monitor must not leave a thread behind.
        ExecutorService monitor = Executors.newSingleThreadExecutor();
        monitor.execute(() -> monitorLoop(started, expectedStop, monitor));
    }

    public BinaryVersion queryVersion() {
        ProcessBuilder pb = new ProcessBuilder(binary.getAbsolutePath(), VERSION_FLAG);
        pb.redirectErrorStream(true);
        pb.directory(workDir);

        try {
            Process started = pb.start();
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(started.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append('\n');
                }
            }
            if (!waitForExit(started, VERSION_TIMEOUT_MS)) {
                destroyForcibly(started);
                Log.w(tag, "version query did not finish in time");
            }
            return BinaryVersion.parse(output.toString());
        } catch (IOException e) {
            Log.w(tag, "reading version of " + binary.getName(), e);
            return BinaryVersion.UNKNOWN;
        }
    }

    @Override
    public synchronized void stop() {
        stopLocked();
    }

    /**
     * The last line the process printed, e.g. its {@code error: ...} line.
     */
    public String getLastOutput() {
        return lastOutput;
    }

    private void stopLocked() {
        Process p = process;
        AtomicBoolean expectedStop = stopExpected;
        process = null;
        stopExpected = null;

        if (expectedStop != null) {
            expectedStop.set(true);
        }
        if (p == null) {
            setRunning(false);
            return;
        }

        p.destroy();
        try {
            if (!waitForExit(p, GRACEFUL_STOP_TIMEOUT_MS)) {
                Log.w(tag, "process did not exit in time, killing it");
                destroyForcibly(p);
                waitForExit(p, FORCED_STOP_TIMEOUT_MS);
            }
        } finally {
            setRunning(false);
        }
    }

    private static boolean waitForExit(Process process, long timeoutMs) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                return process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }

        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            try {
                process.exitValue();
                return true;
            } catch (IllegalThreadStateException ignored) {
                try {
                    Thread.sleep(EXIT_POLL_INTERVAL_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return false;
    }

    private static void destroyForcibly(Process process) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            process.destroyForcibly();
        } else {
            // Process.destroyForcibly() is not available before API 26.
            process.destroy();
        }
    }

    private void monitorLoop(Process p, AtomicBoolean expectedStop, ExecutorService monitor) {
        try {
            int code;
            String lastStr = null;
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = readLine(reader, p, expectedStop)) != null) {
                    lastStr = line;
                    lastOutput = line;
                    Log.d(binary.getName(), line);
                }
            } catch (IOException e) {
                if (!expectedStop.get() && !hasExited(p)) {
                    Log.w(tag, "reading process output", e);
                }
            }
            try {
                code = p.waitFor();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                code = -1;
            }

            boolean current;
            synchronized (this) {
                current = process == p;
                if (current) {
                    setRunning(false);
                }
            }

            if (!current || expectedStop.get() || code == 143) {
                return;
            }

            pushError(new NativeError(code, lastStr));
        } finally {
            monitor.shutdown();
        }
    }

    private static String readLine(BufferedReader reader, Process p, AtomicBoolean expectedStop) throws IOException {
        while (true) {
            try {
                return reader.readLine();
            } catch (InterruptedIOException e) {
                // Closing the child's stdout (when we stop it or when Android reaps it)
                // interrupts a blocked read with EINTR: that is the normal shutdown path.
                // Any other signal keeps the stream alive, so keep draining it.
                if (expectedStop.get() || hasExited(p) || Thread.currentThread().isInterrupted()) {
                    return null;
                }
            }
        }
    }

    private static boolean hasExited(Process process) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return !process.isAlive();
        }
        try {
            process.exitValue();
            return true;
        } catch (IllegalThreadStateException e) {
            return false;
        }
    }
}
