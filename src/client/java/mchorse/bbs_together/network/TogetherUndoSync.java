package mchorse.bbs_together.network;

import java.util.ArrayList;
import java.util.List;
import mchorse.bbs_mod.data.types.BaseType;
import mchorse.bbs_mod.film.Film;
import mchorse.bbs_mod.settings.values.base.BaseValue;
import mchorse.bbs_mod.ui.film.UIFilmPanel;
import mchorse.bbs_mod.ui.film.utils.undo.ValueChangeUndo;
import mchorse.bbs_mod.utils.undo.CompoundUndo;
import mchorse.bbs_mod.utils.undo.IUndo;
import mchorse.bbs_together.UndoPathResolver;

/** Include the expected state so undo cannot overwrite another editor's newer changes. */
public final class TogetherUndoSync {
    private TogetherUndoSync() {
    }

    public static void broadcast(UIFilmPanel panel, boolean redo) {
        if (!TogetherClientNetwork.isConnected() || panel.getData() == null || panel.getUndoHandler() == null) {
            return;
        }
        var manager = panel.getUndoHandler().getUndoManager();
        int index = manager.getCurrentUndoIndex() + (redo ? 0 : 1);
        if (index < 0 || index >= manager.getUndos().size()) return;

        IUndo<?> entry = manager.getUndos().get(index);
        List<? extends IUndo<?>> changes = entry instanceof CompoundUndo<?> group ? group.getUndos() : List.of(entry);
        Film film = panel.getData();
        String filmId = film.getId();
        List<TogetherClientNetwork.UndoChangePayload> payloads = new ArrayList<>();
        List<BaseValue> claimed = new ArrayList<>();
        for (IUndo<?> undo : changes) {
            if (!(undo instanceof ValueChangeUndo change)) continue;
            BaseType data = redo ? change.newValue : change.oldValue;
            BaseType expected = redo ? change.oldValue : change.newValue;
            if (data == null || expected == null) continue;

            List<String> path = FilmSyncMetadata.relativePath(filmId, change.name.strings);
            BaseValue value = UndoPathResolver.resolve(film, path);
            if (value != null && TogetherEditSyncQueue.contains(value)) {
                if (FilmSyncMetadata.tracked(path)) {
                    TogetherClientNetwork.sendSyncDataPayload(filmId, path, expected);
                }
                claimed.add(value);
            }
            payloads.add(new TogetherClientNetwork.UndoChangePayload(path, data, expected));
        }
        TogetherEditSyncQueue.removeAll(claimed);
        TogetherClientNetwork.sendUndoSync(filmId, payloads);
    }
}
