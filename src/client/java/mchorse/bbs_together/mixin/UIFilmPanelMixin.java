package mchorse.bbs_together.mixin;

import mchorse.bbs_together.compat.ClientCompat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mchorse.bbs_mod.data.types.BaseType;
import mchorse.bbs_mod.data.types.MapType;
import mchorse.bbs_mod.film.Film;
import mchorse.bbs_mod.film.Recorder;
import mchorse.bbs_mod.film.replays.Replay;
import mchorse.bbs_mod.film.replays.tracks.TrackId;
import mchorse.bbs_mod.settings.values.base.BaseValue;
import mchorse.bbs_mod.ui.film.UIClips;
import mchorse.bbs_mod.ui.film.UIFilmPanel;
import mchorse.bbs_mod.ui.framework.UIContext;
import mchorse.bbs_mod.ui.framework.elements.input.keyframes.UIKeyframeSheet;
import mchorse.bbs_mod.ui.framework.elements.input.keyframes.UIKeyframes;
import mchorse.bbs_mod.ui.framework.elements.input.keyframes.graphs.IUIKeyframeGraph;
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
import mchorse.bbs_together.locks.ClipLockClient;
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

/**
 * All UIFilmPanel injections in one class: collaboration cursor/selection sync, undo/redo
 * broadcast, film appearance/join sync, recording sync, film CRUD broadcast and the
 * read-only (level 0) flight lock. Handler declaration order below mirrors the previous
 * cross-class application order (same-config mixins applied in json listing order).
 */
@Environment(value=EnvType.CLIENT)
@Mixin(value={UIFilmPanel.class}, remap=false)
public class UIFilmPanelMixin {
    @Unique
    private static final long TOGETHER_FS2_SELECTION_FLUSH_INTERVAL_MS = 250L;
    @Unique
    private List<Integer> together_fs2LastSelection = Collections.emptyList();
    @Unique
    private long together_fs2LastSelectionSent;
    @Unique
    private int together_fs2LastReplayCursor = Integer.MIN_VALUE;
    @Unique
    private long together_fs2LastReplayCursorSent;
    @Unique
    private String together_fs2LastSentReplayFilmId = "";
    @Unique
    private int together_fs2LastSentReplayIndex = Integer.MIN_VALUE;
    @Unique
    private String together_fs2LastJoinFilmId = "";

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

    @Inject(method={"fillData"}, at={@At(value="TAIL")}, remap=false)
    private void onFillData(CallbackInfo ci) {
        int idx;
        Replay replay;
        if (!TogetherClientNetwork.isConnected()) {
            return;
        }
        UIFilmPanel self = (UIFilmPanel)(Object)this;
        Film data = (Film)self.getData();
        TogetherClientNetwork.sendFilmSelection(data != null ? data.getId() : "");
        if (data != null && (replay = self.replayEditor.getReplay()) != null && (idx = ReplayIndexes.identityReplayIndex(data.replays.getList(), replay)) >= 0) {
            TogetherClientNetwork.sendReplaySelection(data.getId(), idx);
        }
    }

    @Inject(method={"fillData"}, at={@At(value="TAIL")}, remap=false)
    private void togetherOnAppear(CallbackInfo callbackInfo) {
        if (!TogetherClientNetwork.isConnected()) {
            return;
        }
        UIFilmPanel uIFilmPanel = (UIFilmPanel)(Object)this;
        if (uIFilmPanel.getData() == null) {
            return;
        }
        Film film = (Film)uIFilmPanel.getData();
        String string = film.getId();
        if (string == null || string.isEmpty()) {
            return;
        }
        TogetherClientNetwork.sendFilmSelection(string);
        this.together_fs2AnnounceReplaySelection(uIFilmPanel, film, true);
        this.together_fs2ResetCursorBroadcastCache();
        this.together_fs2LastJoinFilmId = string;
        if (!FilmSnapshotClient.consumeSmallReenterAppearJoinSuppressed(string)) {
            FilmSnapshotClient.sendFilmJoinRequest(string);
        }
    }

    @Inject(method={"fillData"}, at={@At(value="TAIL")}, remap=false)
    private void togetherOnJoinFilm(CallbackInfo callbackInfo) {
        if (!TogetherClientNetwork.isConnected()) {
            return;
        }
        UIFilmPanel uIFilmPanel = (UIFilmPanel)(Object)this;
        if (uIFilmPanel.getData() == null) {
            return;
        }
        String string = ((Film)uIFilmPanel.getData()).getId();
        if (string == null || string.isEmpty() || string.equals(this.together_fs2LastJoinFilmId)) {
            return;
        }
        this.together_fs2LastJoinFilmId = string;
        FilmSnapshotClient.sendFilmJoinRequest(string);
    }

    @Inject(method={"render"}, at={@At(value="HEAD")}, remap=false)
    private void onRenderHead(UIContext context, CallbackInfo ci) {
        UIFilmPanel self = (UIFilmPanel)(Object)this;
        if (!TogetherClientNetwork.isConnected()) {
            return;
        }
        if (self.getData() == null) {
            return;
        }
        float frameDelta = ClientCompat.frameDelta(MinecraftClient.getInstance());
        for (TogetherClientNetwork.CursorPosition pos : TogetherClientNetwork.playerCursors.values()) {
            pos.interpolate(frameDelta);
        }
    }

    @Inject(method={"render"}, at={@At(value="HEAD")}, remap=false)
    private void together_fs2RenderHead(UIContext uIContext, CallbackInfo callbackInfo) {
        UIFilmPanel uIFilmPanel = (UIFilmPanel)(Object)this;
        if (TogetherClientNetwork.isConnected() && uIFilmPanel.getData() != null && CameraKeyframeSync.hasCameraKeyframeEditor(uIFilmPanel)) {
            CameraKeyframeSync.setCameraKeyframeHighlights(uIFilmPanel);
            return;
        }
        UIKeyframeDopeSheet uIKeyframeDopeSheet = together_fs2GetDopeSheet(uIFilmPanel);
        if (uIKeyframeDopeSheet == null || !(uIKeyframeDopeSheet instanceof ITogetherDopeSheet)) {
            return;
        }
        ITogetherDopeSheet iTogetherDopeSheet = (ITogetherDopeSheet)uIKeyframeDopeSheet;
        iTogetherDopeSheet.together_setExternalHighlights(together_fs2BuildHighlights(uIFilmPanel, uIKeyframeDopeSheet));
    }

    @Inject(method={"render"}, at={@At(value="TAIL")}, remap=false)
    private void onRenderTail(UIContext context, CallbackInfo ci) {
        IUIKeyframeGraph iUIKeyframeGraph;
        UIFilmPanel self = (UIFilmPanel)(Object)this;
        if (!TogetherClientNetwork.isConnected()) {
            return;
        }
        if (self.getData() == null) {
            return;
        }
        TogetherClientNetwork.flushPendingCursor();
        /* Keep the automatic edit lock on the clip whose keyframe editor is open. */
        ClipLockClient.syncEditSession((Film)self.getData(), CameraKeyframeSync.openKeyframeClipIndex(self));
        /* Cursor broadcasting and remote drawing live in together_fs2RenderTail below. The older
         * copy of that chain that ran here sent a second, differently rounded position for the
         * same player and painted the cursor again, which is why two heads could appear on one
         * row. There is exactly one owner of the cursor wire now. */
    }

    @Inject(method={"render"}, at={@At(value="TAIL")}, remap=false)
    private void together_fs2RenderTail(UIContext uIContext, CallbackInfo callbackInfo) {
        boolean bl;
        UIFilmPanel uIFilmPanel = (UIFilmPanel)(Object)this;
        if (!TogetherClientNetwork.isConnected()) {
            return;
        }
        if (uIFilmPanel.getData() == null) {
            return;
        }
        this.together_fs2SendCurrentReplaySelection(uIFilmPanel);
        if (CameraKeyframeSync.hasCameraKeyframeEditor(uIFilmPanel)) {
            CameraKeyframeSync.setCameraKeyframeHighlights(uIFilmPanel);
            CameraKeyframeSync.sendCameraKeyframeCursor(uIFilmPanel, uIContext);
            CameraKeyframeSync.renderCameraKeyframeCursors(uIFilmPanel, uIContext);
            CameraKeyframeSync.renderCameraKeyframePlayheads(uIFilmPanel, uIContext);
            return;
        }
        if (uIFilmPanel.replayEditor == null || !uIFilmPanel.replayEditor.isVisible()) {
            return;
        }
        UIKeyframeDopeSheet uIKeyframeDopeSheet = together_fs2GetDopeSheet(uIFilmPanel);
        if (uIKeyframeDopeSheet == null) {
            return;
        }
        together_fs2RenderRemoteCursors(uIFilmPanel, uIContext, uIKeyframeDopeSheet);
        List<Integer> list = together_fs2EncodeSelection(uIFilmPanel, uIKeyframeDopeSheet);
        float[] fArray = together_fs2TickRowFromKeyframes(uIFilmPanel, uIFilmPanel.replayEditor.keyframeEditor.view, uIKeyframeDopeSheet, uIContext.mouseX, uIContext.mouseY);
        boolean bl2 = fArray != null;
        long l = System.currentTimeMillis();
        int n = uIFilmPanel.getCursor();
        boolean bl3 = n != this.together_fs2LastReplayCursor;
        boolean bl4 = bl = !list.equals(this.together_fs2LastSelection);
        if (!(bl2 || bl || bl3 || l - this.together_fs2LastSelectionSent >= TOGETHER_FS2_SELECTION_FLUSH_INTERVAL_MS)) {
            return;
        }
        if (!bl && !bl3 && l - this.together_fs2LastSelectionSent < 33L) {
            return;
        }
        float f = -1.0f;
        float f2 = -1.0f;
        if (bl2) {
            f = fArray[0];
            f2 = fArray[1];
        }
        String string = ((Film)uIFilmPanel.getData()).getId();
        TogetherClientNetwork.sendCursorPosition(string, CameraKeyframeSync.replayEditorType(uIFilmPanel.replayEditor), f, f2, list, n);
        this.together_fs2LastSelection = new ArrayList<Integer>(list);
        this.together_fs2LastSelectionSent = l;
        this.together_fs2LastReplayCursor = n;
        this.together_fs2LastReplayCursorSent = l;
    }

    /* Read-only lock: a level-0 player cannot toggle camera flight. setFlight(false) on panel
     * close is left alone (that's cleanup), only the user-initiated toggle is blocked. */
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
        TogetherClientNetwork.sendFilmSaveSync(((Film)self.getData()).getId(), (Film)self.getData());
        TogetherClientNetwork.sendFilmListChanged();
    }

    /* Coop recording guards. BBS's film panel stops whatever take is running the moment
     * the dashboard opens (pickUpRecording, an onOpen hook) and applies it to this panel's
     * film — which during a cooperative take would kill it behind the member's back, and
     * NPE-crash when the panel has no film loaded. */

    @Inject(method={"pickUpRecording"}, at={@At(value="HEAD")}, cancellable=true, remap=false)
    private void together$guardPickUpRecording(CallbackInfo ci) {
        /* A coop take only ends when the member stops it or hands it in. */
        if (mchorse.bbs_together.network.CoopClient.isInSession() || ((UIFilmPanel)(Object)this).getData() == null) {
            ci.cancel();
        }
    }

    @Inject(method={"applyRecordedKeyframes"}, at={@At(value="HEAD")}, cancellable=true, remap=false)
    private void together$guardApplyRecordedKeyframes(Recorder recorder, Film film, CallbackInfo ci) {
        /* The take belongs to the coop session's film: when this panel holds nothing or a
         * different film, deliver it directly instead of dropping or misplacing it
         * (vanilla would also NPE on the null film). */
        if (film == null || (mchorse.bbs_together.network.CoopClient.isInSession()
            && !film.getId().equals(mchorse.bbs_together.network.CoopClient.room.filmId))) {
            if (mchorse.bbs_together.network.CoopClient.isCoopTakeActive()) {
                mchorse.bbs_together.network.CoopClient.sendTakeDirect(recorder);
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
        /* Coop takes travel to the server exclusively through RECORDING_FINISHED; the
         * per-channel sync below would only race the server-side merge (and is refused
         * there anyway while the session lock holds). */
        if (mchorse.bbs_together.network.CoopClient.isInSession()) {
            return;
        }
        if (!TogetherClientNetwork.isConnected()) {
            return;
        }
        if (film == null) {
            return;
        }
        int replayIdx = recorder.exception;
        Replay replay = (Replay)CollectionUtils.getSafe((List)film.replays.getList(), (int)replayIdx);
        if (replay == null) {
            return;
        }
        String filmId = film.getId();
        String idxStr = String.valueOf(replayIdx);
        TogetherClientNetwork.stripRecordingCommands(replay);
        List<String> kfBase = Arrays.asList("replays", idxStr, "keyframes");
        for (KeyframeChannel ch : replay.keyframes.getChannels()) {
            if (ch.isEmpty()) continue;
            ArrayList<String> path = new ArrayList<String>(kfBase);
            path.add(ch.getId());
            TogetherClientNetwork.sendSyncDataWithPath(filmId, path, (BaseValue)ch);
        }
        if (replay.properties != null && replay.properties.tracks != null) {
            List<String> propBase = Arrays.asList("replays", idxStr, "properties");
            for (Map.Entry<TrackId, KeyframeChannel> entry : replay.properties.tracks.entrySet()) {
                KeyframeChannel ch = entry.getValue();
                if (ch.isEmpty()) continue;
                ArrayList<String> path = new ArrayList<String>(propBase);
                path.add(entry.getKey().toKey());
                TogetherClientNetwork.sendSyncDataWithPath(filmId, path, (BaseValue)ch);
            }
        }
        TogetherClientNetwork.recordingSessionActive = false;
    }

    @Inject(method={"receiveActions"}, at={@At(value="INVOKE", target="Lmchorse/bbs_mod/ui/film/UIFilmPanel;save()V", remap=false)}, remap=false)
    private void onReceiveActions(String string, int n, int n2, BaseType baseType, CallbackInfo callbackInfo) {
        UIFilmPanel uIFilmPanel = (UIFilmPanel)(Object)this;
        Film film = (Film)uIFilmPanel.getData();
        if (film == null || string == null || !string.equals(film.getId())) {
            return;
        }
        List list = film.replays.getList();
        if (n < 0 || n >= list.size()) {
            return;
        }
        Replay replay = (Replay)list.get(n);
        if (replay == null || replay.actions == null) {
            return;
        }
        MapType mapType = new MapType();
        mapType.put("actions", replay.actions.toData());
        RecordingSyncGate.sendRecordingFinishedData(string, n, (BaseType)mapType);
    }

    @Inject(method={"undo"}, at={@At(value="TAIL")}, remap=false)
    private void onUndo(CallbackInfo ci) {
        TogetherUndoSync.broadcast((UIFilmPanel)(Object)this, false);
    }

    @Inject(method={"redo"}, at={@At(value="TAIL")}, remap=false)
    private void onRedo(CallbackInfo ci) {
        TogetherUndoSync.broadcast((UIFilmPanel)(Object)this, true);
    }

    /* ---- cursor / playhead sync helpers (legacy paths, gated by CameraKeyframeSync) ---- */

    @Unique
    private float[] together_tickRowFromClips(UIClips clips, int mx, int my) {
        if (!clips.area.isInside(mx, my)) {
            return null;
        }
        float tick = (float)clips.fromGraphX(mx);
        int layer = clips.fromLayerY(my);
        if (layer < 0) {
            layer = 0;
        }
        int rowTop = clips.toLayerY(layer);
        float frac = Math.max(0.0f, Math.min(0.999f, (float)(my - rowTop) / 20.0f));
        return new float[]{tick, (float)layer + frac};
    }

    /* ---- FS2 keyframe collaboration helpers ------------------------------------------- */

    @Unique
    private void together_fs2SendCurrentReplaySelection(UIFilmPanel uIFilmPanel) {
        if (uIFilmPanel.replayEditor == null || uIFilmPanel.getData() == null) {
            return;
        }
        Film film = (Film)uIFilmPanel.getData();
        this.together_fs2AnnounceReplaySelection(uIFilmPanel, film, false);
    }

    @Unique
    private void together_fs2AnnounceReplaySelection(UIFilmPanel uIFilmPanel, Film film, boolean bl) {
        Replay replay = uIFilmPanel.replayEditor.getReplay();
        int n = ReplayIndexes.identityReplayIndex(film.replays.getList(), replay);
        String string = film.getId();
        if (n < 0 || !bl && string.equals(this.together_fs2LastSentReplayFilmId) && n == this.together_fs2LastSentReplayIndex) {
            return;
        }
        TogetherClientNetwork.sendReplaySelection(string, n);
        this.together_fs2LastSentReplayFilmId = string;
        this.together_fs2LastSentReplayIndex = n;
    }

    @Unique
    private void together_fs2ResetCursorBroadcastCache() {
        this.together_fs2LastSelection = Collections.emptyList();
        this.together_fs2LastSelectionSent = 0L;
        this.together_fs2LastReplayCursor = Integer.MIN_VALUE;
        this.together_fs2LastReplayCursorSent = 0L;
    }

    @Unique
    private static UIKeyframeDopeSheet together_fs2GetDopeSheet(UIFilmPanel uIFilmPanel) {
        UIKeyframeDopeSheet uIKeyframeDopeSheet;
        if (!TogetherClientNetwork.isConnected() || uIFilmPanel.getData() == null || uIFilmPanel.replayEditor == null || uIFilmPanel.replayEditor.keyframeEditor == null || uIFilmPanel.replayEditor.keyframeEditor.view == null) {
            return null;
        }
        IUIKeyframeGraph iUIKeyframeGraph = uIFilmPanel.replayEditor.keyframeEditor.view.getGraph();
        return iUIKeyframeGraph instanceof UIKeyframeDopeSheet ? (uIKeyframeDopeSheet = (UIKeyframeDopeSheet)iUIKeyframeGraph) : null;
    }

    @Unique
    private static List<Integer> together_fs2EncodeSelection(UIFilmPanel uIFilmPanel, UIKeyframeDopeSheet uIKeyframeDopeSheet) {
        ArrayList<Integer> arrayList = new ArrayList<Integer>();
        List list = uIKeyframeDopeSheet.getSheets();
        for (int i = 0; i < list.size(); ++i) {
            UIKeyframeSheet uIKeyframeSheet = (UIKeyframeSheet)list.get(i);
            if (uIKeyframeSheet.selection == null || uIKeyframeSheet.selection.getIndices().isEmpty()) continue;
            for (Integer n : uIKeyframeSheet.selection.getIndices()) {
                int n2 = together_fs2AllSheetIndex(uIFilmPanel, list, i);
                if (n2 < 0) continue;
                arrayList.add(n2 << 16 | n & 0xFFFF);
            }
        }
        return arrayList;
    }

    @Unique
    private static Map<Integer, Integer> together_fs2BuildHighlights(UIFilmPanel uIFilmPanel, UIKeyframeDopeSheet uIKeyframeDopeSheet) {
        HashMap<Integer, Integer> hashMap = new HashMap<Integer, Integer>();
        if (TogetherClientNetwork.playerCursors.isEmpty() || uIFilmPanel.getData() == null) {
            return hashMap;
        }
        Replay replay = uIFilmPanel.replayEditor.getReplay();
        int n3 = ReplayIndexes.identityReplayIndex(((Film)uIFilmPanel.getData()).replays.getList(), replay);
        if (n3 < 0) {
            return hashMap;
        }
        String string = ((Film)uIFilmPanel.getData()).getId();
        Map<Integer, List<UUID>> map = TogetherClientNetwork.replaySelections.get(string);
        List list = uIKeyframeDopeSheet.getSheets();
        for (Map.Entry<UUID, TogetherClientNetwork.CursorPosition> entry : TogetherClientNetwork.playerCursors.entrySet()) {
            Integer n4;
            TogetherClientNetwork.CursorPosition cursorPosition = entry.getValue();
            if (!CameraKeyframeSync.editorTypesMatch(CameraKeyframeSync.replayEditorType(uIFilmPanel.replayEditor), cursorPosition.editorType) || cursorPosition.selectedIndices.isEmpty() || !CameraKeyframeSync.shouldUseReplaySelectionFilter(map, n3, entry.getKey()) || (n4 = TogetherClientNetwork.playerColors.get(entry.getKey())) == null) continue;
            int n5 = Colors.setA((int)(n4 | 0xFF000000), (float)0.55f);
            for (Integer n6 : cursorPosition.selectedIndices) {
                int n7 = together_fs2VisibleSheetIndex(uIFilmPanel, list, n6 >> 16 & 0xFFFF);
                int n8 = n6 & 0xFFFF;
                if (n7 < 0 || n7 >= list.size()) continue;
                hashMap.merge(n7 << 16 | n8, n5, (n, n2) -> n2);
            }
        }
        return hashMap;
    }

    @Unique
    private static float[] together_fs2TickRowFromKeyframes(UIFilmPanel uIFilmPanel, UIKeyframes uIKeyframes, UIKeyframeDopeSheet uIKeyframeDopeSheet, int n, int n2) {
        float[] fArray;
        if (uIKeyframes == null || uIKeyframeDopeSheet == null || uIKeyframes.graphArea != null && !uIKeyframes.graphArea.isInside(n, n2) || uIKeyframes.graphArea == null && !uIKeyframes.area.isInside(n, n2)) {
            return null;
        }
        UIKeyframeSheet uIKeyframeSheet = uIKeyframeDopeSheet.getSheet(n2);
        if (uIKeyframeSheet == null) {
            return null;
        }
        List list = uIKeyframeDopeSheet.getSheets();
        int n3 = list.indexOf(uIKeyframeSheet);
        if (n3 < 0) {
            return null;
        }
        int n4 = uIKeyframeDopeSheet.getDopeSheetY(n3);
        float f = Math.max(0.0f, Math.min(0.999f, (float)(n2 - n4) / (float)uIKeyframeDopeSheet.getTrackHeight()));
        int n5 = together_fs2AllSheetIndex(uIFilmPanel, list, n3);
        if (n5 < 0) {
            fArray = null;
        } else {
            float[] fArray2 = new float[2];
            fArray2[0] = (float)uIKeyframes.fromGraphX(n);
            fArray = fArray2;
            fArray2[1] = (float)n5 + f;
        }
        return fArray;
    }

    @Unique
    private static void together_fs2RenderRemoteCursors(UIFilmPanel uIFilmPanel, UIContext uIContext, UIKeyframeDopeSheet uIKeyframeDopeSheet) {
        if (TogetherClientNetwork.playerCursors.isEmpty() || uIFilmPanel.getData() == null || uIFilmPanel.replayEditor == null || uIFilmPanel.replayEditor.keyframeEditor == null) {
            return;
        }
        Replay replay = uIFilmPanel.replayEditor.getReplay();
        int n = ReplayIndexes.identityReplayIndex(((Film)uIFilmPanel.getData()).replays.getList(), replay);
        if (n < 0) {
            return;
        }
        String string = ((Film)uIFilmPanel.getData()).getId();
        Map<Integer, List<UUID>> map = TogetherClientNetwork.replaySelections.get(string);
        int n2 = CameraKeyframeSync.replayEditorType(uIFilmPanel.replayEditor);
        for (Map.Entry<UUID, TogetherClientNetwork.CursorPosition> entry : TogetherClientNetwork.playerCursors.entrySet()) {
            float f;
            int[] nArray;
            int n3;
            TogetherClientNetwork.CursorPosition cursorPosition = entry.getValue();
            /* The local player's own head is the real mouse pointer BBS already draws; painting it
             * as a remote one puts a second arrow on the sheet. */
            if (CameraKeyframeSync.isLocalPlayer(entry.getKey()) || !CameraKeyframeSync.editorTypesMatch(n2, cursorPosition.editorType) || cursorPosition.currentTick < 0.0f || cursorPosition.currentRow < 0.0f || !CameraKeyframeSync.shouldUseReplaySelectionFilter(map, n, entry.getKey()) || (n3 = together_fs2VisibleSheetIndex(uIFilmPanel, uIKeyframeDopeSheet.getSheets(), (int)cursorPosition.currentRow)) < 0 || (nArray = CameraKeyframeSync.screenFromKeyframes(uIFilmPanel.replayEditor.keyframeEditor.view, uIKeyframeDopeSheet, cursorPosition.currentTick, f = (float)n3 + (cursorPosition.currentRow - (float)((int)cursorPosition.currentRow)))) == null) continue;
            Integer n4 = TogetherClientNetwork.playerColors.get(entry.getKey());
            int n5 = (n4 == null ? 0xFFFFFF : n4) | 0xFF000000;
            uIContext.batcher.icon(Icons.CURSOR, n5, (float)nArray[0], (float)nArray[1]);
        }
    }

    @Unique
    private static int together_fs2VisibleSheetIndex(UIFilmPanel uIFilmPanel, List<UIKeyframeSheet> list, int n) {
        if (n < 0) {
            return -1;
        }
        Object object = uIFilmPanel.replayEditor;
        if (!(object instanceof ITogetherReplaysEditor)) {
            return n;
        }
        ITogetherReplaysEditor iTogetherReplaysEditor = (ITogetherReplaysEditor)object;
        List<String> allIds = iTogetherReplaysEditor.together_getAllSheetIds();
        if (allIds == null || n >= allIds.size()) {
            return n;
        }
        String string = allIds.get(n);
        for (int i = 0; i < list.size(); ++i) {
            if (!string.equals(together_fs2SheetKey(list.get(i)))) continue;
            return i;
        }
        return -1;
    }

    @Unique
    private static int together_fs2AllSheetIndex(UIFilmPanel uIFilmPanel, List<UIKeyframeSheet> list, int n) {
        if (n < 0 || n >= list.size()) {
            return -1;
        }
        Object object = uIFilmPanel.replayEditor;
        if (!(object instanceof ITogetherReplaysEditor)) {
            return n;
        }
        ITogetherReplaysEditor iTogetherReplaysEditor = (ITogetherReplaysEditor)object;
        List<String> allIds2 = iTogetherReplaysEditor.together_getAllSheetIds();
        if (allIds2 == null) {
            return n;
        }
        int n2 = allIds2.indexOf(together_fs2SheetKey(list.get(n)));
        return n2 < 0 ? n : n2;
    }

    @Unique
    private static String together_fs2SheetKey(UIKeyframeSheet uIKeyframeSheet) {
        if (uIKeyframeSheet == null) {
            return "";
        }
        String string = "";
        try {
            string = uIKeyframeSheet.title == null ? "" : uIKeyframeSheet.title.get();
        }
        catch (Exception exception) {

        }
        return uIKeyframeSheet.id + "\u0002" + string + "\u0002" + uIKeyframeSheet.isBoneTrack;
    }
}
