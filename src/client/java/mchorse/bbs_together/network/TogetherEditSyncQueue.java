package mchorse.bbs_together.network;

import mchorse.bbs_mod.film.Film;
import mchorse.bbs_mod.settings.values.base.BaseValue;
import mchorse.bbs_mod.ui.film.UIFilmPanel;
import mchorse.bbs_together.RemoteSyncApplyDepth;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** Local edits waiting for sync. TogetherUndoSync claims pending values before a rollback. */
public final class TogetherEditSyncQueue {
    private static final Set<BaseValue> QUEUE = new HashSet<>();
    private static final AtomicLong EDIT_VERSION = new AtomicLong();
    private static final AtomicBoolean DIRTY = new AtomicBoolean();

    private TogetherEditSyncQueue() {
    }

    public static void add(BaseValue value) {
        if ("time_spent_active".equals(value.getId())) {
            return;
        }
        QUEUE.add(value);
        markChanged();
        BaseValue section = value;
        while (section.getParent() != null && !(section.getParent() instanceof Film)) {
            section = section.getParent();
        }
        if (value.isSynced() || "camera".equals(section.getId()) || "replays".equals(section.getId())) {
            DIRTY.set(true);
        }
    }

    /** Whether local film content changed since the last commit/full replacement. */
    public static boolean isDirty() {
        return DIRTY.get();
    }

    /** A commit/full-film replacement now represents the current local content. */
    public static void markCommitted() {
        if (QUEUE.isEmpty()) {
            DIRTY.set(false);
        }
    }

    /** Values waiting to be sent, in no particular order (a snapshot of the queue). */
    public static List<BaseValue> pending() {
        return new ArrayList<>(QUEUE);
    }

    /** Version of the local/remote film data; consumers can skip work when it is unchanged. */
    public static long editVersion() {
        return EDIT_VERSION.get();
    }

    /** Mark the film data as changed without queueing a value (remote sync/apply). */
    public static void markChanged() {
        EDIT_VERSION.incrementAndGet();
    }

    /** Whether the value's post-edit sync is still queued (never handed to the network). */
    public static boolean contains(BaseValue value) {
        return QUEUE.contains(value);
    }

    public static void removeAll(Collection<BaseValue> values) {
        QUEUE.removeAll(values);
    }

    public static void clear() {
        QUEUE.clear();
        DIRTY.set(false);
    }

    /** Send each subtree once, even when a clip and its entire timeline were both queued. */
    public static void flushNow(UIFilmPanel panel) {
        if (QUEUE.isEmpty() || !TogetherClientNetwork.isConnected() || RemoteSyncApplyDepth.isApplyingRemoteSync()) {
            return;
        }
        if (panel == null || panel.getData() == null) {
            QUEUE.clear();
            return;
        }
        String filmId = panel.getData().getId();
        List<BaseValue> batch = pending();
        batch.removeIf(value -> {
            for (BaseValue parent = value.getParent(); parent != null; parent = parent.getParent()) {
                if (QUEUE.contains(parent)) {
                    return true;
                }
            }
            return false;
        });
        for (BaseValue value : batch) {
            TogetherClientNetwork.sendSyncData(filmId, value);
        }
        QUEUE.clear();
    }
}
