package git.artdeell.dnbootstrap;

import java.util.concurrent.CopyOnWriteArrayList;

/** Process-wide transfer status shared between the catalog and the main launcher. */
public final class CarlTransferState {
    public interface Listener {
        void onTransferChanged(Snapshot snapshot);
    }

    public static final class Snapshot {
        public final String message;
        public final long currentBytes;
        public final long totalBytes;
        public final int progress;
        public final boolean indeterminate;
        public final boolean active;

        private Snapshot(String message, long currentBytes, long totalBytes,
                         int progress, boolean indeterminate, boolean active) {
            this.message = message == null ? "" : message;
            this.currentBytes = currentBytes;
            this.totalBytes = totalBytes;
            this.progress = progress;
            this.indeterminate = indeterminate;
            this.active = active;
        }
    }

    private static final CopyOnWriteArrayList<Listener> LISTENERS =
            new CopyOnWriteArrayList<>();
    private static volatile Snapshot current =
            new Snapshot("", 0L, 0L, 0, false, false);

    private CarlTransferState() {}

    public static Snapshot current() {
        return current;
    }

    public static void addListener(Listener listener) {
        if (listener == null) return;
        LISTENERS.addIfAbsent(listener);
        listener.onTransferChanged(current);
    }

    public static void removeListener(Listener listener) {
        if (listener != null) LISTENERS.remove(listener);
    }

    public static void update(String message, long currentBytes, long totalBytes) {
        boolean indeterminate = totalBytes <= 0L;
        int progress = indeterminate ? 0
                : (int) Math.max(0L, Math.min(1000L, currentBytes * 1000L / totalBytes));
        publish(new Snapshot(message, currentBytes, totalBytes,
                progress, indeterminate, true));
    }

    public static void finish() {
        publish(new Snapshot("", 0L, 0L, 0, false, false));
    }

    private static void publish(Snapshot snapshot) {
        current = snapshot;
        for (Listener listener : LISTENERS) {
            listener.onTransferChanged(snapshot);
        }
    }
}
