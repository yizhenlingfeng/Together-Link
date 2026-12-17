package mchorse.bbs_together.compat;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import mchorse.bbs_mod.film.replays.Replay;
import mchorse.bbs_mod.ui.film.UIFilmPanel;
import mchorse.bbs_mod.ui.framework.elements.input.keyframes.UIKeyframeEditor;
import mchorse.bbs_mod.ui.framework.elements.input.keyframes.UIKeyframeSheet;
import mchorse.bbs_together.CameraKeyframeSync;
import mchorse.bbs_together.PovData;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.LoggerFactory;

/** The optional POV editor owns a separate timeline and can skip the native sheet builder. */
public final class PovEditorCompat {
    public static final int EDITOR = 18;
    private static final Access ACCESS = discover();

    private record Access(Method active, Method editor, Field keyframes, Method replay, Method actions) {}

    private PovEditorCompat() {}

    private static Access discover() {
        if (!FabricLoader.getInstance().isModLoaded("bbs_pov")) return null;
        try {
            Method editor = UIFilmPanel.class.getMethod("bbsPov$getEditor");
            Class<?> type = editor.getReturnType();
            return new Access(UIFilmPanel.class.getMethod("bbsPov$isPovActive"), editor,
                type.getField("keyframeEditor"), type.getMethod("getReplay"), type.getMethod("isActionsSection"));
        } catch (ReflectiveOperationException | LinkageError failure) {
            LoggerFactory.getLogger(PovEditorCompat.class).warn("POV timeline integration unavailable", failure);
            return null;
        }
    }

    private static Object current(UIFilmPanel panel) {
        try {
            return ACCESS != null && Boolean.TRUE.equals(ACCESS.active.invoke(panel)) ? ACCESS.editor.invoke(panel) : null;
        } catch (ReflectiveOperationException failure) {
            return null;
        }
    }

    public static int editorType(UIFilmPanel panel) {
        return current(panel) == null ? CameraKeyframeSync.replayEditorType(panel.replayEditor) : EDITOR;
    }

    public static UIKeyframeEditor timeline(UIFilmPanel panel) {
        Object editor = current(panel);
        if (editor == null) return panel.replayEditor == null ? null : panel.replayEditor.keyframeEditor;
        try {
            if (Boolean.TRUE.equals(ACCESS.actions.invoke(editor))) return null;
            return ACCESS.keyframes.get(editor) instanceof UIKeyframeEditor timeline ? timeline : null;
        } catch (ReflectiveOperationException failure) {
            return null;
        }
    }

    public static Replay replay(UIFilmPanel panel) {
        Object editor = current(panel);
        if (editor == null) return panel.replayEditor == null ? null : panel.replayEditor.getReplay();
        try {
            return (Replay) ACCESS.replay.invoke(editor);
        } catch (ReflectiveOperationException failure) {
            return null;
        }
    }

    /** A missing or ambiguous row must never point at a different local bone or HUD channel. */
    public static int track(UIKeyframeSheet sheet) {
        if (sheet == null) return -1;
        int index = PovData.trackIndex(sheet.id);
        if (index >= 0 || sheet.channel == null) return index;
        return PovData.trackIndex(sheet.channel.getId());
    }

    public static int visible(List<UIKeyframeSheet> sheets, int track) {
        if (track < 0) return -1;
        int found = -1;
        for (int i = 0; i < sheets.size(); i++) {
            if (track(sheets.get(i)) != track) continue;
            if (found >= 0) return -1;
            found = i;
        }
        return found;
    }
}
