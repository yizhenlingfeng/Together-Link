package mchorse.bbs_together.sync;

/** The client dispatches one batch at a time. Each model list tracks its own last full scan. */
public final class ModelWatchBatch {
    private static long sequence;
    private static long active;
    private long lastScan;

    public static void begin() {
        active = ++sequence;
    }

    public static void end() {
        active = 0;
    }

    public void recordScan() {
        lastScan = active;
    }

    public boolean alreadyScanned() {
        return active != 0 && lastScan == active;
    }
}
