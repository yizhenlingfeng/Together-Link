package mchorse.bbs_together.sync;

import mchorse.bbs_mod.forms.sections.ModelFormSection;

/** BBS dispatches one batch on the client thread. A full scan sees the entire batch on disk. */
public final class ModelWatchBatch {
    private static boolean dispatching;
    private static ModelFormSection scanned;

    private ModelWatchBatch() {}

    public static void begin() {
        scanned = null;
        dispatching = true;
    }

    public static void end() {
        dispatching = false;
        scanned = null;
    }

    public static void scanned(ModelFormSection section) {
        if (dispatching) scanned = section;
    }

    public static boolean alreadyScanned(ModelFormSection section) {
        return scanned == section;
    }
}
