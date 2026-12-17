package mchorse.bbs_together.mixin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mchorse.bbs_mod.data.types.BaseType;
import mchorse.bbs_mod.data.types.MapType;
import mchorse.bbs_mod.film.Film;
import mchorse.bbs_mod.film.Recorder;
import mchorse.bbs_mod.film.replays.Replay;
import mchorse.bbs_mod.ui.film.UIFilmPanel;
import mchorse.bbs_mod.ui.framework.UIContext;
import mchorse.bbs_mod.ui.framework.elements.input.keyframes.UIKeyframeSheet;
import mchorse.bbs_mod.ui.framework.elements.input.keyframes.UIKeyframes;
import mchorse.bbs_mod.ui.framework.elements.input.keyframes.graphs.UIKeyframeDopeSheet;
import mchorse.bbs_mod.ui.utils.icons.Icons;
import mchorse.bbs_mod.utils.CollectionUtils;
import mchorse.bbs_mod.utils.colors.Colors;
import mchorse.bbs_mod.utils.keyframes.KeyframeChannel;
import mchorse.bbs_together.CameraKeyframeSync;
import mchorse.bbs_together.RecordingSyncGate;
import mchorse.bbs_together.FilmSnapshotClient;
import mchorse.bbs_together.ReplayIndexes;
import mchorse.bbs_together.ITogetherDopeSheet;
import mchorse.bbs_together.ITogetherReplaysEditor;
import mchorse.bbs_together.bbsop.BbsOpClientState;
import mchorse.bbs_together.compat.ClientCompat;
import mchorse.bbs_together.compat.PovEditorCompat;
import mchorse.bbs_together.locks.ClipLockClient;
import mchorse.bbs_together.network.CoopClient;
import mchorse.bbs_together.network.TogetherClientNetwork;
import mchorse.bbs_together.network.TogetherUndoSync;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Environment(value=EnvType.CLIENT)
@Mixin(value={UIFilmPanel.class}, remap=false)
public class UIFilmPanelMixin {
    @Unique
    private static final long TOGETHER_FS2_SELECTION_FLUSH_INTERVAL_MS = 250L;
    @Unique
    private List<Integer> together_fs2LastSelection = List.of();
    @Unique
    private long together_fs2LastSelectionSent;
    @Unique
    private int together_fs2LastReplayCursor = Integer.MIN_VALUE;
    @Unique
    private String together_fs2LastSentReplayFilmId = "";
    @Unique
    private int together_fs2LastSentReplayIndex = Integer.MIN_VALUE;

    /**
     * Keep a copy of the complete film the editor just received. Opening the same film again
     * can then be instant (see {@code FilmRepositoryMixin}); the server refresh still runs.
     */
    @Inject(method={"fill"}, at={@At(value="TAIL")}, remap=false)
    private void together_cacheFilm(Film film, CallbackInfo ci) {
        if (film == null || !TogetherClientNetwork.isConnected() || MinecraftClient.getInstance().isIntegratedServerRunning()) {
            return;
        }
        String id = film.getId();
        if (id == null || id.isEmpty() || TogetherClientNetwork.isCachedFilmLoad(id)) {
            return;
        }
        BaseType data = film.toData();
        if (data instanceof MapType) {
            TogetherClientNetwork.cacheFilmData(id, TogetherClientNetwork.filmBranch(id), data);
        }
    }

    @Inject(method="fillData", at=@At("TAIL"), remap=false)
    private void onFillData(CallbackInfo ci) {
        if (!TogetherClientNetwork.isConnected()) return;

        UIFilmPanel panel = (UIFilmPanel)(Object)this;
        Film film = panel.getData();
        String filmId = film == null ? "" : film.getId();
        TogetherClientNetwork.sendFilmSelection(filmId);
        if (filmId == null || filmId.isEmpty()) return;

        together_fs2AnnounceReplaySelection(panel, film, true);
        together_fs2ResetCursorBroadcastCache();
        if (!FilmSnapshotClient.consumeSmallReenterAppearJoinSuppressed(filmId)) {
            FilmSnapshotClient.sendFilmJoinRequest(filmId);
        }
    }

    @Inject(method="render", at=@At("HEAD"), remap=false)
    private void onRenderHead(UIContext context, CallbackInfo ci) {
        UIFilmPanel panel = (UIFilmPanel)(Object)this;
        if (!TogetherClientNetwork.isConnected() || panel.getData() == null) return;

        float frameDelta = ClientCompat.frameDelta(MinecraftClient.getInstance());
        for (TogetherClientNetwork.CursorPosition cursor : TogetherClientNetwork.playerCursors.values()) {
            cursor.interpolate(frameDelta);
        }
        if (CameraKeyframeSync.hasCameraKeyframeEditor(panel)) {
            CameraKeyframeSync.setCameraKeyframeHighlights(panel);
            return;
        }
        var timeline = PovEditorCompat.timeline(panel);
        if (timeline != null && timeline.view != null && timeline.view.getGraph() instanceof UIKeyframeDopeSheet sheet
            && sheet instanceof ITogetherDopeSheet highlights) {
            highlights.together_setExternalHighlights(together_fs2BuildHighlights(panel, sheet));
        }
    }

    @Inject(method="render", at=@At("TAIL"), remap=false)
    private void onRenderTail(UIContext context, CallbackInfo ci) {
        UIFilmPanel panel = (UIFilmPanel)(Object)this;
        Film film = panel.getData();
        if (!TogetherClientNetwork.isConnected() || film == null) return;

        TogetherClientNetwork.flushPendingCursor();
        ClipLockClient.syncEditSession(film, CameraKeyframeSync.openKeyframeClipIndex(panel));
        together_fs2AnnounceReplaySelection(panel, film, false);
        if (CameraKeyframeSync.hasCameraKeyframeEditor(panel)) {
            CameraKeyframeSync.setCameraKeyframeHighlights(panel);
            CameraKeyframeSync.sendCameraKeyframeCursor(panel, context);
            CameraKeyframeSync.renderCameraKeyframeCursors(panel, context);
            CameraKeyframeSync.renderCameraKeyframePlayheads(panel, context);
            return;
        }

        int editorType = PovEditorCompat.editorType(panel);
        if (editorType != PovEditorCompat.EDITOR && (panel.replayEditor == null || !panel.replayEditor.isVisible())) return;

        var timeline = PovEditorCompat.timeline(panel);
        if (timeline == null || timeline.view == null || !(timeline.view.getGraph() instanceof UIKeyframeDopeSheet sheet)) {
            // POV actions have no keyframe rows. Clear the last selection once on entry.
            if (editorType == PovEditorCompat.EDITOR && this.together_fs2LastSelectionSent != 0L) {
                TogetherClientNetwork.sendCursorPosition(film.getId(), editorType, -1F, -1F, List.of(), panel.getCursor());
                together_fs2ResetCursorBroadcastCache();
            }
            return;
        }
        together_fs2RenderRemoteCursors(panel, context, sheet, timeline.view);
        List<Integer> selection = together_fs2EncodeSelection(panel, sheet);
        float[] position = together_fs2TickRowFromKeyframes(panel, timeline.view, sheet, context.mouseX, context.mouseY);
        long now = System.currentTimeMillis();
        int playhead = panel.getCursor();
        long interval = position == null ? TOGETHER_FS2_SELECTION_FLUSH_INTERVAL_MS : 33L;
        if (playhead == this.together_fs2LastReplayCursor && selection.equals(this.together_fs2LastSelection)
            && now - this.together_fs2LastSelectionSent < interval) {
            return;
        }
        float tick = position == null ? -1F : position[0];
        float row = position == null ? -1F : position[1];
        TogetherClientNetwork.sendCursorPosition(film.getId(), editorType, tick, row, selection, playhead);
        this.together_fs2LastSelection = selection;
        this.together_fs2LastSelectionSent = now;
        this.together_fs2LastReplayCursor = playhead;
    }

    // Preserve the flight reset that BBS performs when the panel closes.
    @Inject(method={"toggleFlight"}, at={@At(value="HEAD")}, cancellable=true, remap=false)
    private void together$blockToggleFlight(CallbackInfo ci) {
        if (!BbsOpClientState.canEdit("film")) {
            ci.cancel();
        }
    }

    @Inject(method={"dupeData"}, at={@At(value="TAIL")}, remap=false)
    private void onDupeData(String name, CallbackInfo ci) {
        if (!TogetherClientNetwork.isConnected()) {
            return;
        }
        UIFilmPanel self = (UIFilmPanel)(Object)this;
        if (self.getData() == null) {
            return;
        }
        TogetherClientNetwork.sendFilmSaveSync(self.getData().getId(), self.getData());
        TogetherClientNetwork.sendFilmListChanged();
    }

    @Inject(method={"pickUpRecording"}, at={@At(value="HEAD")}, cancellable=true, remap=false)
    private void together$guardPickUpRecording(CallbackInfo ci) {
        /* A coop take only ends when the member stops it or hands it in. */
        if (CoopClient.isInSession() || ((UIFilmPanel)(Object)this).getData() == null) {
            ci.cancel();
        }
    }

    @Inject(method={"applyRecordedKeyframes"}, at={@At(value="HEAD")}, cancellable=true, remap=false)
    private void together$guardApplyRecordedKeyframes(Recorder recorder, Film film, CallbackInfo ci) {
        // The open panel may belong to a different film than the cooperative take.
        if (film == null || (CoopClient.isInSession()
            && !film.getId().equals(CoopClient.room.filmId))) {
            if (CoopClient.isCoopTakeActive()) {
                CoopClient.sendTakeDirect(recorder);
            }
            ci.cancel();
        }
    }

    @Inject(method={"applyRecordedKeyframes"}, at={@At(value="TAIL")}, remap=false)
    private void onApplyRecordedKeyframes(Recorder recorder, Film film, CallbackInfo callbackInfo) {
        if (recorder == null || recorder.hasNotStarted()) {
            return;
        }
        if (!TogetherClientNetwork.recordingSessionActive) {
            return;
        }
        RecordingSyncGate.sendRecordingFinished(film, recorder);
    }

    @Inject(method={"applyRecordedKeyframes"}, at={@At(value="TAIL")}, remap=false)
    private void onApplyRecordedKeyframesSyncReplay(Recorder recorder, Film film, CallbackInfo ci) {
        // The server merges cooperative takes as a single recording.
        if (CoopClient.isInSession() || !TogetherClientNetwork.isConnected() || film == null || recorder == null) return;

        Replay replay = CollectionUtils.getSafe(film.replays.getList(), recorder.exception);
        if (replay == null) return;

        String filmId = film.getId();
        String index = String.valueOf(recorder.exception);
        TogetherClientNetwork.stripRecordingCommands(replay);
        for (KeyframeChannel<?> channel : replay.keyframes.getChannels()) {
            if (channel.isEmpty()) continue;
            List<String> path = List.of("replays", index, "keyframes", channel.getId());
            TogetherClientNetwork.sendSyncDataWithPath(filmId, path, channel);
        }
        if (replay.properties != null && replay.properties.tracks != null) {
            for (var entry : replay.properties.tracks.entrySet()) {
                KeyframeChannel<?> channel = entry.getValue();
                if (channel.isEmpty()) continue;
                List<String> path = List.of("replays", index, "properties", entry.getKey().toKey());
                TogetherClientNetwork.sendSyncDataWithPath(filmId, path, channel);
            }
        }
        TogetherClientNetwork.recordingSessionActive = false;
    }

    @Inject(method="receiveActions", at=@At(value="INVOKE", target="Lmchorse/bbs_mod/ui/film/UIFilmPanel;save()V", remap=false), remap=false)
    private void onReceiveActions(String filmId, int replayIndex, int tick, BaseType data, CallbackInfo ci) {
        Film film = ((UIFilmPanel)(Object)this).getData();
        if (film == null || filmId == null || !filmId.equals(film.getId())) return;

        Replay replay = CollectionUtils.getSafe(film.replays.getList(), replayIndex);
        if (replay == null || replay.actions == null) return;

        MapType recorded = new MapType();
        recorded.put("actions", replay.actions.toData());
        RecordingSyncGate.sendRecordingFinishedData(filmId, replayIndex, recorded);
    }

    @Inject(method={"undo"}, at={@At(value="TAIL")}, remap=false)
    private void onUndo(CallbackInfo ci) {
        TogetherUndoSync.broadcast((UIFilmPanel)(Object)this, false);
    }

    @Inject(method={"redo"}, at={@At(value="TAIL")}, remap=false)
    private void onRedo(CallbackInfo ci) {
        TogetherUndoSync.broadcast((UIFilmPanel)(Object)this, true);
    }

    @Unique
    private void together_fs2AnnounceReplaySelection(UIFilmPanel panel, Film film, boolean force) {
        int index = ReplayIndexes.identityReplayIndex(film.replays.getList(), PovEditorCompat.replay(panel));
        if (index < 0) return;

        String filmId = film.getId();
        if (!force && index == this.together_fs2LastSentReplayIndex && filmId.equals(this.together_fs2LastSentReplayFilmId)) {
            return;
        }
        TogetherClientNetwork.sendReplaySelection(filmId, index);
        this.together_fs2LastSentReplayFilmId = filmId;
        this.together_fs2LastSentReplayIndex = index;
    }

    @Unique
    private void together_fs2ResetCursorBroadcastCache() {
        this.together_fs2LastSelection = List.of();
        this.together_fs2LastSelectionSent = 0L;
        this.together_fs2LastReplayCursor = Integer.MIN_VALUE;
    }

    @Unique
    private static List<Integer> together_fs2EncodeSelection(UIFilmPanel panel, UIKeyframeDopeSheet timeline) {
        List<Integer> selection = new ArrayList<>();
        List<UIKeyframeSheet> sheets = timeline.getSheets();
        for (int row = 0; row < sheets.size(); row++) {
            UIKeyframeSheet sheet = sheets.get(row);
            if (sheet.selection == null || sheet.selection.getIndices().isEmpty()) continue;
            int track = together_fs2AllSheetIndex(panel, sheets, row);
            if (track < 0) continue;
            // Pack the unfiltered track and the keyframe index into 16 bits each.
            for (int index : sheet.selection.getIndices()) {
                selection.add((track << 16) | (index & 0xFFFF));
            }
        }
        return selection;
    }

    @Unique
    private static Map<Integer, Integer> together_fs2BuildHighlights(UIFilmPanel panel, UIKeyframeDopeSheet timeline) {
        Map<Integer, Integer> highlights = new HashMap<>();
        Film film = panel.getData();
        if (TogetherClientNetwork.playerCursors.isEmpty() || film == null) return highlights;

        int replayIndex = ReplayIndexes.identityReplayIndex(film.replays.getList(), PovEditorCompat.replay(panel));
        if (replayIndex < 0) return highlights;

        int editorType = PovEditorCompat.editorType(panel);
        Map<Integer, List<UUID>> selections = TogetherClientNetwork.replaySelections.get(film.getId());
        List<UIKeyframeSheet> sheets = timeline.getSheets();
        for (var entry : TogetherClientNetwork.playerCursors.entrySet()) {
            UUID player = entry.getKey();
            TogetherClientNetwork.CursorPosition cursor = entry.getValue();
            if (cursor.selectedIndices.isEmpty() || !CameraKeyframeSync.editorTypesMatch(editorType, cursor.editorType)
                || !CameraKeyframeSync.shouldUseReplaySelectionFilter(selections, replayIndex, player)) continue;

            Integer color = TogetherClientNetwork.playerColors.get(player);
            if (color == null) continue;
            int highlight = Colors.setA(color | 0xFF000000, 0.55F);
            for (int selection : cursor.selectedIndices) {
                int row = together_fs2VisibleSheetIndex(panel, sheets, selection >>> 16);
                if (row < 0 || row >= sheets.size()) continue;
                highlights.put((row << 16) | (selection & 0xFFFF), highlight);
            }
        }
        return highlights;
    }

    @Unique
    private static float[] together_fs2TickRowFromKeyframes(UIFilmPanel panel, UIKeyframes view,
                                                           UIKeyframeDopeSheet timeline, int mouseX, int mouseY) {
        var area = view.graphArea == null ? view.area : view.graphArea;
        if (!area.isInside(mouseX, mouseY)) return null;
        UIKeyframeSheet sheet = timeline.getSheet(mouseY);
        if (sheet == null) return null;

        List<UIKeyframeSheet> sheets = timeline.getSheets();
        int row = sheets.indexOf(sheet);
        int track = together_fs2AllSheetIndex(panel, sheets, row);
        if (track < 0) return null;
        float offset = (mouseY - timeline.getDopeSheetY(row)) / (float) timeline.getTrackHeight();
        return new float[]{(float) view.fromGraphX(mouseX), track + Math.max(0F, Math.min(0.999F, offset))};
    }

    @Unique
    private static void together_fs2RenderRemoteCursors(UIFilmPanel panel, UIContext context,
                                                       UIKeyframeDopeSheet timeline, UIKeyframes view) {
        Film film = panel.getData();
        if (TogetherClientNetwork.playerCursors.isEmpty() || film == null) return;

        int replayIndex = ReplayIndexes.identityReplayIndex(film.replays.getList(), PovEditorCompat.replay(panel));
        if (replayIndex < 0) return;

        Map<Integer, List<UUID>> selections = TogetherClientNetwork.replaySelections.get(film.getId());
        int editorType = PovEditorCompat.editorType(panel);
        List<UIKeyframeSheet> sheets = timeline.getSheets();
        for (var entry : TogetherClientNetwork.playerCursors.entrySet()) {
            UUID player = entry.getKey();
            TogetherClientNetwork.CursorPosition cursor = entry.getValue();
            if (CameraKeyframeSync.isLocalPlayer(player) || cursor.currentTick < 0F || cursor.currentRow < 0F
                || !CameraKeyframeSync.editorTypesMatch(editorType, cursor.editorType)
                || !CameraKeyframeSync.shouldUseReplaySelectionFilter(selections, replayIndex, player)) continue;

            int track = (int) cursor.currentRow;
            int row = together_fs2VisibleSheetIndex(panel, sheets, track);
            if (row < 0) continue;
            float offset = cursor.currentRow - track;
            int[] position = CameraKeyframeSync.screenFromKeyframes(view, timeline, cursor.currentTick, row + offset);
            if (position == null) continue;

            int color = TogetherClientNetwork.playerColors.getOrDefault(player, 0xFFFFFF) | 0xFF000000;
            context.batcher.icon(Icons.CURSOR, color, position[0], position[1]);
        }
    }

    @Unique
    private static int together_fs2VisibleSheetIndex(UIFilmPanel panel, List<UIKeyframeSheet> sheets, int track) {
        if (track < 0) return -1;
        if (PovEditorCompat.editorType(panel) == PovEditorCompat.EDITOR) {
            return PovEditorCompat.visible(sheets, track);
        }
        if (!(panel.replayEditor instanceof ITogetherReplaysEditor editor)) return track;
        List<String> allIds = editor.together_getAllSheetIds();
        if (allIds == null || track >= allIds.size()) return -1;
        String key = allIds.get(track);
        for (int row = 0; row < sheets.size(); row++) {
            if (key.equals(ITogetherReplaysEditor.sheetKey(sheets.get(row)))) return row;
        }
        return -1;
    }

    @Unique
    private static int together_fs2AllSheetIndex(UIFilmPanel panel, List<UIKeyframeSheet> sheets, int row) {
        if (row < 0 || row >= sheets.size()) return -1;
        if (PovEditorCompat.editorType(panel) == PovEditorCompat.EDITOR) {
            int track = PovEditorCompat.track(sheets.get(row));
            return PovEditorCompat.visible(sheets, track) == row ? track : -1;
        }
        if (!(panel.replayEditor instanceof ITogetherReplaysEditor editor)) return row;
        List<String> allIds = editor.together_getAllSheetIds();
        return allIds == null ? row : allIds.indexOf(ITogetherReplaysEditor.sheetKey(sheets.get(row)));
    }
}
