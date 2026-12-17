package mchorse.bbs_together.network;

import io.netty.buffer.Unpooled;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import mchorse.bbs_mod.BBSMod;
import mchorse.bbs_mod.BBSModClient;
import mchorse.bbs_mod.BBSSettings;
import mchorse.bbs_mod.BBSResources;
import mchorse.bbs_mod.data.DataStorageUtils;
import mchorse.bbs_mod.data.types.BaseType;
import mchorse.bbs_mod.data.types.MapType;
import mchorse.bbs_mod.film.Film;
import mchorse.bbs_mod.film.Films;
import mchorse.bbs_mod.film.Recorder;
import mchorse.bbs_mod.film.replays.FormProperties;
import mchorse.bbs_mod.film.replays.Replay;
import mchorse.bbs_mod.film.replays.Replays;
import mchorse.bbs_mod.network.ClientPacketCrusher;
import mchorse.bbs_mod.settings.values.base.BaseValue;
import mchorse.bbs_mod.settings.values.base.BaseValueGroup;
import mchorse.bbs_mod.ui.UIKeys;
import mchorse.bbs_mod.ui.dashboard.UIDashboard;
import mchorse.bbs_mod.ui.film.UIClips;
import mchorse.bbs_mod.ui.film.UIClipsPanel;
import mchorse.bbs_mod.ui.film.UIFilmPanel;
import mchorse.bbs_mod.ui.film.replays.UIReplaysEditor;
import mchorse.bbs_mod.ui.framework.UIBaseMenu;
import mchorse.bbs_mod.ui.framework.UIContext;
import mchorse.bbs_mod.ui.framework.UIScreen;
import mchorse.bbs_mod.ui.framework.elements.input.keyframes.UIKeyframeEditor;
import mchorse.bbs_mod.ui.framework.elements.input.keyframes.UIKeyframeSheet;
import mchorse.bbs_mod.ui.framework.elements.input.keyframes.graphs.IUIKeyframeGraph;
import mchorse.bbs_mod.ui.framework.elements.input.keyframes.graphs.UIKeyframeDopeSheet;
import mchorse.bbs_mod.utils.colors.Colors;
import mchorse.bbs_mod.utils.clips.Clip;
import mchorse.bbs_mod.utils.clips.Clips;
import mchorse.bbs_mod.utils.keyframes.KeyframeChannel;
import mchorse.bbs_mod.film.replays.tracks.TrackId;
import mchorse.bbs_together.CameraKeyframeSync;
import mchorse.bbs_together.RemoteSyncApplyDepth;
import mchorse.bbs_together.FilmSnapshotClient;
import mchorse.bbs_mod.settings.values.core.ValueGroup;
import mchorse.bbs_together.PovData;
import mchorse.bbs_together.ReplayBackupSlots;
import mchorse.bbs_together.ReplayIndexes;
import mchorse.bbs_together.ReplayStructureRecovery;
import mchorse.bbs_together.TogetherSettings;
import mchorse.bbs_together.commits.FilmCommit;
import mchorse.bbs_together.compat.PlayerCompat;
import mchorse.bbs_together.locks.AssetLock;
import mchorse.bbs_together.locks.AssetLockClient;
import mchorse.bbs_together.locks.AssetLockMode;
import mchorse.bbs_together.locks.AssetLockType;
import mchorse.bbs_together.utils.AssetPaths;
import mchorse.bbs_together.ui.TransferConsentUi;
import mchorse.bbs_together.utils.ModelPathUtils;
import mchorse.bbs_together.sync.AssetAutoSyncWatcher;
import mchorse.bbs_together.sync.AssetSyncTracker;
import mchorse.bbs_together.ui.commits.CommitColors;
import mchorse.bbs_together.ui.commits.CommitUi;
import mchorse.bbs_together.ui.commits.FilmCommitClient;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Environment(value=EnvType.CLIENT)
public class TogetherClientNetwork {
    private static final Logger LOGGER = LoggerFactory.getLogger("bbs_together/TogetherClientNetwork");
    private static final ClientPacketCrusher crusher = new CompressedClientPacketCrusher();
    private static volatile boolean isBBSTogetherOnServer = false;
    private static volatile int serverAssetMaxMb = -1;
    public static final ConcurrentHashMap<UUID, Integer> playerColors = new ConcurrentHashMap<>();
    public static final ConcurrentHashMap<UUID, CursorPosition> playerCursors = new ConcurrentHashMap<>();
    /** Film id -> open keyframe editor of each player (timeline avatar source). */
    public static final ConcurrentHashMap<String, Map<UUID, ClipEditor>> clipEditors = new ConcurrentHashMap<>();
    public static final ConcurrentHashMap<UUID, String> filmSelections = new ConcurrentHashMap<>();
    public static final ConcurrentHashMap<String, Map<Integer, List<UUID>>> replaySelections = new ConcurrentHashMap<>();
    /** Films whose remote structural change is being applied right now; guards re-entry. */
    private static final ConcurrentHashMap<String, Boolean> STRUCTURE_APPLYING = new ConcurrentHashMap<>();
    public static final ConcurrentHashMap<String, Map<Integer, UUID>> replayFormLocks = new ConcurrentHashMap<>();
    public static final ConcurrentHashMap<UUID, String> playersInFilmScreen = new ConcurrentHashMap<>();
    /** Film id -> branch this client currently holds for it (server-driven). */
    private static final ConcurrentHashMap<String, String> filmBranches = new ConcurrentHashMap<>();
    /**
     * Last complete film received for a few recently opened films, keyed by film id. Opening a
     * film again (even after closing it) can then show the editor immediately while the server
     * refresh runs, instead of blocking on a full network round trip.
     */
    private static final int FILM_CACHE_LIMIT = 8;
    /** Set while {@code FilmRepository} fills the editor from the cache, so it is not re-serialized. */
    private static final ThreadLocal<String> cachedFilmLoad = new ThreadLocal<String>();
    private static final LinkedHashMap<String, CachedFilm> filmCache = new LinkedHashMap<String, CachedFilm>(16, 0.75F, true)
    {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, CachedFilm> eldest)
        {
            return this.size() > FILM_CACHE_LIMIT;
        }
    };
    /** Film id -> player -> commit id currently selected in that film's graph. */
    private static final ConcurrentHashMap<String, ConcurrentHashMap<UUID, String>> commitSelections = new ConcurrentHashMap<>();
    /** Film id -> player -> commit id where that player's branch currently sits. */
    private static final ConcurrentHashMap<String, ConcurrentHashMap<UUID, String>> playerCommitPositions = new ConcurrentHashMap<>();
    /** Film id -> "branch\trequestTime" while a personal checkout waits for its full film. */
    private static final ConcurrentHashMap<String, BranchCheckout> pendingBranchCheckouts = new ConcurrentHashMap<>();
    private static final long BRANCH_CHECKOUT_TIMEOUT_MS = FilmTransferOffer.REVIEW_MS + 60_000L;

    private record BranchCheckout(UUID request, String branch, long startedAt) {}
    public static volatile boolean damageControlActive = false;
    public static volatile boolean recordingSessionActive = false;
    public static volatile int assetDownloadTotal = 0;
    public static volatile int assetDownloadDone = 0;
    public static volatile int assetDownloadErrors = 0;
    public static volatile int assetUploadTotal = 0;
    public static volatile int assetUploadDone = 0;
    public static volatile int assetUploadErrors = 0;
    public static volatile long assetDownloadFinishedAt = 0L;
    public static volatile long assetUploadFinishedAt = 0L;
    public static volatile String lastLocalFilmId = "";
    public static volatile int lastLocalReplayIdx = -1;
    /** Model IDs whose folder contained at least one file too large to download; shown red in the picker. */
    public static final ConcurrentHashMap.KeySetView<String, Boolean> tooLargeModels = ConcurrentHashMap.newKeySet();
    /** Model IDs that exist locally but are NOT present in the server's asset manifest (never uploaded). */
    public static final ConcurrentHashMap.KeySetView<String, Boolean> localOnlyModels = ConcurrentHashMap.newKeySet();
    /* Server behavior log (panel data), filled by CLIENT_BEHAVIOR_LIST */
    public static volatile boolean isOperator = false;
    /** Vanilla OP <em>or</em> BBS level-2 admin: may see the player list and manage BBS levels. */
    public static volatile boolean isManager = false;
    public static final java.util.NavigableMap<Long, mchorse.bbs_together.behaviors.BehaviorEntry> behaviorEntries = new java.util.TreeMap<>();
    public static final Map<UUID, mchorse.bbs_together.behaviors.PlayerRecord> behaviorPlayers = new ConcurrentHashMap<>();
    public static volatile long behaviorVersion = 0;
    /** Bumped every time panel data changes, so the panel knows when to rebuild. */
    public static volatile long behaviorDataStamp = 0;
    private enum AssetScan {
        AUTOMATIC, SERVER_CHANGE, MANUAL_DOWNLOAD, MANUAL_UPLOAD;

        boolean manual() {
            return this == MANUAL_DOWNLOAD || this == MANUAL_UPLOAD;
        }
    }

    private static volatile AssetScan resyncMode = AssetScan.AUTOMATIC;

    /* Commit colours are server-side now; these only smooth the trip there. */
    /** Last colour picked per commit, waiting for the picker to go quiet. */
    private static final Map<String, PendingCommitColor> pendingCommitColors = new LinkedHashMap<>();
    private static volatile long pendingCommitColorAt = 0L;
    private static final long COMMIT_COLOR_DEBOUNCE_MS = 250L;
    /** Legacy local colours already pushed once, so a graph refresh does not resend them. */
    private static final java.util.Set<String> migratedCommitColors = ConcurrentHashMap.newKeySet();

    private static final ConcurrentHashMap<String, UploadAck> uploadAcks = new ConcurrentHashMap<>();
    private static final long UPLOAD_ACK_TIMEOUT_MS = 60_000L;
    private static final int UPLOAD_MAX_ATTEMPTS = 3;

    static final class UploadAck {
        final UUID task = UUID.randomUUID();
        final String digest;

        UploadAck(String digest) {
            this.digest = digest;
        }

        final CountDownLatch latch = new CountDownLatch(1);
        volatile boolean done;
        volatile boolean ok;
        volatile String code = "";

        void receive(UUID receivedTask, String receivedDigest, boolean success, String reason) {
            if (task.equals(receivedTask) && (!success || digest.equals(receivedDigest))) complete(success, reason);
        }

        synchronized void complete(boolean ok, String code) {
            if (done) return;
            this.ok = ok;
            this.code = code == null ? "" : code;
            this.done = true;
            latch.countDown();
        }
    }

    public static class UploadRejectedException extends IOException {
        public final String code;

        public UploadRejectedException(String code, String message) {
            super(message);
            this.code = code;
        }
    }

    private static final long CURSOR_SEND_INTERVAL_MS = 50L;
    private static volatile long lastCursorSentMs = 0L;
    private static volatile PendingCursor pendingCursor;

    private record PendingCursor(String filmId, int editorType, float tick, float row,
                                 List<Integer> selectedIndices, int playheadTick) {}

    /**
     * Decode a crusher-framed payload (the server sends these state channels through the
     * crusher so a large snapshot is split into safe chunks) and hand the reassembled bytes
     * to the packet handler. Handlers keep reading a flat {@link PacketByteBuf}, exactly as
     * they did before chunking, so they never see the 16-byte chunk headers.
     */
    private static void registerChunked(PacketByteBuf buf, java.util.function.Consumer<PacketByteBuf> handler) {
        crusher.receive(buf, (bytes, tail) ->
        {
            if (bytes == null) {
                return;
            }

            PacketByteBuf payload = PacketByteBufs.create();
            payload.writeBytes((byte[])bytes);

            try {
                handler.accept(payload);
            }
            finally {
                payload.release();
            }
        });
    }

    public static void setup() {
        TogetherClientNetworking.preRegister();
        FilmTransferClient.register();
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_PLAYER_COLORS, (client, handler, buf, resp) -> TogetherClientNetwork.registerChunked(buf, b -> TogetherClientNetwork.handlePlayerColorsPacket(client, b)));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_CURSOR_POSITIONS, (client, handler, buf, resp) -> TogetherClientNetwork.registerChunked(buf, b -> TogetherClientNetwork.handleCursorPositionsPacket(client, b)));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_CLIP_EDITORS, (client, handler, buf, resp) -> TogetherClientNetwork.registerChunked(buf, b -> TogetherClientNetwork.handleClipEditorsPacket(client, b)));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_FILM_SELECTIONS, (client, handler, buf, resp) -> TogetherClientNetwork.registerChunked(buf, b -> TogetherClientNetwork.handleFilmSelectionsPacket(client, b)));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_REPLAY_SELECTIONS, (client, handler, buf, resp) -> TogetherClientNetwork.registerChunked(buf, b -> TogetherClientNetwork.handleReplaySelectionsPacket(client, b)));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_REPLAY_FORM_LOCKS, (client, handler, buf, resp) -> TogetherClientNetwork.registerChunked(buf, b -> TogetherClientNetwork.handleReplayFormLocksPacket(client, b)));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_TOGGLE_RECORDING, (client, handler, buf, resp) -> TogetherClientNetwork.handleToggleRecordingPacket(client, buf));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_ASSET_MANIFEST, (client, handler, buf, resp) -> TogetherClientNetwork.handleAssetManifestPacket(client, buf));
        TogetherClientNetworking.register(TogetherServerNetwork.CLIENT_ASSETS_CHANGED, (client, handler, buf, resp) -> {
            TogetherClientConsent.Session session = TogetherClientConsent.session();
            if (session != null) client.execute(() -> checkAssetChanges(session));
        });
        TogetherClientNetworking.register(TogetherServerNetwork.CLIENT_ASSET_FILE, (client, handler, buf, resp) -> AssetTransferClient.receive(buf));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_ASSET_UPLOAD_ACK, (client, handler, buf, resp) -> TogetherClientNetwork.crusher.receive(buf, (bytes, packetByteBuf) -> TogetherClientNetwork.handleAssetUploadAck(packetByteBuf)));
        TogetherClientNetworking.register(TogetherServerNetwork.CLIENT_ASSET_REJECTED, (client, handler, buf, resp) -> AssetTransferClient.rejected(buf));

        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_FILM_SCREENS, (client, handler, buf, resp) -> TogetherClientNetwork.registerChunked(buf, b -> TogetherClientNetwork.handleFilmScreensPacket(client, b)));
        TogetherClientNetworking.register(TogetherServerNetwork.CLIENT_FILM_BRANCH, (client, handler, buf, resp) -> {
            var session = TogetherClientConsent.session();
            String filmId = buf.readString();
            String branch = buf.readString(FilmCommit.MAX_BRANCH * 2);
            client.execute(() -> {
                if (session == null || !session.active()) return;
                String loaded = filmBranch(filmId);
                if (loaded.isEmpty() && pendingCheckout(filmId) == null) {
                    setFilmBranch(filmId, branch);
                    updateCachedFilmBranch(filmId, branch);
                } else if (!loaded.equals(branch)) {
                    // The server can switch before the reviewed film reaches the editor.
                    evictCachedFilm(filmId);
                }
            });
        });
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_FILM_DATA_SYNC, (client, handler, buf, resp) -> TogetherClientNetwork.crusher.receive(buf, (bytes, packetByteBuf) -> TogetherClientNetwork.handleFilmDataSyncPacket(client, (byte[])bytes, packetByteBuf)));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_UNDO_REJECTED, (client, handler, buf, resp) -> TogetherClientNetwork.crusher.receive(buf, (bytes, packetByteBuf) -> TogetherClientNetwork.handleUndoRejectedPacket(client, (byte[])bytes)));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_FILM_LIST_CHANGED, (client, handler, buf, resp) -> TogetherClientNetwork.handleFilmListChangedPacket(client));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_FILM_DELETED, (client, handler, buf, resp) -> TogetherClientNetwork.handleFilmDeletedPacket(client, buf.readString()));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_FILM_RENAMED, (client, handler, buf, resp) -> TogetherClientNetwork.handleFilmRenamedPacket(client, buf.readString(), buf.readString()));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_BEHAVIOR_LIST, (client, handler, buf, resp) -> TogetherClientNetwork.handleBehaviorListPacket(client, buf));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_PERMISSIONS, (client, handler, buf, resp) -> TogetherClientNetwork.handlePermissionsPacket(client, buf));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_MODEL_DELETED, (client, handler, buf, resp) -> TogetherClientNetwork.handleModelDeletedPacket(client, buf.readString()));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_BBSOP_SYNC, (client, handler, buf, resp) -> TogetherClientNetwork.handleBbsopSyncPacket(client, buf));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_ASSET_LOCKS, (client, handler, buf, resp) -> TogetherClientNetwork.registerChunked(buf, b -> TogetherClientNetwork.handleAssetLocksPacket(client, b)));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_COOP_REQUEST, (client, handler, buf, resp) -> CoopClient.handleRequest(client, buf));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_COOP_REQUEST_CLOSED, (client, handler, buf, resp) -> CoopClient.handleRequestClosed(client, buf));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_COOP_ROOM, (client, handler, buf, resp) -> CoopClient.handleRoom(client, buf));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_COOP_END, (client, handler, buf, resp) -> CoopClient.handleEnd(client, buf));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_COOP_MOUSE, (client, handler, buf, resp) -> CoopClient.handleMouse(client, buf));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_COOP_BEGIN, (client, handler, buf, resp) -> CoopClient.handleBegin(client, buf));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_COMMIT_INDEX, (client, handler, buf, resp) -> TogetherClientNetwork.handleCommitIndexPacket(client, buf));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_COMMITS, (client, handler, buf, resp) -> TogetherClientNetwork.handleCommitsPacket(client, buf));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_COMMIT_ADDED, (client, handler, buf, resp) -> TogetherClientNetwork.handleCommitAddedPacket(client, buf));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_COMMIT_RENAMED, (client, handler, buf, resp) -> TogetherClientNetwork.handleCommitRenamedPacket(client, buf));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_COMMIT_SELECTIONS, (client, handler, buf, resp) -> TogetherClientNetwork.registerChunked(buf, b -> TogetherClientNetwork.handleCommitSelectionsPacket(client, b)));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_PLAYER_COMMIT_POSITIONS, (client, handler, buf, resp) -> TogetherClientNetwork.registerChunked(buf, b -> TogetherClientNetwork.handlePlayerCommitPositionsPacket(client, b)));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_COMMIT_COLOR, (client, handler, buf, resp) -> TogetherClientNetwork.handleCommitColorPacket(client, buf));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_COMMIT_REJECTED, (client, handler, buf, resp) -> TogetherClientNetwork.handleCommitRejectedPacket(client, buf));
        TogetherClientNetworking.register((Identifier)TogetherServerNetwork.CLIENT_HELLO, (client, handler, buf, resp) -> TogetherClientNetwork.handleHelloPacket(client, handler, buf));
        TogetherClientNetwork.registerReplayStructureReceiver();
    }

    /*
     * Structural replay sync
     *
     * The server sends the whole replay list whenever someone adds, removes, duplicates or
     * pastes a replay. Local structural edits go out through UIReplayListMixin, which owns the
     * list itself; this side only applies what arrives.
     */

    private static void registerReplayStructureReceiver() {
        TogetherClientNetworking.register(ReplayStructureRecovery.getClientReplayStructureChannel(),
            (client, handler, buf, sender) -> {
                TogetherClientConsent.Session session = TogetherClientConsent.session();
                if (session == null) {
                    return;
                }

                registerChunked(buf, payload -> {
                    try {
                        UUID source = payload.readUuid();
                        ReplayStructureRecovery.Payload change = ReplayStructureRecovery.readPayload(payload);
                        /* Keep structure updates in order with full branch state and film deltas. */
                        FILM_PARSE_EXECUTOR.execute(() -> {
                            BaseType data;
                            try {
                                data = DataStorageUtils.readFromBytes(change.replays());
                            }
                            catch (RuntimeException exception) {
                                LOGGER.warn("[BBSTogether] Invalid remote replay list for " + change.structure().filmId(), exception);
                                return;
                            }
                            if (ReplayStructureRecovery.isUsablePayload(change, data)) {
                                client.execute(() -> {
                                    if (session.active()) applyReplayStructure(source, change, data);
                                });
                            }
                        });
                    }
                    catch (RuntimeException exception) {
                        LOGGER.warn("[BBSTogether] Invalid remote replay structure", exception);
                    }
                });
            });
    }

    private static void applyReplayStructure(UUID source, ReplayStructureRecovery.Payload change, BaseType data) {
        ReplayStructureRecovery.Structure structure = change.structure();
        String filmId = structure.filmId();
        if (!change.branch().equals(filmBranch(filmId))) {
            return;
        }

        evictCachedFilm(filmId);
        UIDashboard dashboard = BBSModClient.getDashboardIfCreated();
        UIFilmPanel panel = dashboard == null ? null : (UIFilmPanel) dashboard.getPanel(UIFilmPanel.class);
        if (panel == null || panel.getData() == null || !filmId.equals(((Film) panel.getData()).getId())
            || STRUCTURE_APPLYING.putIfAbsent(filmId, Boolean.TRUE) != null) {
            return;
        }

        try {
            applyReplayStructureNow(source, change, data, panel);
        }
        finally {
            STRUCTURE_APPLYING.remove(filmId);
        }
    }

    private static void applyReplayStructureNow(UUID source, ReplayStructureRecovery.Payload change, BaseType data, UIFilmPanel panel) {
        ReplayStructureRecovery.Structure structure = change.structure();
        Film film = (Film) panel.getData();
        int localSize = film.replays.getList().size();
        int selected = ReplayIndexes.currentReplayIndex(panel, film);
        boolean matchingList = ReplayStructureRecovery.matchesPreviousList(film.replays.getList(), change.previousIds());

        RemoteSyncApplyDepth.beginRemoteSyncApply();

        try {
            try {
                if (matchingList) {
                    ReplayStructureRecovery.applyMappedReplayStructure(film, structure, data);
                }
                else {
                    film.replays.fromData(data);
                }
            }
            catch (Throwable throwable) {
                LOGGER.warn("[BBSTogether] Failed to apply remote replay structure film=" + structure.filmId()
                    + " old=" + structure.oldSize() + " new=" + structure.newSize()
                    + " local=" + localSize, throwable);
                return;
            }

            List<Replay> replays = film.replays.getList();
            int target = matchingList
                ? ReplayStructureRecovery.remapIndex(selected, structure.oldToNew(), replays.size())
                : ReplayStructureRecovery.clampIndex(selected, replays.size());

            TogetherClientNetwork.remapClientSelections(structure, source);

            if (panel.replayEditor.replaysList != null && panel.replayEditor.replaysList.replays != null) {
                panel.replayEditor.replaysList.replays.refreshReplayList();
                panel.replayEditor.replaysList.replays.update();
            }

            panel.getController().createEntities();

            if (target < 0) {
                panel.replayEditor.setReplay(null);
            }
            else {
                Replay replay = replays.get(target);

                TogetherClientNetwork.together_bindReplayKeepingCamera(panel.replayEditor, replay);
                panel.replayEditor.updateChannelsList();

                if (panel.replayEditor.replaysList != null && panel.replayEditor.replaysList.replays != null) {
                    panel.replayEditor.replaysList.replays.scrollToReplay(replay);
                }
            }

            TogetherClientNetwork.sendReplaySelection(structure.filmId(), target);
        }
        finally {
            RemoteSyncApplyDepth.endRemoteSyncApply();
        }
    }

    /**
     * Repoints the stored selections at the same replays they had before the change. The local
     * player is moved to the selection the source reported, then de-duplicated so a single
     * player never draws more than one head row.
     */
    private static void remapClientSelections(ReplayStructureRecovery.Structure structure, UUID source) {
        Map<Integer, List<UUID>> selections = replaySelections.get(structure.filmId());
        LinkedHashMap<Integer, List<UUID>> remapped = new LinkedHashMap<Integer, List<UUID>>();

        if (selections != null) {
            for (Map.Entry<Integer, List<UUID>> entry : selections.entrySet()) {
                int target = ReplayStructureRecovery.remapIndex(entry.getKey(), structure.oldToNew(), structure.newSize());

                if (target < 0) {
                    continue;
                }

                List<UUID> players = remapped.computeIfAbsent(target, key -> new ArrayList<UUID>());

                for (UUID player : entry.getValue()) {
                    if (!players.contains(player)) {
                        players.add(player);
                    }
                }
            }
        }

        if (source != null) {
            for (List<UUID> players : remapped.values()) {
                players.remove(source);
            }

            remapped.values().removeIf(List::isEmpty);

            int target = ReplayStructureRecovery.clampIndex(structure.selectedIndex(), structure.newSize());

            if (target >= 0) {
                remapped.computeIfAbsent(target, key -> new ArrayList<UUID>()).add(source);
            }
        }

        replaySelections.put(structure.filmId(), remapped);
    }

    public static void reset() {
        TogetherClientConsent.clearChoice();
        FilmTransferClient.reset();
        AssetTransferClient.reset();
        TransferConsentUi.clear();
        resyncMode = AssetScan.AUTOMATIC;
        serverAssetMaxMb = -1;
        crusher.reset();
        TogetherEditSyncQueue.clear();
        AssetSyncTracker.reset();
        playerColors.clear();
        playerCursors.clear();
        clipEditors.clear();
        lastClipEditorIndex = Integer.MIN_VALUE;
        lastClipEditorFilm = null;
        filmSelections.clear();
        filmBranches.clear();
        synchronized (filmCache)
        {
            filmCache.clear();
        }
        cachedFilmLoad.remove();
        commitSelections.clear();
        playerCommitPositions.clear();
        pendingBranchCheckouts.clear();
        replaySelections.clear();
        replayFormLocks.clear();
        playersInFilmScreen.clear();
        damageControlActive = false;
        assetDownloadErrors = 0;
        assetDownloadDone = 0;
        assetDownloadTotal = 0;
        assetUploadErrors = 0;
        assetUploadDone = 0;
        assetUploadTotal = 0;
        assetUploadFinishedAt = 0L;
        assetDownloadFinishedAt = 0L;
        tooLargeModels.clear();
        localOnlyModels.clear();
        mchorse.bbs_together.sync.OversizedAssets.clear();
        isOperator = false;
        isManager = false;
        behaviorEntries.clear();
        behaviorPlayers.clear();
        behaviorVersion = 0;
        behaviorDataStamp = 0;
        pendingCommitColors.clear();
        pendingCommitColorAt = 0L;
        migratedCommitColors.clear();
        // Release upload workers on disconnect.
        for (UploadAck pending : uploadAcks.values()) {
            pending.complete(false, "disconnected");
        }
        uploadAcks.clear();
        mchorse.bbs_together.sync.SelfWriteGuard.reset();
        uploadBudgetKbps = -1;
        UPLOAD_BUDGET.reset();
        pendingCursor = null;
        mchorse.bbs_together.bbsop.BbsOpClientState.reset();
        AssetLockClient.reset();
        CoopClient.reset();
        isBBSTogetherOnServer = false;
        FilmSnapshotClient.resetState();
        STRUCTURE_APPLYING.clear();
    }

    public static void onJoin(net.minecraft.client.network.ClientPlayNetworkHandler handler) {
        reset();
        TogetherClientConsent.join(handler);
    }

    public static void onDisconnect() {
        TogetherClientConsent.disconnect();
    }

    private static void handleHelloPacket(MinecraftClient client, net.minecraft.client.network.ClientPlayNetworkHandler handler, PacketByteBuf buf) {
        if (!buf.isReadable(24) || buf.readInt() != TogetherServerNetwork.PROTOCOL_VERSION) return;
        UUID id = buf.readUuid();
        int assetMb = buf.readInt();
        /* The following permission and lock packets can arrive before the client tick. */
        TogetherClientConsent.Session session = TogetherClientConsent.accept(handler, id);
        if (session == null) return;
        client.execute(() -> {
            if (!session.active()) return;
            serverAssetMaxMb = assetMb;
            isBBSTogetherOnServer = true;
            onServerReady();
        });
    }

    private static void onServerReady() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player != null) sendPlayerColor((Integer) BBSSettings.primaryColor.get());
        // Opt-in can complete after the dashboard's onOpen event.
        if (getDashboardIfOpen() != null) {
            sendFilmScreen("open");
            FilmSnapshotClient.sendCachedFilmSmallReenter();
        }
        if (client.isIntegratedServerRunning()) return;
        sendSyncPref();
        sendManifestVersionQuery();
        purgeStaleTransferTemps();
        AssetAutoSyncWatcher.ensureStarted();
    }

    public static boolean isConnected() {
        return isBBSTogetherOnServer;
    }

    /** Branch this client currently holds for a film, or empty when unknown yet. */
    public static String filmBranch(String filmId) {
        String branch = filmId == null ? null : filmBranches.get(filmId);
        return branch == null ? "" : branch;
    }

    /** One complete film received from the server, together with the branch it belongs to. */
    private static final class CachedFilm
    {
        String branch;
        final MapType data;

        CachedFilm(String branch, MapType data)
        {
            this.branch = branch == null ? "" : branch;
            this.data = data;
        }
    }

    /**
     * Remember a complete film copy. The data comes straight from a network packet and is not
     * mutated afterwards; the bounded map keeps at most {@link #FILM_CACHE_LIMIT} films.
     */
    public static void cacheFilmData(String filmId, String branch, BaseType data)
    {
        if (filmId == null || filmId.isEmpty() || data == null || !data.isMap()
            || MinecraftClient.getInstance().isIntegratedServerRunning())
        {
            return;
        }

        synchronized (filmCache)
        {
            filmCache.put(filmId, new CachedFilm(branch, data.asMap()));
        }
    }

    public static void beginCachedFilmLoad(String filmId)
    {
        cachedFilmLoad.set(filmId);
    }

    public static void endCachedFilmLoad()
    {
        cachedFilmLoad.remove();
    }

    /** Whether {@code fill} is being called for a film that came from the cache. */
    public static boolean isCachedFilmLoad(String filmId)
    {
        return filmId != null && filmId.equals(cachedFilmLoad.get());
    }

    /** A cached film for {@code filmId}, or null when this branch has no cached copy. */
    public static MapType cachedFilmData(String filmId)
    {
        if (filmId == null || filmId.isEmpty())
        {
            return null;
        }

        synchronized (filmCache)
        {
            CachedFilm cached = filmCache.get(filmId);

            if (cached == null)
            {
                return null;
            }

            String known = filmBranch(filmId);

            /* Do not guess a branch: after a reconnect the branch is unknown until the server
             * says which one this player is on, and showing another branch's cached film would
             * be worse than waiting for the authoritative copy. */
            if (known.isEmpty() || !known.equals(cached.branch))
            {
                return null;
            }

            return cached.data;
        }
    }

    private static void updateCachedFilmBranch(String filmId, String branch)
    {
        synchronized (filmCache)
        {
            CachedFilm cached = filmCache.get(filmId);

            if (cached != null && (cached.branch.isEmpty() || cached.branch.equals(branch)))
            {
                cached.branch = branch == null ? "" : branch;
            }
        }
    }

    public static void evictCachedFilm(String filmId)
    {
        synchronized (filmCache)
        {
            filmCache.remove(filmId);
        }
    }

    private static void renameCachedFilm(String oldId, String newId)
    {
        if (oldId == null || newId == null || oldId.equals(newId))
        {
            return;
        }

        synchronized (filmCache)
        {
            CachedFilm cached = filmCache.remove(oldId);

            if (cached != null)
            {
                filmCache.put(newId, cached);
            }
        }
    }

    static void setFilmBranch(String filmId, String branch) {
        if (filmId == null || filmId.isEmpty()) {
            return;
        }
        String previous;
        if (branch == null || branch.isEmpty()) {
            previous = filmBranches.remove(filmId);
        } else {
            previous = filmBranches.put(filmId, branch);
            /* Keep the commit graph's current branch in sync even if the following
             * c_commits packet is delayed or lost: commits must target this branch. */
            FilmCommitClient.setCurrentBranch(filmId, branch);
        }
        /* Replay indices and form locks are branch-specific; keep the previous branch's
         * markers out of the newly loaded editor. */
        if (previous != null && !previous.equals(branch)) {
            replaySelections.remove(filmId);
            replayFormLocks.remove(filmId);
        }
    }

    /** Branch a checkout is waiting for, or null when none is pending (or it expired). */
    private static String pendingCheckoutBranch(String filmId) {
        BranchCheckout pending = pendingCheckout(filmId);
        return pending == null ? null : pending.branch();
    }

    private static BranchCheckout pendingCheckout(String filmId) {
        BranchCheckout pending = filmId == null ? null : pendingBranchCheckouts.get(filmId);
        if (pending != null && System.currentTimeMillis() - pending.startedAt() > BRANCH_CHECKOUT_TIMEOUT_MS) {
            pendingBranchCheckouts.remove(filmId, pending);
            return null;
        }
        return pending;
    }

    static boolean isPendingCheckout(FilmTransferOffer offer) {
        BranchCheckout pending = pendingCheckout(offer.film());
        return pending != null && pending.request().equals(offer.request()) && pending.branch().equals(offer.branch());
    }

    public static void interpolateCursors(float delta) {
        for (CursorPosition pos : playerCursors.values()) {
            pos.interpolate(delta);
        }
    }

    private static void handlePlayerColorsPacket(MinecraftClient client, PacketByteBuf buf) {
        int count = buf.readInt();
        HashMap<UUID, Integer> colors = new HashMap<UUID, Integer>();
        for (int i = 0; i < count; ++i) {
            colors.put(buf.readUuid(), buf.readInt());
        }
        client.execute(() -> {
            playerColors.clear();
            playerColors.putAll(colors);
        });
    }

    private static void handleCursorPositionsPacket(MinecraftClient client, PacketByteBuf buf) {
        boolean full = buf.readBoolean();
        int count = buf.readInt();
        HashMap<UUID, CursorPosition> incoming = new HashMap<UUID, CursorPosition>();
        for (int i = 0; i < count; ++i) {
            UUID uuid = buf.readUuid();
            int editorType = buf.readInt();
            float tick = buf.readFloat();
            float row = buf.readFloat();
            int selCount = buf.readInt();
            ArrayList<Integer> sel = new ArrayList<Integer>(selCount);
            for (int s = 0; s < selCount; ++s) {
                sel.add(buf.readInt());
            }
            CursorPosition cp = new CursorPosition(editorType, tick, row, sel);
            if (buf.isReadable(4)) {
                cp.playheadTick = buf.readInt();
            }
            incoming.put(uuid, cp);
        }
        client.execute(() -> {
            for (Map.Entry entry : incoming.entrySet()) {
                CursorPosition n = (CursorPosition)entry.getValue();
                if (n.editorType < 0) {
                    /* Delta removal: the player left the film or disconnected. */
                    playerCursors.remove(entry.getKey());
                    continue;
                }
                CursorPosition existing = playerCursors.get(entry.getKey());
                if (existing != null) {
                    existing.updateTarget(n.editorType, n.targetTick, n.targetRow, n.selectedIndices, n.playheadTick);
                    continue;
                }
                playerCursors.put((UUID)entry.getKey(), (CursorPosition)entry.getValue());
            }
            /* Only full snapshots replace the whole set; deltas must not clobber
             * cursors they didn't carry. */
            if (full) {
                playerCursors.keySet().retainAll(incoming.keySet());
            }
        });
    }

    private static void handleClipEditorsPacket(MinecraftClient client, PacketByteBuf buf) {
        String filmId = buf.readString();
        int count = buf.readInt();
        HashMap<UUID, ClipEditor> incoming = new HashMap<UUID, ClipEditor>();
        for (int i = 0; i < count; ++i) {
            UUID uuid = buf.readUuid();
            String name = buf.readString();
            int clipIndex = buf.readInt();
            incoming.put(uuid, new ClipEditor(uuid, name, clipIndex));
        }
        client.execute(() -> {
            if (filmId.isEmpty() || incoming.isEmpty()) {
                clipEditors.remove(filmId);
            } else {
                clipEditors.put(filmId, Collections.unmodifiableMap(incoming));
            }
        });
    }

    private static void handleFilmSelectionsPacket(MinecraftClient client, PacketByteBuf buf) {
        int count = buf.readInt();
        HashMap<UUID, String> selections = new HashMap<UUID, String>();
        for (int i = 0; i < count; ++i) {
            selections.put(buf.readUuid(), buf.readString());
        }
        client.execute(() -> {
            filmSelections.clear();
            filmSelections.putAll(selections);
        });
    }

    private static void handleReplaySelectionsPacket(MinecraftClient client, PacketByteBuf buf) {
        boolean lockingEnabled = buf.readBoolean();
        String filmId = buf.readString();
        int count = buf.readInt();
        LinkedHashMap<Integer, List<UUID>> map = new LinkedHashMap<Integer, List<UUID>>();
        for (int i = 0; i < count; ++i) {
            UUID uuid = buf.readUuid();
            int replayIndex = buf.readInt();
            map.computeIfAbsent(replayIndex, k -> new ArrayList<UUID>()).add(uuid);
        }
        int colorCount = buf.readInt();
        HashMap<UUID, Integer> colors = new HashMap<UUID, Integer>();
        for (int i = 0; i < colorCount; ++i) {
            colors.put(buf.readUuid(), buf.readInt());
        }
        FILM_PARSE_EXECUTOR.execute(() -> client.execute(() -> {
            if (!filmId.isEmpty()) {
                Map<Integer, List<UUID>> existing = replaySelections.get(filmId);
                if (existing == null) {
                    replaySelections.put(filmId, copyReplaySelections(map));
                } else {
                    mergeReplaySelections(existing, map);
                }
            }
            playerColors.clear();
            playerColors.putAll(colors);
        }));
    }

    private static Map<Integer, List<UUID>> copyReplaySelections(Map<Integer, List<UUID>> map) {
        HashMap<Integer, List<UUID>> hashMap = new HashMap<Integer, List<UUID>>();
        for (Map.Entry<Integer, List<UUID>> entry : map.entrySet()) {
            hashMap.put(entry.getKey(), new ArrayList<UUID>(entry.getValue()));
        }
        return hashMap;
    }

    private static void mergeReplaySelections(Map<Integer, List<UUID>> map, Map<Integer, List<UUID>> map2) {
        HashSet<UUID> hashSet = new HashSet<UUID>();
        for (List<UUID> object : map2.values()) {
            hashSet.addAll(object);
        }
        if (!hashSet.isEmpty()) {
            for (List<UUID> list : map.values()) {
                list.removeIf(hashSet::contains);
            }
            map.entrySet().removeIf(entry -> entry.getValue().isEmpty());
        }
        for (Map.Entry<Integer, List<UUID>> entry2 : map2.entrySet()) {
            List<UUID> list = map.computeIfAbsent(entry2.getKey(), n -> new ArrayList<UUID>());
            for (UUID uUID : entry2.getValue()) {
                if (list.contains(uUID)) continue;
                list.add(uUID);
            }
        }
    }

    private static void handleReplayFormLocksPacket(MinecraftClient client, PacketByteBuf buf) {
        String filmId = buf.readString();
        int count = buf.readInt();
        HashMap<Integer, UUID> locks = new HashMap<Integer, UUID>();
        for (int i = 0; i < count; ++i) {
            UUID u = buf.readUuid();
            int idx = buf.readInt();
            locks.putIfAbsent(idx, u);
        }
        client.execute(() -> {
            if (locks.isEmpty()) {
                replayFormLocks.remove(filmId);
            } else {
                replayFormLocks.put(filmId, locks);
            }
        });
    }

    private static void handleFilmScreensPacket(MinecraftClient client, PacketByteBuf buf) {
        int count = buf.readInt();
        HashMap<UUID, String> screens = new HashMap<UUID, String>();
        for (int i = 0; i < count; ++i) {
            screens.put(buf.readUuid(), buf.readString());
        }
        client.execute(() -> {
            playersInFilmScreen.clear();
            playersInFilmScreen.putAll(screens);
            damageControlActive = !screens.isEmpty();
        });
    }

    private static void handleToggleRecordingPacket(MinecraftClient client, PacketByteBuf buf) {
        boolean start = buf.readBoolean();
        int replayIndex = buf.readInt();
        client.execute(() -> lambda$handleToggleRecordingPacket$24(start, replayIndex));
    }

    private static void lambda$handleToggleRecordingPacket$24(boolean start, int replayIndex) {
        Films films = BBSModClient.getFilms();
        Recorder recorder = films.getRecorder();
        UIDashboard dashboard = getDashboardIfExists();
        UIFilmPanel panel = dashboard == null ? null : (UIFilmPanel)dashboard.getPanel(UIFilmPanel.class);
        String filmId = panel != null && panel.getData() != null ? ((Film)panel.getData()).getId() : lastLocalFilmId;
        if (filmId == null || filmId.isEmpty()) {
            return;
        }
        if (!start) {
            if (recorder == null || recorder.hasNotStarted()) {
                return;
            }
            recorder = BBSModClient.getFilms().stopRecording();
            if (recorder == null || recorder.hasNotStarted()) {
                return;
            }
            if (panel == null || panel.getData() == null) {
                return;
            }
            Film film = (Film)panel.getData();
            panel.applyRecordedKeyframes(recorder, film);
            if (panel.getData() != null && ((Film)panel.getData()).getId().equals(filmId)) {
                together_updateReplayList(panel);
                panel.getController().createEntities();
            }
            return;
        }
        if (recorder != null) {
            return;
        }
        int idx = replayIndex >= 0 ? replayIndex : lastLocalReplayIdx;
        Film film = together_getOpenOrStoredFilm(panel, filmId);
        if (film == null || idx < 0 || idx >= film.replays.getList().size()) {
            return;
        }
        FilmSnapshotClient.sendRecordingBaselineSnapshot(filmId, film);
        films.startRecording(film, idx, 0);
        recordingSessionActive = true;
    }
    private static void handleAssetManifestPacket(MinecraftClient client, PacketByteBuf buf) {
        TogetherClientConsent.Session session = TogetherClientConsent.session();
        if (session == null || client.isIntegratedServerRunning()) return;
        crusher.receive(buf, (bytes, header) -> {
            if (!session.active() || header.readableBytes() != 9) return;
            boolean unchanged = header.readBoolean();
            long version = header.readLong();
            client.execute(() -> {
                if (!session.active()) return;
                AssetScan mode = resyncMode;
                resyncMode = AssetScan.AUTOMATIC;
                boolean download = mode == AssetScan.MANUAL_DOWNLOAD
                    || (mode != AssetScan.MANUAL_UPLOAD && TogetherSettings.assetSyncDownload.get());
                boolean upload = mode == AssetScan.MANUAL_UPLOAD
                    || (mode == AssetScan.AUTOMATIC && TogetherSettings.assetSyncUpload.get());
                AssetTransferClient.scan(() -> {
                    if (!session.active()) return;
                    try {
                        Map<String, AssetDownloadEntry> entries = new java.util.TreeMap<>();
                        Map<String, String> removed = new java.util.HashMap<>();
                        if (!unchanged) {
                            BaseType data = DataStorageUtils.readFromBytes(bytes);
                            if (data == null || !data.isMap()) return;
                            MapType advertised = data.asMap();
                            MapType deleted = advertised.getMap(AssetHistory.REMOVED);
                            for (String path : deleted.keys()) {
                                if (AssetPaths.isPublishable(path) && AssetDownloadEntry.validDigest(deleted.getString(path))) {
                                    removed.put(path, deleted.getString(path));
                                }
                            }
                            for (String path : advertised.keys()) {
                                if (!AssetPaths.isPublishable(path)) continue;
                                AssetDownloadEntry entry = AssetDownloadEntry.decode(advertised.getString(path));
                                if (entry != null) entries.put(path, entry);
                            }
                        }
                        client.execute(() -> {
                            if (!session.active()) return;
                            AssetTransferClient.Manifest manifest = AssetTransferClient.install(session, version, entries, removed, unchanged);
                            if (manifest == null) {
                                sendManifestVersionQuery();
                                return;
                            }
                            if (download || upload) AssetTransferClient.scan(() -> scanAssets(client, manifest, download, upload, mode.manual()));
                        });
                    }
                    catch (Exception e) {
                        LOGGER.warn("[BBS Assets] Could not read server manifest", e);
                    }
                });
            });
        });
    }

    private static void scanAssets(MinecraftClient client, AssetTransferClient.Manifest manifest,
                                   boolean download, boolean upload, boolean manual) {
        if (!manifest.active()) return;
        File root = BBSMod.getAssetsFolder();
        if (root == null) return;
        Map<String, AssetDownloadEntry> entries = manifest.entries();
        long maxBytes = clientMaxAssetBytes();
        List<AssetTransferClient.Change> changes = new ArrayList<>();
        var advertisedModels = ModelPathUtils.definitionRoots(entries.keySet());
        Map<String, Long> oversized = new HashMap<>();
        Map<String, Long> modelBytes = new HashMap<>();
        var incomplete = new HashSet<String>();
        List<AssetUploadReview.Candidate> uploads = new ArrayList<>();
        TogetherClientConsent.Session session = manifest.session();
        long scanTime = System.currentTimeMillis();
        for (var advertised : entries.entrySet()) {
            if (!manifest.active()) return;
            String path = advertised.getKey();
            AssetDownloadEntry entry = advertised.getValue();
            if (download) {
                String model = ModelPathUtils.extractModelId(path, advertisedModels::contains);
                if (model != null) modelBytes.merge(model, entry.size(), Long::sum);
            }
            if (entry.size() > maxBytes) {
                oversized.put(path, entry.size());
                continue;
            }
            Path target = AssetPaths.resolveSafe(root, path);
            if (target == null) {
                incomplete.add(AssetBundle.root(path));
                continue;
            }
            try {
                if (!download && (!upload || !AssetUploadReview.allowed(path))) continue;
                AssetTransferClient.LocalFile local = AssetTransferClient.LocalFile.read(target);
                if (local != null && local.sha256().equals(entry.sha256())) {
                    if (manifest.active()) session.sharedDigests.put(path, local.sha256());
                    continue;
                }
                // Only a shared digest identifies the side that changed.
                boolean localEdit = local != null && entry.sha256().equals(session.sharedDigests.get(path));
                if (upload && local != null && local.size() <= maxBytes && (manual || localEdit)
                    && AssetUploadReview.canOffer(path, local, manual)
                    && session.syncGuard.allow(path, AssetSyncTracker.Dir.UPLOAD, manual, scanTime)) {
                    uploads.add(new AssetUploadReview.Candidate(path, local, manual));
                    continue;
                }
                if (!download || (localEdit && !manual)) continue;
                if (local != null && !session.syncGuard.allow(path, AssetSyncTracker.Dir.DOWNLOAD, manual, scanTime)) continue;
                changes.add(new AssetTransferClient.Change(path, target, local, entry,
                    local == null ? AssetTransferClient.Operation.CREATE : AssetTransferClient.Operation.REPLACE));
            }
            catch (IOException e) {
                incomplete.add(AssetBundle.root(path));
                LOGGER.debug("Could not compare local asset {}", path, e);
            }
        }
        if (download) for (String path : manifest.removed().keySet()) {
            if (entries.containsKey(path)) continue;
            if (!manifest.active()) return;
            Path target = AssetPaths.resolveSafe(root, path);
            if (target == null) continue;
            try {
                AssetTransferClient.LocalFile local = AssetTransferClient.LocalFile.read(target);
                if (local != null && local.sha256().equals(manifest.removed().get(path))) {
                    changes.add(new AssetTransferClient.Change(path, target, local, null, AssetTransferClient.Operation.DELETE));
                }
            }
            catch (IOException e) {
                incomplete.add(AssetBundle.root(path));
                LOGGER.debug("Could not review removed asset {}", path, e);
            }
        }
        // Never install a partial model or a partial category reorder.
        for (String path : oversized.keySet()) incomplete.add(AssetBundle.root(path));
        incomplete.remove("");
        changes.removeIf(change -> incomplete.contains(AssetBundle.root(change.path())));
        if (upload) AssetUploadReview.findNew(manifest, root, maxBytes, manual, uploads, incomplete);
        incomplete.remove("");
        uploads.removeIf(item -> incomplete.contains(AssetBundle.root(item.path())));
        changes.sort(java.util.Comparator.comparing(AssetTransferClient.Change::path));
        Map<String, Long> reviewedModels = new LinkedHashMap<>();
        for (var change : changes) {
            String model = ModelPathUtils.extractModelId(change.path(), advertisedModels::contains);
            if (model != null && modelBytes.containsKey(model)) reviewedModels.put(model, modelBytes.get(model));
        }
        client.execute(() -> {
            if (!manifest.active()) return;
            tooLargeModels.clear();
            for (String path : oversized.keySet()) {
                String model = ModelPathUtils.extractModelId(path, advertisedModels::contains);
                if (model != null) tooLargeModels.add(model);
            }
            mchorse.bbs_together.sync.OversizedAssets.clear();
            oversized.forEach(mchorse.bbs_together.sync.OversizedAssets::mark);
            if (!oversized.isEmpty() && client.player != null) {
                client.player.sendMessage(net.minecraft.text.Text.translatable(
                    "bbs_together.consent.asset_limit", maxBytes / (1024L * 1024L), oversized.size()), false);
            }
            localOnlyModels.clear();
            if (!entries.isEmpty()) {
                File[] models = new File(root, "models").listFiles(File::isDirectory);
                if (models != null) for (File model : models) {
                    if (!advertisedModels.contains(model.getName())) localOnlyModels.add(model.getName());
                }
            }
            if (download) AssetTransferClient.review(manifest, changes, reviewedModels, manual);
            if (upload) AssetUploadReview.offer(manifest, root, uploads);
            AssetSyncTracker.abortIfEmpty();
        });
    }

    private static final ExecutorService UPLOAD_WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread worker = new Thread(r, "BBSTogether-AssetUpload");
        worker.setDaemon(true);
        return worker;
    });

    static void uploadAssets(AssetTransferClient.Manifest manifest, File root, String folder, List<AssetUploadReview.Candidate> items) {
        TogetherClientConsent.Session session = manifest.session();
        if (!session.uploadingFolders.add(folder)) return;
        UPLOAD_WORKER.execute(() -> {
            if (!session.active()) return;
            assetUploadTotal = items.size();
            assetUploadDone = assetUploadErrors = 0;
            assetUploadFinishedAt = 0L;
            String group = AssetBundle.root(items.get(0).path());
            UUID bundleId = UUID.randomUUID();
            String version = AssetBundle.version(group, manifest.entries());
            for (int index = 0; index < items.size(); index++) {
                AssetUploadReview.Candidate item = items.get(index);
                if (!session.active()) return;
                String path = item.path();
                try {
                    File file = AssetPaths.resolveExistingFile(root, path);
                    if (file == null || !root.equals(BBSMod.getAssetsFolder())
                        || !AssetTransferClient.unchangedForUpload(manifest, path)
                        || !item.local().equals(AssetTransferClient.LocalFile.read(file.toPath()))) {
                        throw new UploadRejectedException("local_change", "Asset changed after review");
                    }
                    AssetSyncTracker.pending(path, AssetSyncTracker.Dir.UPLOAD);
                    AssetDownloadEntry base = manifest.entries().get(path);
                    var header = group.isEmpty() ? null : new AssetBundle.Header(bundleId, index, items.size(), version);
                    sendAssetUploadWithRetry(session, file, item, base == null ? "" : base.sha256(), header);
                    if (header != null && header.last() && session.active()) {
                        for (var member : items) {
                            AssetSyncTracker.done(member.path());
                            session.sharedDigests.put(member.path(), member.local().sha256());
                        }
                        assetUploadDone = items.size();
                    }
                } catch (Exception failure) {
                    if (!session.active()) return;
                    assetUploadErrors++;
                    AssetSyncTracker.error(path);
                    LOGGER.warn("Asset upload failed for {}: {}", path, failure.getMessage());
                    if (failure instanceof UploadRejectedException rejection && assetUploadErrors == 1) {
                        MinecraftClient client = MinecraftClient.getInstance();
                        client.execute(() -> {
                            if (!session.active() || client.player == null) return;
                            String key = switch (rejection.code) {
                                case "stale_base", "local_change", "deleted" -> "refresh";
                                case "busy" -> "busy";
                                default -> "rejected";
                            };
                            client.player.sendMessage(net.minecraft.text.Text.translatable("bbs_together.sync.upload." + key, path), false);
                        });
                    }
                    if (!group.isEmpty()) {
                        for (var member : items) AssetSyncTracker.error(member.path());
                        assetUploadDone = assetUploadErrors = items.size();
                        break;
                    }
                }
                if (!session.active()) return;
                if (group.isEmpty()) assetUploadDone++;
            }
            assetUploadFinishedAt = System.currentTimeMillis();
            MinecraftClient.getInstance().execute(() -> {
                session.uploadingFolders.remove(folder);
                if (!session.active() || !session.uploadingFolders.isEmpty()) return;
                AssetSyncTracker.abortIfEmpty();
                refreshRemoteAssets();
            });
        });
    }

    static void checkAssetChanges(TogetherClientConsent.Session session) {
        if (!session.active() || !TogetherSettings.assetSyncDownload.get()
            || MinecraftClient.getInstance().isIntegratedServerRunning()) return;
        refreshRemoteAssets();
    }

    /** Refreshing a receipt must not start another upload of the same files. */
    private static void refreshRemoteAssets() {
        if (!resyncMode.manual()) resyncMode = AssetScan.SERVER_CHANGE;
        sendManifestVersionQuery();
    }

    public static void onLocalAssetsChanged() {
        TogetherClientConsent.Session session = TogetherClientConsent.session();
        if (session != null) MinecraftClient.getInstance().execute(() -> triggerAutoSync(session));
    }

    /** Coalesce local changes and recheck the connection and preferences after the cooldown. */
    private static void triggerAutoSync(TogetherClientConsent.Session session) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!session.active() || session.autoSyncScheduled || client.isIntegratedServerRunning()
            || !TogetherSettings.assetAutoSync.get() || !TogetherSettings.assetSyncUpload.get()) return;

        long now = System.currentTimeMillis();
        long cooldown = TimeUnit.SECONDS.toMillis(TogetherSettings.assetAutoSyncCooldownSec.get());
        long remaining = session.lastAutoSyncMs + cooldown - now;
        if (remaining > 0L) {
            session.autoSyncScheduled = true;
            CompletableFuture.delayedExecutor(remaining + 250L, TimeUnit.MILLISECONDS, client).execute(() -> {
                session.autoSyncScheduled = false;
                triggerAutoSync(session);
            });
            return;
        }
        session.lastAutoSyncMs = now;
        sendManifestVersionQuery();
    }

    /** Off-loads film deserialization from the netty thread: a whole-film parse on the network
     *  thread stalls every incoming/outgoing packet for its duration. */
    private static final ExecutorService FILM_PARSE_EXECUTOR = new ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS,
        new LinkedBlockingQueue<>(256),
        r -> {
            Thread thread = new Thread(r, "BBSTogether-FilmParse");
            thread.setDaemon(true);
            return thread;
        },
        new ThreadPoolExecutor.DiscardPolicy());

    static void assetDownloadStarted(int count) {
        assetDownloadTotal = count;
        assetDownloadDone = 0;
        assetDownloadErrors = 0;
        assetDownloadFinishedAt = 0L;
    }

    static void assetDownloadCancelled() {
        AssetSyncTracker.cancelDownloads();
        assetDownloadStarted(0);
    }

    static void assetDownloadSettled(String path, boolean success) {
        if (success) AssetSyncTracker.done(path);
        else {
            ++assetDownloadErrors;
            AssetSyncTracker.error(path);
        }
        if (++assetDownloadDone >= assetDownloadTotal && assetDownloadTotal > 0) {
            assetDownloadFinishedAt = System.currentTimeMillis();
        }
    }

    static void assetFileWritten(String path, Path target, String digest) {
        mchorse.bbs_together.sync.SelfWriteGuard.record(target);
        if (path.startsWith(mchorse.bbs_together.sync.FormCategorySync.FOLDER + "/")) {
            mchorse.bbs_together.sync.FormCategorySync.requestReload();
        }
        TogetherClientConsent.Session session = TogetherClientConsent.session();
        if (session != null) {
            if (digest != null) session.sharedDigests.put(path, digest);
            else session.sharedDigests.remove(path);
        }
        if (path.startsWith("particles/") && path.endsWith(".json")) {
            String id = path.substring("particles/".length(), path.length() - ".json".length());
            MinecraftClient.getInstance().execute(() -> {
                var particles = BBSModClient.getParticles();
                if (particles == null) return;
                try {
                    particles.getClass().getMethod("invalidate", String.class).invoke(particles, id);
                } catch (NoSuchMethodException ignored) {
                    // Earlier 2.7 builds load each scheme directly from disk.
                } catch (ReflectiveOperationException e) {
                    LOGGER.warn("Failed to refresh particle scheme {}", id, e);
                }
            });
        }
        if (digest == null) BBSResources.markAssetsChanged();
    }

    public static void sendPlayerColor(int color) {
        if (!isBBSTogetherOnServer) {
            return;
        }
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeInt(color);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_PLAYER_COLOR, (PacketByteBuf)buf);
    }

    public static void sendCursorPosition(String filmId, int editorType, float tick, float row, List<Integer> selectedIndices, int playheadTick) {
        if (!isBBSTogetherOnServer) {
            return;
        }
        if (MinecraftClient.getInstance().player == null) {
            return;
        }
        long now = System.currentTimeMillis();
        int selCount = Math.min(selectedIndices.size(), 512);
        // Send departures immediately. Keep only the latest selection between updates.
        if (editorType >= 0 && now - lastCursorSentMs < CURSOR_SEND_INTERVAL_MS) {
            pendingCursor = new PendingCursor(filmId, editorType, tick, row,
                List.copyOf(selectedIndices.subList(0, selCount)), playheadTick);
            return;
        }
        pendingCursor = null;
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(filmId);
        buf.writeInt(editorType);
        buf.writeFloat(tick);
        buf.writeFloat(row);
        buf.writeInt(selCount);
        for (int i = 0; i < selCount; ++i) {
            buf.writeInt(selectedIndices.get(i));
        }
        buf.writeInt(playheadTick);
        TogetherClientNetworking.send(TogetherServerNetwork.SERVER_CURSOR_POSITION, buf);
        lastCursorSentMs = now;
    }

    /** Tells the server which clip's keyframe editor this player has open (negative to clear),
     * so an automatic edit lock keeps a co-editing player in its whitelist. */
    public static void sendKeyframeEditFocus(String filmId, int clipIndex) {
        if (!isBBSTogetherOnServer) {
            return;
        }
        if (MinecraftClient.getInstance().player == null) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(filmId == null ? "" : filmId);
        buf.writeInt(clipIndex);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_KEYFRAME_EDIT_FOCUS, (PacketByteBuf)buf);
    }

    /** Change-detection cache for {@link #sendClipEditorFocusIfChanged(String, int)}. */
    private static int lastClipEditorIndex = Integer.MIN_VALUE;
    private static String lastClipEditorFilm = null;

    /** Tells the server which keyframe editor this player has open (the timeline avatar source),
     * independent of the edit-lock setting; an empty film id or negative index clears it. */
    public static void sendClipEditorFocusIfChanged(String filmId, int clipIndex) {
        if (!isBBSTogetherOnServer) {
            return;
        }
        if (MinecraftClient.getInstance().player == null) {
            return;
        }
        String id = filmId == null ? "" : filmId;
        String lastId = lastClipEditorFilm == null ? "" : lastClipEditorFilm;
        if (clipIndex == lastClipEditorIndex && id.equals(lastId)) {
            return;
        }
        lastClipEditorIndex = clipIndex;
        lastClipEditorFilm = id.isEmpty() ? null : id;
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(id);
        buf.writeInt(clipIndex);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_CLIP_EDITOR_FOCUS, (PacketByteBuf)buf);
    }

    public static void flushPendingCursor() {
        PendingCursor pending = pendingCursor;
        if (pending == null || System.currentTimeMillis() - lastCursorSentMs < CURSOR_SEND_INTERVAL_MS) {
            return;
        }
        pendingCursor = null;
        try {
            sendCursorPosition(pending.filmId(), pending.editorType(), pending.tick(), pending.row(),
                pending.selectedIndices(), pending.playheadTick());
        } catch (Exception e) {
            LOGGER.debug("Could not send pending cursor position", e);
        }
    }

    public static void sendFilmSelection(String filmId) {
        if (!isBBSTogetherOnServer) {
            return;
        }
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) {
            return;
        }
        if (filmId != null && !filmId.isEmpty()) {
            lastLocalFilmId = filmId;
        }
        /* Resend the same clip's focus if the editor is reopened after deselecting or switching films. */
        String selected = filmId == null ? "" : filmId;
        if (selected.isEmpty() || !selected.equals(lastClipEditorFilm)) {
            lastClipEditorIndex = Integer.MIN_VALUE;
            lastClipEditorFilm = null;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(filmId == null ? "" : filmId);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_FILM_SELECTION, (PacketByteBuf)buf);
    }

    public static void sendFilmScreen(String filmId) {
        if (!isBBSTogetherOnServer) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(filmId == null ? "" : filmId);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_FILM_SCREEN, (PacketByteBuf)buf);
    }

    public static void sendReplaySelection(String filmId, int replayIndex) {
        if (!isBBSTogetherOnServer || RemoteSyncApplyDepth.isApplyingRemoteSync()) {
            return;
        }
        if (replayIndex >= 0) {
            lastLocalReplayIdx = replayIndex;
        }
        together_setLocalReplaySelection(filmId, replayIndex);
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(filmId);
        buf.writeInt(replayIndex);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_REPLAY_SELECTION, (PacketByteBuf)buf);
    }

    public static void sendReplayFormLock(String filmId, int replayIndex, boolean locked) {
        if (!isBBSTogetherOnServer) {
            return;
        }
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(filmId);
        buf.writeInt(replayIndex);
        buf.writeBoolean(locked);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_REPLAY_FORM_LOCK, (PacketByteBuf)buf);
    }

    static long clientMaxAssetBytes() {
        int local = TogetherSettings.getAssetSyncMaxMb();
        int limit = local > 0 ? Math.min(2048, local) : 2048;
        if (serverAssetMaxMb > 0) limit = Math.min(limit, serverAssetMaxMb);
        return (long) limit * 1024L * 1024L;
    }

    /** Keep background uploads and editor packets from interleaving on the shared crusher. */
    private static void sendCrusher(PlayerEntity player, Identifier id, byte[] payload, java.util.function.Consumer<PacketByteBuf> consumer) {
        synchronized (crusher) {
            crusher.send(player, id, payload, consumer);
        }
    }

    private static void sendCrusher(PlayerEntity player, Identifier id, BaseType data, java.util.function.Consumer<PacketByteBuf> consumer) {
        synchronized (crusher) {
            crusher.send(player, id, data, consumer);
        }
    }

    /**
     * Coop accept/decline. When the invitee is on another branch, its full editor film rides
     * along so the server can commit everything (camera clips included) before switching.
     */
    public static void sendCoopRespond(long sessionId, boolean accept, Film film, String branch) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (!isConnected() || mc.player == null) {
            return;
        }
        byte[] payload;

        try {
            payload = film == null ? new byte[0] : DataStorageUtils.writeToBytes(film.toData());
        } catch (Exception e) {
            LOGGER.warn("Could not serialize the cooperative take. Using the server branch copy", e);
            payload = new byte[0];
        }

        sendCrusher((PlayerEntity) mc.player, TogetherServerNetwork.SERVER_COOP_RESPOND, payload, buf -> {
            buf.writeLong(sessionId);
            buf.writeBoolean(accept);
            buf.writeString(branch == null ? "" : branch, 256);
        });
    }

    private static long uploadIntervalMs() {
        try {
            return ((Number)TogetherSettings.assetUploadIntervalMs.get()).longValue();
        }
        catch (Exception e) {
            return 200L;
        }
    }

    private static long uploadBatchBytes() {
        try {
            return Math.max(30_720L, ((Number)TogetherSettings.assetUploadBatchKb.get()).longValue() * 1024L);
        }
        catch (Exception e) {
            return 512L * 1024L;
        }
    }

    /** This client's share of its own uplink, metered in bytes rather than "sleep between
     * batches" (which lets every upload run at line speed right after each sleep). */
    private static final mchorse.bbs_together.utils.TokenBucket UPLOAD_BUDGET = new mchorse.bbs_together.utils.TokenBucket(0L);
    private static int uploadBudgetKbps = -1;

    private static mchorse.bbs_together.utils.TokenBucket uploadBudget() {
        int kbps;
        try {
            kbps = TogetherSettings.getAssetUploadKbps();
        }
        catch (Exception e) {
            kbps = TogetherSettings.DEFAULT_ASSET_UPLOAD_KBPS;
        }
        if (kbps != uploadBudgetKbps) {
            uploadBudgetKbps = kbps;
            UPLOAD_BUDGET.setRate((long)kbps * 1024L);
        }
        return UPLOAD_BUDGET;
    }

    /** Keep the original manifest timestamp across slices and retries. */
    private static void sendAssetUploadSliced(TogetherClientConsent.Session session, File f,
                                                AssetUploadReview.Candidate item, String base, AssetBundle.Header bundle) throws Exception {
        String relPath = item.path();
        long size = item.local().size();
        long batchBytes = Math.max(uploadBatchBytes(), (size + 4095L) / 4096L);
        long interval = uploadIntervalMs();
        int totalSlices = (int)Math.max(1L, (size + batchBytes - 1L) / batchBytes);
        UploadAck ack = new UploadAck(item.local().sha256());
        synchronized (session) {
            if (!session.active()) return;
            if (uploadAcks.putIfAbsent(relPath, ack) != null) throw new IOException("Upload already pending");
        }
        try {
            try (FileChannel ch = FileChannel.open(f.toPath(), StandardOpenOption.READ)){
                for (int seq = 0; seq < totalSlices; ++seq) {
                    if (!session.active()) return;
                    long offset = (long)seq * batchBytes;
                    int len = (int)Math.min(batchBytes, size - offset);
                    ByteBuffer bb = ByteBuffer.allocate(len);
                    while (bb.hasRemaining()) {
                        int r = ch.read(bb, offset + (long)bb.position());
                        if (r < 0) break;
                    }
                    if (bb.hasRemaining()) {
                        throw new IOException("short read while slicing " + relPath);
                    }
                    final byte[] slice = bb.array();
                    final int fSeq = seq;
                    /* Wait for budget before the bytes leave, so a 50 MB model cannot fill the
                     * uplink in one go and starve our own keepalives. */
                    long budgetWaitNs = uploadBudget().reserve(slice.length);
                    if (budgetWaitNs > 0L) {
                        Thread.sleep(budgetWaitNs / 1_000_000L);
                    }
                    synchronized (session) {
                        if (!session.active()) return;
                        if (!AssetUploadReview.allowed(relPath) || (!item.manual() && !TogetherSettings.assetSyncUpload.get())) {
                            throw new UploadRejectedException("no_permission", "Upload permission changed");
                        }
                        AssetSyncTracker.active(relPath, AssetSyncTracker.Dir.UPLOAD);
                        sendCrusher(MinecraftClient.getInstance().player, TogetherServerNetwork.SERVER_ASSET_UPLOAD, slice, pbuf -> {
                            pbuf.writeUuid(ack.task);
                            pbuf.writeString(relPath, AssetPaths.MAX_PATH);
                            pbuf.writeInt(fSeq);
                            pbuf.writeInt(totalSlices);
                            pbuf.writeLong(size);
                            pbuf.writeString(ack.digest, 64);
                            pbuf.writeString(base, 64);
                            if (bundle != null) {
                                pbuf.writeUuid(bundle.id());
                                pbuf.writeInt(bundle.index());
                                pbuf.writeInt(bundle.count());
                                pbuf.writeString(bundle.base(), 64);
                            }
                        });
                    }
                    /* An early rejection (bad path, lock, stale base) fails the whole upload; stop
                     * slicing instead of pushing the remaining bytes into the void. */
                    if (ack.done && !ack.ok) {
                        break;
                    }
                    /* The fixed sleep is the fallback when no byte budget is configured; the
                     * bucket above already meters the slice, so sleeping again only halves the speed. */
                    if (seq < totalSlices - 1 && interval > 0L && uploadBudgetKbps <= 0) {
                        Thread.sleep(Math.min(interval, 50L));
                    }
                }
            }
            awaitUploadAck(session, relPath, ack);
            if (bundle != null) {
                if (bundle.last() == "staged".equals(ack.code)) throw new UploadRejectedException("bad_seq", "Unexpected batch receipt");
                return;
            }
            synchronized (session) {
                if (!session.active()) return;
                AssetSyncTracker.done(relPath);
                session.sharedDigests.put(relPath, ack.digest);
            }
        }
        finally {
            uploadAcks.remove(relPath, ack);
        }
    }

    /** Block until the server acks (or rejects) this upload. Times out as a transient failure so
     *  the retry wrapper resends instead of pretending a dropped file succeeded. */
    private static void awaitUploadAck(TogetherClientConsent.Session session, String relPath, UploadAck ack) throws UploadRejectedException {
        long deadline = System.currentTimeMillis() + UPLOAD_ACK_TIMEOUT_MS;
        while (session.active() && !ack.done) {
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0L) {
                throw new UploadRejectedException("ack_timeout", "server did not acknowledge " + relPath);
            }
            try {
                if (ack.latch.await(Math.min(remaining, 15_000L), TimeUnit.MILLISECONDS)) {
                    break;
                }
            }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new UploadRejectedException("interrupted", "interrupted waiting for ack " + relPath);
            }
            synchronized (session) {
                if (!session.active()) return;
                AssetSyncTracker.active(relPath, AssetSyncTracker.Dir.UPLOAD);
            }
        }
        if (session.active() && !ack.ok) {
            throw new UploadRejectedException(ack.code, "server rejected " + relPath + " (" + ack.code + ")");
        }
    }

    /** Slice, upload and retry with backoff. A definitive rejection fails immediately; a timeout
     *  or transport error is retried, because the server may simply have dropped the receipt. */
    private static void sendAssetUploadWithRetry(TogetherClientConsent.Session session, File f,
                                                   AssetUploadReview.Candidate item, String base, AssetBundle.Header bundle) throws Exception {
        String relPath = item.path();
        Exception last = null;
        for (int attempt = 1; attempt <= UPLOAD_MAX_ATTEMPTS; ++attempt) {
            try {
                if (!session.active()) return;
                if (attempt > 1 && !item.local().equals(AssetTransferClient.LocalFile.read(f.toPath()))) {
                    throw new UploadRejectedException("local_change", "Local asset changed");
                }
                sendAssetUploadSliced(session, f, item, base, bundle);
                return;
            }
            catch (UploadRejectedException e) {
                last = e;
                if (!isTransientUploadCode(e.code)) {
                    throw e;
                }
            }
            catch (Exception e) {
                last = e;
            }
            if (!session.active()) return;
            if (attempt < UPLOAD_MAX_ATTEMPTS) {
                LOGGER.warn("[BBS Assets] Upload attempt " + attempt + " failed for " + relPath + " (" + last.getMessage() + "), retrying");
                Thread.sleep(2000L * attempt);
            }
        }
        throw last != null ? last : new IOException("upload failed");
    }

    private static boolean isTransientUploadCode(String code) {
        return "busy".equals(code) || "ack_timeout".equals(code) || "io_error".equals(code) || "interrupted".equals(code)
            || "missing_part".equals(code);
    }

    public static void requestModelResync() {
        startManualScan(AssetScan.MANUAL_DOWNLOAD);
    }

    public static void forceUploadModels() {
        startManualScan(AssetScan.MANUAL_UPLOAD);
    }

    private static void startManualScan(AssetScan mode) {
        if (!isBBSTogetherOnServer || TogetherClientConsent.session() == null
            || MinecraftClient.getInstance().isIntegratedServerRunning()) return;
        resyncMode = mode;
        AssetSyncTracker.beginScan();
        sendManifestVersionQuery();
    }

    static void sendManifestVersionQuery() {
        TogetherClientConsent.Session session = TogetherClientConsent.session();
        if (session == null || !isBBSTogetherOnServer || MinecraftClient.getInstance().isIntegratedServerRunning()) return;
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeLong(AssetTransferClient.version(session));
        TogetherClientNetworking.send(TogetherServerNetwork.SERVER_ASSET_RESYNC, buf);
    }

    public static void sendSyncPref() {
        if (!isBBSTogetherOnServer || MinecraftClient.getInstance().player == null) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeBoolean(TogetherSettings.assetSyncDownload.get());
        TogetherClientNetworking.send(TogetherServerNetwork.SERVER_SYNC_PREF, buf);
    }

    private static void purgeStaleTransferTemps() {
        File assetsFolder = BBSMod.getAssetsFolder();
        if (assetsFolder == null || !assetsFolder.exists()) {
            return;
        }
        Thread thread = new Thread(() -> {
            long removed = 0L;
            int count = 0;
            try (var stream = Files.walk(assetsFolder.toPath())) {
                List<Path> temps = stream.filter(Files::isRegularFile)
                    .filter(path -> AssetPaths.isTransferTemp(path.getFileName().toString()))
                    .toList();
                for (Path path : temps) {
                    try {
                        long size = Files.size(path);
                        if (Files.deleteIfExists(path)) {
                            removed += size;
                            count++;
                        }
                    } catch (IOException e) {
                        LOGGER.debug("Could not remove temporary asset {}", path, e);
                    }
                }
            } catch (IOException | java.io.UncheckedIOException e) {
                LOGGER.warn("Could not scan for temporary assets", e);
            }
            if (count > 0) {
                LOGGER.info("Removed {} temporary asset files ({} MiB)", count, removed / (1024L * 1024L));
            }
        }, "BBSTogether-TempCleanup");
        thread.setDaemon(true);
        thread.start();
    }

    /** Terminal fate of one uploaded file. An empty path rejects every pending upload (the server
     *  refuses at account level before it knows the file), so waiters fail fast. */
    private static void handleAssetUploadAck(PacketByteBuf buf) {
        if (buf == null) {
            return;
        }
        UUID task = buf.readUuid();
        String path = buf.readString(AssetPaths.MAX_PATH);
        String digest = buf.readString(64);
        boolean ok = buf.readBoolean();
        String code = buf.readString(64);
        if (path.isEmpty()) {
            for (UploadAck pending : uploadAcks.values()) {
                pending.complete(false, code);
            }
            return;
        }
        UploadAck pending = uploadAcks.get(path);
        if (pending != null) pending.receive(task, digest, ok, code);
    }

    public static void stripRecordingCommands(Replay replay) {
        try {
            if (replay.actions == null) {
                return;
            }
            List<Clip> allClips = replay.actions.getClips(Clip.class);
            if (allClips == null || allClips.isEmpty()) {
                return;
            }
            int maxTick = 0;
            for (Clip clip : allClips) {
                maxTick = Math.max(maxTick, (Integer)clip.tick.get() + (Integer)clip.duration.get());
            }
            int trimThreshold = maxTick - 5;
            List<Clip> toRemove = new ArrayList<>();
            for (Clip clip : allClips) {
                if ((Integer)clip.tick.get() >= trimThreshold) {
                    toRemove.add(clip);
                    continue;
                }
                try {
                    String serialized = clip.toData().toString();
                    if (!serialized.contains("bbstogether")) continue;
                    toRemove.add(clip);
                }
                catch (Exception exception) {
                    LOGGER.debug("Could not inspect recorded action", exception);
                }
            }
            for (Clip clip : toRemove) {
                replay.actions.remove(clip);
            }
        }
        catch (Exception e) {
            LOGGER.warn("Could not filter recording commands", e);
        }
    }

    public static boolean sendFilmSnapshot(Identifier channel, String filmId, Film film) {
        var player = MinecraftClient.getInstance().player;
        String branch = filmBranch(filmId);
        if (!isConnected() || player == null || film == null || branch.isEmpty()) return false;
        sendCrusher(player, channel, film.toData(), buf -> {
            buf.writeString(filmId);
            buf.writeString(branch);
        });
        return true;
    }

    public static void sendRecordingFinished(String filmId, int replayIndex, BaseType data) {
        var player = MinecraftClient.getInstance().player;
        if (!isConnected() || player == null) return;
        sendCrusher(player, TogetherServerNetwork.SERVER_RECORDING_FINISHED, data, buf -> {
            buf.writeString(filmId);
            buf.writeString(filmBranch(filmId));
            buf.writeInt(replayIndex);
        });
    }

    public static void sendFilmSaveSync(String filmId, Film film) {
        sendFilmSaveSync(filmId, film, false);
    }

    /** Hand the whole film to the server; {@code commit} makes the save button also record a commit. */
    public static void sendFilmSaveSync(String filmId, Film film, boolean commit) {
        var player = MinecraftClient.getInstance().player;
        if (!isConnected() || player == null || film == null || filmId == null || filmId.isEmpty()) {
            return;
        }
        sendCrusher(player, TogetherServerNetwork.SERVER_FILM_SAVE_SYNC, film.toData(), buf -> {
            buf.writeString(filmId);
            buf.writeString(filmBranch(filmId));
            buf.writeBoolean(commit);
        });
    }

    public static void sendReplayStructure(ReplayStructureRecovery.Structure structure, List<Replay> previous, BaseType replays) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || !isConnected()) {
            return;
        }

        String branch = filmBranch(structure.filmId());
        if (branch.isEmpty()) {
            return;
        }

        List<String> previousIds = previous.stream().map(Replay::getId).toList();
        PacketByteBuf buf = PacketByteBufs.create();
        try {
            ReplayStructureRecovery.writePayload(buf, branch, structure, previousIds, replays);
            byte[] payload = new byte[buf.readableBytes()];
            buf.readBytes(payload);
            sendCrusher(client.player, ReplayStructureRecovery.getServerReplayStructureChannel(), payload, null);
            evictCachedFilm(structure.filmId());
        }
        finally {
            buf.release();
        }
    }

    public static void sendSyncData(String filmId, BaseValue value) {
        if (!isBBSTogetherOnServer) {
            return;
        }
        // POV factories are client-only. Send the serialized track for edits within it.
        for (BaseValue parent = value.getParent(); parent != null; parent = parent.getParent()) {
            if (parent.getParent() instanceof mchorse.bbs_mod.film.replays.ReplayKeyframes && PovData.track(parent.getId())) {
                value = parent;
                break;
            }
        }
        sendSyncDataPayload(filmId, value.getPath().strings, value.toData());
    }

    public static void sendSyncDataWithPath(String filmId, List<String> pathStrings, BaseValue value) {
        if (!isBBSTogetherOnServer) {
            return;
        }
        if (MinecraftClient.getInstance().player == null) {
            return;
        }
        sendSyncDataPayload(filmId, pathStrings, value.toData());
    }

    /** Undo flushes the recorded edit because the live value has already been rolled back. */
    public static void sendSyncDataPayload(String filmId, List<String> pathStrings, BaseType payload) {
        if (!isBBSTogetherOnServer) {
            return;
        }
        if (MinecraftClient.getInstance().player == null || payload == null) {
            return;
        }
        FilmSyncMetadata metadata = new FilmSyncMetadata(filmId, filmBranch(filmId), pathStrings);
        sendCrusher(MinecraftClient.getInstance().player, TogetherServerNetwork.SERVER_FILM_DATA_SYNC, payload, metadata::writeToServer);
        if (FilmSyncMetadata.cameraTrack(FilmSyncMetadata.relativePath(filmId, pathStrings))) {
            evictCachedFilm(filmId);
        }
    }

    /** One subtree of an undo/redo entry, as sent to the server for guarded replay. */
    public static class UndoChangePayload {
        public final List<String> path;
        public final BaseType data;
        public final BaseType expected;

        public UndoChangePayload(List<String> path, BaseType data, BaseType expected) {
            this.path = path;
            this.data = data;
            this.expected = expected;
        }
    }

    public static void sendUndoSync(String filmId, List<UndoChangePayload> changes) {
        if (!isBBSTogetherOnServer || changes.isEmpty() || MinecraftClient.getInstance().player == null) {
            return;
        }
        // Keep both snapshots in the chunked payload so large timelines fit.
        PacketByteBuf layout = PacketByteBufs.create();
        try {
            layout.writeString(filmId);
            layout.writeInt(changes.size());
            boolean cameraChanged = false;
            for (UndoChangePayload change : changes) {
                FilmSyncMetadata.writePath(layout, change.path);
                FilmSyncMetadata.writeUndoValue(layout, change.data);
                FilmSyncMetadata.writeUndoValue(layout, change.expected);
                cameraChanged |= FilmSyncMetadata.cameraTrack(change.path);
            }
            layout.writeString(filmBranch(filmId));
            byte[] payload = new byte[layout.readableBytes()];
            layout.readBytes(payload);
            sendCrusher(MinecraftClient.getInstance().player, TogetherServerNetwork.SERVER_UNDO_SYNC, payload, null);
            if (cameraChanged) evictCachedFilm(filmId);
        } finally {
            layout.release();
        }
    }

    static void parseFilmTransfer(Runnable parse) {
        FILM_PARSE_EXECUTOR.execute(parse);
    }

    static void cancelPendingCheckout(UUID request) {
        pendingBranchCheckouts.entrySet().removeIf(entry -> entry.getValue().request().equals(request));
    }

    static void acceptCoopFilm(FilmTransferOffer offer, MapType data) {
        String filmId = offer.film();
        if (!offer.branch().equals(filmBranch(filmId))) {
            UIDashboard dashboard = BBSModClient.getDashboardIfCreated();
            UIFilmPanel panel = dashboard == null ? null : (UIFilmPanel)dashboard.getPanel(UIFilmPanel.class);
            if (panel != null && panel.getData() != null && filmId.equals(panel.getData().getId())) {
                together_applyHiddenFilmDataUpdate(panel, data);
            }
            setFilmBranch(filmId, offer.branch());
        }
        cacheFilmData(filmId, offer.branch(), data);
    }

    static void applyFilmTransfer(FilmTransferOffer offer, MapType data) {
        switch (offer.purpose()) {
            case BRANCH, CHECKOUT -> applyFilmBranchState(offer.film(), offer.branch(), data);
            case SAVE -> applyFilmSaved(offer.film(), data, offer.branch());
            case COMMIT_DIFF -> FilmCommitClient.setDiff(offer.film(), offer.revision(), data);
            case COMMIT_HEAD -> FilmCommitClient.setHead(offer.film(), offer.revision(), data);
            default -> throw new IllegalArgumentException("Expected a collaborative film transfer");
        }
    }

    /** A branch state is authoritative: always replace the local film and branch, no matter
     * how long ago the checkout was clicked or what the pending timer says. */
    private static void applyFilmBranchState(String filmId, String branch, BaseType data) {
        pendingBranchCheckouts.remove(filmId);

        if (branch != null && !branch.isEmpty()) {
            setFilmBranch(filmId, branch);
        }

        /* A cache hit already put exactly this film on screen; reassigning the whole Film and
         * rebuilding its entities is the expensive part of opening, so skip it when the
         * authoritative copy did not actually change. */
        MapType cached = cachedFilmData(filmId);
        boolean unchanged = cached != null && BaseType.equals(cached, data);

        cacheFilmData(filmId, branch, data);

        if (!unchanged) {
            applyFullFilmPacket(filmId, data, true);
        }
    }

    private static void applyFilmSaved(String filmId, BaseType data, String branch) {
        String pending = TogetherClientNetwork.pendingCheckoutBranch(filmId);
        String previous = TogetherClientNetwork.filmBranch(filmId);
        if (branch != null && !branch.isEmpty()) {
            /* Accept the new branch the checkout is waiting for, or the branch we already
             * hold (a normal save / a failed checkout). Anything else is an in-flight packet
             * from the branch we just left. */
            if (!previous.isEmpty() && !branch.equals(previous) && !branch.equals(pending)) {
                return;
            }
            if (pending != null && branch.equals(pending)) {
                pendingBranchCheckouts.remove(filmId);
            }
        } else if (pending != null) {
            return;
        }
        boolean branchChange = branch != null && !branch.isEmpty()
            && (previous.isEmpty() || !previous.equals(branch));
        if (branch != null && !branch.isEmpty()) {
            /* The server only sends a branch's data to players on that branch; a checkout
             * arrives through the same packet, so accepting it also moves our local branch. */
            setFilmBranch(filmId, branch);
        }

        cacheFilmData(filmId, branch == null || branch.isEmpty() ? filmBranch(filmId) : branch, data);
        applyFullFilmPacket(filmId, data, branchChange);
    }

    /** Apply one complete film copy to the open editor, or just the local/hidden copy. */
    private static void applyFullFilmPacket(String filmId, BaseType data, boolean force) {
        UIDashboard dashboard = getDashboardIfOpen();
        UIFilmPanel panel = dashboard == null ? null : (UIFilmPanel)dashboard.getPanel(UIFilmPanel.class);
        boolean visible = panel != null && panel.getData() != null && ((Film)panel.getData()).getId().equals(filmId) && panel.isVisible();

        if (visible) {
            /* A branch switch/initial load is authoritative even when the incoming branch has
             * no camera clips; the old guards only make sense for same-branch live updates. */
            applyFilmDataUpdate(panel, data.asMap(), force);
            together_notifyFilmSyncApplied(panel, filmId);
            TogetherEditSyncQueue.markChanged();
            TogetherEditSyncQueue.markCommitted();
            return;
        }

        UIDashboard created = BBSModClient.getDashboardIfCreated();
        UIFilmPanel hiddenPanel = created == null ? null : (UIFilmPanel)created.getPanel(UIFilmPanel.class);

        if (hiddenPanel != null && hiddenPanel.getData() != null && ((Film)hiddenPanel.getData()).getId().equals(filmId)) {
            together_applyHiddenFilmDataUpdate(hiddenPanel, data.asMap());
        }

        TogetherEditSyncQueue.markChanged();
        TogetherEditSyncQueue.markCommitted();
    }

    private static void applyFilmDataUpdate(UIFilmPanel panel, MapType data, boolean force) {
        List<Integer> cameraSel = together_copyClipSelection(panel.cameraEditor);
        List<Integer> actionSel = together_copyClipSelection(panel.actionEditor);
        Map<String, List<Integer>> keyframeSel = together_copyKeyframeSelection(panel);
        Film film = (Film)panel.getData();
        int currentIdx = together_getCurrentReplayIndex(panel, film);
        if (!force && together_wouldClearLocalCamera(film, data)) {
            return;
        }
        Film incoming = new Film();
        incoming.fromData((BaseType)data);
        if (!force && together_clipCount(film.camera) > 0 && together_clipCount(incoming.camera) == 0) {
            return;
        }
        int remappedIdx = together_remapReplayIndex(film.replays.getList(), incoming.replays.getList(), currentIdx);
        together_remapClientReplaySelections(film.getId(), film, incoming);
        /* Edits queued locally but not handed to the network yet must survive a live full-film
         * broadcast; otherwise the merged save would still look rolled back to this player. */
        List<TogetherPendingEdit> pending = force ? new ArrayList<>() : together_capturePendingEdits(film);
        RemoteSyncApplyDepth.beginRemoteSyncApply();
        try {
            if (force || !pending.isEmpty()) {
                TogetherEditSyncQueue.clear();
            }
            film.fromData(incoming.toData());
            if (!pending.isEmpty()) {
                together_reapplyPendingEdits(film, pending);
            }
            if (!CameraKeyframeSync.hasCameraKeyframeEditor(panel)) {
                panel.fillData();
            }
            if (panel.replayEditor.replaysList != null && panel.replayEditor.replaysList.replays != null) {
                panel.replayEditor.replaysList.replays.refreshReplayList();
                panel.replayEditor.replaysList.replays.update();
            }
            panel.getController().createEntities();
            List<Replay> replays = ((Film)panel.getData()).replays.getList();
            together_restoreReplaySelection(panel, replays, remappedIdx);
        }
        finally {
            RemoteSyncApplyDepth.endRemoteSyncApply();
        }
        together_restoreClipSelection(panel.cameraEditor, cameraSel);
        together_restoreClipSelection(panel.actionEditor, actionSel);
        together_restoreKeyframeSelection(panel, keyframeSel);
        UIKeyframeEditor keyframeEditor = panel.replayEditor.keyframeEditor;
        if (keyframeEditor != null && keyframeEditor.view != null) {
            keyframeEditor.view.getGraph().pickSelected();
        }
        int reconfirmedIdx = together_getCurrentReplayIndex(panel, (Film)panel.getData());
        together_setLocalReplaySelection(((Film)panel.getData()).getId(), reconfirmedIdx);
        sendReplaySelection(((Film)panel.getData()).getId(), reconfirmedIdx);
        ReplayBackupSlots.reannounceReplaySelectionAfterFullSync(panel);
    }

    private static final class TogetherPendingEdit {
        private final List<String> path;
        private final BaseType data;
        private final String strictClipAnchor;
        private final String looseClipAnchor;

        private TogetherPendingEdit(List<String> path, BaseType data, String strictClipAnchor, String looseClipAnchor) {
            this.path = path;
            this.data = data;
            this.strictClipAnchor = strictClipAnchor;
            this.looseClipAnchor = looseClipAnchor;
        }
    }

    private static List<TogetherPendingEdit> together_capturePendingEdits(Film film) {
        List<TogetherPendingEdit> edits = new ArrayList<>();
        for (BaseValue value : TogetherEditSyncQueue.pending()) {
            BaseType payload = value.toData();
            List<String> path = value.getPathSegments();
            if (payload == null || path.isEmpty()) continue;
            MapType clip = together_clipAt(film, path);
            String strict = clip == null ? null : together_clipAnchor(clip, true);
            String loose = clip == null ? null : together_clipAnchor(clip, false);
            edits.add(new TogetherPendingEdit(path, payload.copy(), strict, loose));
        }
        return edits;
    }

    private static void together_reapplyPendingEdits(Film film, List<TogetherPendingEdit> pending) {
        for (TogetherPendingEdit edit : pending) {
            List<String> path = new ArrayList<>(edit.path);
            int offset = together_applyPathOffset(film, path);
            if (edit.strictClipAnchor != null && offset + 1 < path.size() && "camera".equals(path.get(offset))) {
                int index = together_findClipIndex(film, edit.strictClipAnchor, true);
                if (index < 0) {
                    index = together_findClipIndex(film, edit.looseClipAnchor, false);
                }
                if (index < 0) continue;
                path.set(offset + 1, String.valueOf(index));
            }
            if (!applyAtPath((BaseValueGroup)film, path, offset, edit.data)) continue;
            BaseValue restored = together_resolveAtPath((BaseValueGroup)film, path, offset);
            if (restored != null) {
                TogetherEditSyncQueue.add(restored);
            }
        }
    }

    private static MapType together_clipAt(Film film, List<String> path) {
        int offset = together_applyPathOffset(film, path);
        if (offset + 1 >= path.size() || !"camera".equals(path.get(offset))) return null;
        int index;
        try {
            index = Integer.parseInt(path.get(offset + 1));
        } catch (NumberFormatException e) {
            return null;
        }
        BaseType camera = film.camera.toData();
        if (camera == null || !camera.isList() || index < 0 || index >= camera.asList().size()) return null;
        BaseType clip = camera.asList().get(index);
        return clip.isMap() ? clip.asMap() : null;
    }

    private static String together_clipAnchor(MapType clip, boolean includeTitle) {
        String anchor = together_anchorPart(clip.get("type")) + "\0" + together_anchorPart(clip.get("layer")) + "\0" + together_anchorPart(clip.get("tick"));
        return includeTitle ? anchor + "\0" + together_anchorPart(clip.get("title")) : anchor;
    }

    private static String together_anchorPart(BaseType value) {
        if (value == null) return "";
        if (value.isString()) return value.asString();
        if (value.isNumeric()) return Double.toString(value.asNumeric().doubleValue());
        return value.toString();
    }

    private static int together_findClipIndex(Film film, String anchor, boolean includeTitle) {
        if (anchor == null) return -1;
        BaseType camera = film.camera.toData();
        if (camera == null || !camera.isList()) return -1;
        for (int i = 0; i < camera.asList().size(); i++) {
            BaseType clip = camera.asList().get(i);
            if (clip.isMap() && anchor.equals(together_clipAnchor(clip.asMap(), includeTitle))) {
                return i;
            }
        }
        return -1;
    }

    private static BaseValue together_resolveAtPath(BaseValueGroup current, List<String> path, int depth) {
        if (depth >= path.size()) return null;
        String segment = path.get(depth);
        BaseValue child = current.get(segment);
        if (current instanceof Replays && child == null) {
            try {
                int index = Integer.parseInt(segment);
                if (index >= 0 && index < ((Replays)current).getList().size()) {
                    child = ((Replays)current).getList().get(index);
                }
            } catch (NumberFormatException ignored) {}
        }
        if (child == null) return null;
        if (depth == path.size() - 1) return child;
        return child instanceof BaseValueGroup ? together_resolveAtPath((BaseValueGroup)child, path, depth + 1) : null;
    }

    private static void handleFilmDeletedPacket(MinecraftClient client, String filmId) {
        client.execute(() -> {
            UIFilmPanel panel;
            filmBranches.remove(filmId);
            evictCachedFilm(filmId);
            commitSelections.remove(filmId);
            playerCommitPositions.remove(filmId);
            UIDashboard dashboard = TogetherClientNetwork.getDashboardIfOpen();
            UIFilmPanel uIFilmPanel = panel = dashboard == null ? null : (UIFilmPanel)dashboard.getPanel(UIFilmPanel.class);
            if (panel != null) {
                if (panel.getData() != null && ((Film)panel.getData()).getId().equals(filmId)) {
                    panel.fill(null);
                }
                panel.requestNames();
            }
        });
    }

    public static void renameFilmState(String oldId, String newId) {
        String branch = filmBranches.remove(oldId);
        if (branch != null) filmBranches.put(newId, branch);
        renameCachedFilm(oldId, newId);
        ConcurrentHashMap<UUID, String> selections = commitSelections.remove(oldId);
        if (selections != null) commitSelections.put(newId, selections);
        ConcurrentHashMap<UUID, String> positions = playerCommitPositions.remove(oldId);
        if (positions != null) playerCommitPositions.put(newId, positions);
    }

    private static void handleFilmRenamedPacket(MinecraftClient client, String oldId, String newId) {
        client.execute(() -> {
            UIFilmPanel panel;
            renameFilmState(oldId, newId);
            UIDashboard dashboard = TogetherClientNetwork.getDashboardIfOpen();
            UIFilmPanel uIFilmPanel = panel = dashboard == null ? null : (UIFilmPanel)dashboard.getPanel(UIFilmPanel.class);
            if (panel != null) {
                if (panel.getData() != null && ((Film)panel.getData()).getId().equals(oldId)) {
                    ((Film)panel.getData()).setId(newId);
                }
                panel.requestNames();
            }
        });
    }

    private static void handleFilmListChangedPacket(MinecraftClient client) {
        client.execute(() -> {
            UIFilmPanel panel;
            UIDashboard dashboard = TogetherClientNetwork.getDashboardIfOpen();
            UIFilmPanel uIFilmPanel = panel = dashboard == null ? null : (UIFilmPanel)dashboard.getPanel(UIFilmPanel.class);
            if (panel != null) {
                panel.requestNames();
            }
        });
    }

    public static void sendFilmListChanged() {
        if (!isBBSTogetherOnServer) {
            return;
        }
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_FILM_LIST_CHANGED, (PacketByteBuf)PacketByteBufs.create());
    }

    /* Server behavior log */

    /** Ask the server for behavior entries newer than {@code afterId} (0 = full snapshot).
     * The client's data version rides along: a lagging version gets a full snapshot back. */
    public static void sendBehaviorQuery(long afterId) {
        if (!isBBSTogetherOnServer || MinecraftClient.getInstance().player == null) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeLong(afterId);
        buf.writeLong(behaviorVersion);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_BEHAVIOR_QUERY, (PacketByteBuf)buf);
    }

    /** Report a client-side action (model editor save) to the server log. */
    public static void sendBehaviorReport(int subType, String target, List<String> items) {
        if (!isBBSTogetherOnServer || MinecraftClient.getInstance().player == null) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeInt(subType);
        buf.writeString(target == null ? "" : target);
        buf.writeInt(items == null ? 0 : Math.min(items.size(), 64));
        if (items != null) {
            for (int i = 0; i < Math.min(items.size(), 64); ++i) {
                buf.writeString(items.get(i));
            }
        }
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_BEHAVIOR_REPORT, (PacketByteBuf)buf);
    }

    /** Ask the server to (un)op a player; the server double checks the requester. */
    public static void sendSetOperator(UUID targetId, boolean op) {
        if (!isBBSTogetherOnServer || MinecraftClient.getInstance().player == null) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeUuid(targetId);
        buf.writeBoolean(op);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_SET_OPERATOR, (PacketByteBuf)buf);
    }

    /** Ask the server to wipe every log entry of a player (OP only, server re-checks). */
    public static void sendRemovePlayerLogs(UUID targetId) {
        if (!isBBSTogetherOnServer || MinecraftClient.getInstance().player == null) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeUuid(targetId);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_REMOVE_PLAYER_LOGS, (PacketByteBuf)buf);
    }

    /** Ask the server to set a player's BBS permission level (manager only, server re-checks). */
    public static void sendSetBbsOp(UUID targetId, int level) {
        if (!isBBSTogetherOnServer || MinecraftClient.getInstance().player == null) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeUuid(targetId);
        buf.writeInt(level);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_BBSOP_SET, (PacketByteBuf)buf);
    }

    /** Allow or deny one editable domain for a (level-1) player (manager only, server re-checks). */
    public static void sendSetBbsGrant(UUID targetId, String domainId, boolean allowed) {
        if (!isBBSTogetherOnServer || MinecraftClient.getInstance().player == null) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeUuid(targetId);
        buf.writeString(domainId);
        buf.writeBoolean(allowed);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_BBSOP_GRANT, (PacketByteBuf)buf);
    }

    /** Set / clear an asset lock (level-2 managers only, server re-checks). */
    public static void sendAssetLock(AssetLockType type, String assetId, AssetLockMode mode, Map<UUID, String> members) {
        if (!isBBSTogetherOnServer || type == null || assetId == null || MinecraftClient.getInstance().player == null) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(type.id);
        buf.writeString(assetId);
        buf.writeInt(mode == null ? -1 : mode.ordinal());
        if (mode == null || members == null) {
            buf.writeInt(0);
        } else {
            int count = Math.min(members.size(), 256);
            buf.writeInt(count);
            int written = 0;
            for (Map.Entry<UUID, String> entry : members.entrySet()) {
                if (written++ >= count) break;
                buf.writeUuid(entry.getKey());
                buf.writeString(entry.getValue() == null ? "" : entry.getValue());
            }
        }
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_ASSET_LOCK, (PacketByteBuf)buf);
    }

    /** Ask the server (as a logged request behavior) to delete a model; managers approve/deny it. */
    public static void sendModelDeleteRequest(String modelId) {
        if (!isBBSTogetherOnServer || MinecraftClient.getInstance().player == null) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(modelId == null ? "" : modelId);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_MODEL_DELETE_REQUEST, (PacketByteBuf)buf);
    }

    /** Approve or deny a pending model-delete request (manager only, server re-checks). */
    public static void sendModelDeleteDecision(long entryId, boolean approve) {
        if (!isBBSTogetherOnServer || MinecraftClient.getInstance().player == null) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeLong(entryId);
        buf.writeBoolean(approve);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_MODEL_DELETE_DECISION, (PacketByteBuf)buf);
    }

    private static void handleModelDeletedPacket(MinecraftClient client, String modelId) {
        if (!client.isIntegratedServerRunning()) {
            AssetTransferClient.reviewModelDeletion(client, TogetherClientConsent.session(), modelId);
        }
    }

    /**
     * Recursively delete assets/models/<modelId>/ and let the asset watchdog refresh the
     * model palette (ModelManager unloads, ModelFormSection rescans). Also used by the
     * model list's local-delete menu action. Returns whether anything was deleted.
     */
    public static boolean deleteLocalModelFolder(String modelId) {
        if (modelId == null || modelId.isEmpty() || modelId.contains("..")) {
            return false;
        }
        Path safeDir = AssetPaths.resolveSafe(BBSMod.getAssetsFolder(), "models/" + modelId);

        if (safeDir == null) {
            return false;
        }

        File modelDir = safeDir.toFile();
        if (!modelDir.isDirectory()) {
            return false;
        }
        boolean ok = true;
        try {
            Files.walkFileTree(modelDir.toPath(), new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.deleteIfExists(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                    Files.deleteIfExists(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
        }
        catch (Exception e) {
            LOGGER.warn("Could not remove local model {}", modelId, e);
            ok = false;
        }
        localOnlyModels.remove(modelId);
        BBSResources.markAssetsChanged();
        return ok;
    }

    private static void handlePermissionsPacket(MinecraftClient client, PacketByteBuf buf) {
        boolean op = buf.readBoolean();
        boolean manager = buf.readBoolean();
        client.execute(() -> {
            isOperator = op;
            isManager = manager;
        });
    }

    private static void handleBbsopSyncPacket(MinecraftClient client, PacketByteBuf buf) {
        int newLevel = buf.readInt();
        /* Level + optional domain whitelist (restricted level-1 editors). */
        java.util.List<String> whitelist = null;
        if (buf.readBoolean()) {
            int count = buf.readInt();
            whitelist = new java.util.ArrayList<>(count);
            for (int i = 0; i < count; ++i) {
                whitelist.add(buf.readString());
            }
        }
        java.util.List<String> finalWhitelist = whitelist;
        client.execute(() -> {
            mchorse.bbs_together.bbsop.BbsOpClientState.sync(newLevel, finalWhitelist);
        });
    }

    private static void handleAssetLocksPacket(MinecraftClient client, PacketByteBuf buf) {
        int count = Math.min(buf.readInt(), 4096);
        List<AssetLock> locks = new ArrayList<>(count);
        for (int i = 0; i < count; ++i) {
            try {
                AssetLockType type = AssetLockType.byId(buf.readString(32));
                String assetId = buf.readString(512);
                String owner = buf.readString(64);
                String ownerName = buf.readString(64);
                AssetLockMode mode = AssetLockMode.byOrdinal(buf.readInt());
                if (type == null || mode == null) {
                    return;
                }
                AssetLock lock = new AssetLock(type, assetId);
                if (!owner.isEmpty()) {
                    try {
                        lock.owner = UUID.fromString(owner);
                    }
                    catch (IllegalArgumentException ignored) {}
                }
                lock.ownerName = ownerName;
                lock.mode = mode;
                TogetherClientNetwork.readLockMembers(buf, lock.whitelist);
                TogetherClientNetwork.readLockMembers(buf, lock.blacklist);
                locks.add(lock);
            }
            catch (Exception e) {
                break;
            }
        }
        List<AssetLock> finalLocks = locks;
        client.execute(() -> {
            AssetLockClient.sync(finalLocks);
        });
    }

    private static void readLockMembers(PacketByteBuf buf, Map<UUID, String> target) {
        int count = Math.min(buf.readInt(), 256);
        for (int i = 0; i < count; ++i) {
            target.put(buf.readUuid(), buf.readString(64));
        }
    }

    private static void handleBehaviorListPacket(MinecraftClient client, PacketByteBuf buf) {
        crusher.receive(buf, (bytes, packetByteBuf) -> {
            BaseType data = DataStorageUtils.readFromBytes((byte[])bytes);
            if (!data.isMap()) {
                return;
            }
            MapType map = data.asMap();
            client.execute(() -> {
                isOperator = map.getBool("op");
                isManager = map.getBool("manager");
                long version = map.getLong("version");
                /* A version mismatch means entries were removed, merged or evicted since
                 * our last pull —replace everything, don't merge increments on top */
                boolean full = version != behaviorVersion;
                behaviorVersion = version;
                if (full) {
                    behaviorEntries.clear();
                }
                mchorse.bbs_mod.data.types.ListType behaviors = map.getList("behaviors");
                for (int i = 0; i < behaviors.size(); ++i) {
                    mchorse.bbs_together.behaviors.BehaviorEntry entry = mchorse.bbs_together.behaviors.BehaviorEntry.fromData(behaviors.getMap(i));
                    behaviorEntries.put(entry.id, entry);
                }
                if (map.has("players")) {
                    behaviorPlayers.clear();
                    mchorse.bbs_mod.data.types.ListType players = map.getList("players");
                    for (int i = 0; i < players.size(); ++i) {
                        mchorse.bbs_mod.data.types.MapType playerData = players.getMap(i);
                        mchorse.bbs_together.behaviors.PlayerRecord record = mchorse.bbs_together.behaviors.PlayerRecord.fromData(playerData);
                        if (record.id != null) {
                            record.op = playerData.getBool("isOp");
                            record.offline = playerData.getBool("offline");
                            record.bbsLevel = playerData.getInt("bbsop");
                            /* Key present (even empty string = every domain denied) means the
                             * level-1 editor is whitelist-restricted; key absent = unrestricted. */
                            record.bbsGrants = playerData.has("bbsopGrants") ? playerData.getString("bbsopGrants") : null;
                            behaviorPlayers.put(record.id, record);
                        }
                    }
                }
                behaviorDataStamp++;
            });
        });
    }

    /* Film commits */

    public static void sendCommitIndex() {
        if (!isBBSTogetherOnServer || MinecraftClient.getInstance().player == null) {
            return;
        }
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_COMMIT_INDEX, PacketByteBufs.create());
    }

    public static void sendCommitsQuery(String filmId) {
        if (!isBBSTogetherOnServer || filmId == null || MinecraftClient.getInstance().player == null) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(filmId);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_COMMITS_QUERY, (PacketByteBuf)buf);
    }

    public static void sendCommitDiff(String filmId, String commitId) {
        if (!isBBSTogetherOnServer || filmId == null || commitId == null || MinecraftClient.getInstance().player == null) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(filmId);
        buf.writeString(commitId);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_COMMIT_DIFF, (PacketByteBuf)buf);
    }

    public static void sendCommitHead(String filmId) {
        if (!isBBSTogetherOnServer || filmId == null || MinecraftClient.getInstance().player == null) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(filmId);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_COMMIT_HEAD, (PacketByteBuf)buf);
    }

    public static void sendCommitRename(String filmId, String commitId, String message) {
        if (!isBBSTogetherOnServer || filmId == null || commitId == null || MinecraftClient.getInstance().player == null) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(filmId);
        buf.writeString(commitId);
        buf.writeString(message == null ? "" : message);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_COMMIT_RENAME, (PacketByteBuf)buf);
    }

    /** Tell the server which commit this player is looking at (empty commit clears it). */
    public static void sendCommitSelection(String filmId, String commitId) {
        if (!isBBSTogetherOnServer || filmId == null || MinecraftClient.getInstance().player == null) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(filmId);
        buf.writeString(commitId == null ? "" : commitId);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_COMMIT_SELECTION, (PacketByteBuf)buf);
    }

    /** Players (other than the local one, filtered by the caller) looking at a commit. */
    public static List<UUID> commitWatchers(String filmId, String commitId) {
        Map<UUID, String> selections = filmId == null ? null : commitSelections.get(filmId);

        if (selections == null || commitId == null || commitId.isEmpty()) {
            return Collections.emptyList();
        }

        ArrayList<UUID> watchers = new ArrayList<>();

        for (Map.Entry<UUID, String> entry : selections.entrySet()) {
            if (commitId.equals(entry.getValue())) {
                watchers.add(entry.getKey());
            }
        }

        return watchers;
    }

    /** Players whose current branch head is this commit. */
    public static List<UUID> commitPositions(String filmId, String commitId) {
        Map<UUID, String> positions = filmId == null ? null : playerCommitPositions.get(filmId);

        if (positions == null || commitId == null || commitId.isEmpty()) {
            return Collections.emptyList();
        }

        ArrayList<UUID> players = new ArrayList<>();

        for (Map.Entry<UUID, String> entry : positions.entrySet()) {
            if (commitId.equals(entry.getValue())) {
                players.add(entry.getKey());
            }
        }

        return players;
    }

    /** Player name for the face renderer's offline fallback; empty when unknown. */
    public static String playerName(UUID uuid) {
        try {
            MinecraftClient mc = MinecraftClient.getInstance();

            if (uuid == null || mc.getNetworkHandler() == null) {
                return "";
            }

            net.minecraft.client.network.PlayerListEntry entry = mc.getNetworkHandler().getPlayerListEntry(uuid);

            return entry == null ? "" : PlayerCompat.name(entry.getProfile());
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Queue a colour picked in the graph. The colour picker fires its callback on every drag
     * step, and each send costs the server an index write plus a broadcast, so the actual
     * packet leaves in {@link #tickCommitColors()} once the user has been quiet for a moment.
     */
    public static void queueCommitColor(String filmId, String commitId, int color) {
        if (!isBBSTogetherOnServer || filmId == null || commitId == null || MinecraftClient.getInstance().player == null) {
            return;
        }
        pendingCommitColors.put(filmId + '\t' + commitId, new PendingCommitColor(filmId, commitId, Colors.opaque(color)));
        pendingCommitColorAt = System.currentTimeMillis();
    }

    /** Flush the last queued colour of each commit after the picker has been quiet. */
    public static void tickCommitColors() {
        if (pendingCommitColors.isEmpty() || System.currentTimeMillis() - pendingCommitColorAt < COMMIT_COLOR_DEBOUNCE_MS) {
            return;
        }

        ArrayList<PendingCommitColor> batch = new ArrayList<>(pendingCommitColors.values());

        pendingCommitColors.clear();

        for (PendingCommitColor pending : batch) {
            sendCommitColor(pending.filmId, pending.commitId, pending.color);
        }
    }

    private static void sendCommitColor(String filmId, String commitId, int color) {
        if (!isBBSTogetherOnServer || filmId == null || commitId == null || MinecraftClient.getInstance().player == null) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(filmId);
        buf.writeString(commitId);
        buf.writeInt(color);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_COMMIT_COLOR, (PacketByteBuf)buf);
    }

    /** One colour waiting for the debounce in {@link #tickCommitColors()}. */
    private static final class PendingCommitColor {
        final String filmId;
        final String commitId;
        final int color;

        PendingCommitColor(String filmId, String commitId, int color) {
            this.filmId = filmId;
            this.commitId = commitId;
            this.color = color;
        }
    }

    public static void sendCommitRevert(String filmId, String commitId, int mode) {
        if (!isBBSTogetherOnServer || filmId == null || commitId == null || MinecraftClient.getInstance().player == null) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(filmId);
        buf.writeString(commitId);
        buf.writeByte(mode);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_COMMIT_REVERT, (PacketByteBuf)buf);
    }

    public static void sendCommitSquash(String filmId, String commitId) {
        if (!isBBSTogetherOnServer || filmId == null || commitId == null || MinecraftClient.getInstance().player == null) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(filmId);
        buf.writeString(commitId);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_COMMIT_SQUASH, (PacketByteBuf)buf);
    }

    public static void sendCommitCreate(String filmId, String message, String branch, Film film) {
        if (!isBBSTogetherOnServer || filmId == null || MinecraftClient.getInstance().player == null) {
            return;
        }
        /* The editor's live state travels with the commit. BBS writes films to disk on its own
         * schedule, so the copy the server would load can still be the previous commit's, and
         * committing that either fails the equality check or records what the author never saw. */
        boolean live = film != null && filmId.equals(film.getId());
        byte[] payload = live ? DataStorageUtils.writeToBytes(film.toData()) : new byte[0];
        sendCrusher((PlayerEntity)MinecraftClient.getInstance().player, TogetherServerNetwork.SERVER_COMMIT_CREATE, payload, buf -> {
            buf.writeString(filmId);
            /* Cap the message to what the server reads (240); an unbounded tail could otherwise
             * overflow the last chunk together with a full payload. */
            String msg = message == null ? "" : message;
            buf.writeString(msg.length() > 240 ? msg.substring(0, 240) : msg);
            buf.writeString(branch == null ? "" : branch);
        });
    }

    public static void sendBranchCreate(String filmId, String name, String commitId) {
        if (!isBBSTogetherOnServer || filmId == null || name == null || MinecraftClient.getInstance().player == null) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(filmId);
        buf.writeString(name);
        buf.writeString(commitId == null ? "" : commitId);
        TogetherClientNetworking.send((Identifier)TogetherServerNetwork.SERVER_BRANCH_CREATE, (PacketByteBuf)buf);
    }

    public static void sendBranchCheckout(String filmId, String branch) {
        if (!isBBSTogetherOnServer || filmId == null || branch == null || MinecraftClient.getInstance().player == null) {
            return;
        }
        UUID request = UUID.randomUUID();
        pendingBranchCheckouts.put(filmId, new BranchCheckout(request, branch, System.currentTimeMillis()));
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(filmId);
        buf.writeString(branch);
        buf.writeUuid(request);
        TogetherClientNetworking.send(TogetherServerNetwork.SERVER_BRANCH_CHECKOUT, buf);
    }

    private static void handleCommitIndexPacket(MinecraftClient client, PacketByteBuf buf) {
        crusher.receive(buf, (bytes, packetByteBuf) -> {
            BaseType data = DataStorageUtils.readFromBytes((byte[])bytes);
            if (!data.isMap()) {
                return;
            }
            client.execute(() -> FilmCommitClient.setIndex(data.asMap()));
        });
    }

    private static void handleCommitsPacket(MinecraftClient client, PacketByteBuf buf) {
        var session = TogetherClientConsent.session();
        crusher.receive(buf, (bytes, packetByteBuf) -> {
            String filmId = packetByteBuf.readString();
            String branch = packetByteBuf.isReadable() ? packetByteBuf.readString(FilmCommit.MAX_BRANCH * 2) : "";
            BaseType data = DataStorageUtils.readFromBytes((byte[])bytes);
            if (data == null || !data.isMap()) {
                return;
            }
            client.execute(() -> {
                if (session == null || !session.active()) return;
                FilmCommitClient.setGraph(filmId, data.asMap());
                if (!branch.isEmpty() && (filmBranch(filmId).isEmpty() || branch.equals(filmBranch(filmId)))) {
                    FilmCommitClient.setCurrentBranch(filmId, branch);
                }
                TogetherClientNetwork.migrateLegacyCommitColors(filmId);
            });
        });
    }

    private static void handleCommitAddedPacket(MinecraftClient client, PacketByteBuf buf) {
        crusher.receive(buf, (bytes, packetByteBuf) -> {
            String filmId = packetByteBuf.readString();
            BaseType data = DataStorageUtils.readFromBytes((byte[])bytes);
            if (!data.isMap()) {
                return;
            }
            client.execute(() -> FilmCommitClient.addCommit(filmId, data.asMap()));
        });
    }

    private static void handleCommitRenamedPacket(MinecraftClient client, PacketByteBuf buf) {
        String filmId = buf.readString();
        String commitId = buf.readString();
        String message = buf.readString(1024);
        client.execute(() -> FilmCommitClient.renameCommit(filmId, commitId, message));
    }

    private static void handleCommitColorPacket(MinecraftClient client, PacketByteBuf buf) {
        String filmId = buf.readString(512);
        String commitId = buf.readString(64);
        int color = buf.readInt();

        client.execute(() -> {
            FilmCommitClient.setColor(filmId, commitId, color);
            /* Mirror it into the legacy local file: it is the fallback shown while an older
             * server (or a commit that predates server-side colours) has no colour. */
            CommitColors.set(filmId, commitId, color);
        });
    }

    private static void handleCommitSelectionsPacket(MinecraftClient client, PacketByteBuf buf) {
        String filmId = buf.readString(512);
        int count = buf.readInt();
        HashMap<UUID, String> selections = new HashMap<>();

        for (int i = 0; i < count && i < 256; ++i) {
            selections.put(buf.readUuid(), buf.readString(64));
        }

        client.execute(() -> {
            if (selections.isEmpty()) {
                commitSelections.remove(filmId);
            } else {
                commitSelections.put(filmId, new ConcurrentHashMap<>(selections));
            }
        });
    }

    private static void handlePlayerCommitPositionsPacket(MinecraftClient client, PacketByteBuf buf) {
        String filmId = buf.readString(512);
        int count = buf.readInt();
        HashMap<UUID, String> positions = new HashMap<>();

        for (int i = 0; i < count && i < 256; ++i) {
            positions.put(buf.readUuid(), buf.readString(64));
        }

        client.execute(() -> {
            if (positions.isEmpty()) {
                playerCommitPositions.remove(filmId);
            } else {
                playerCommitPositions.put(filmId, new ConcurrentHashMap<>(positions));
            }
        });
    }

    /**
     * Colours picked before they moved server-side still sit in
     * {@code config/bbs_together_commit_colors.json}. Push each one once, but only while the
     * server still shows the commit as uncoloured: a colour that another player already set
     * is the shared truth and must not be overwritten by an old local file.
     */
    private static void migrateLegacyCommitColors(String filmId) {
        FilmCommitClient.Graph graph = FilmCommitClient.graph(filmId);

        if (graph == null) {
            return;
        }

        for (FilmCommit commit : graph.commits) {
            if (commit.color != 0) {
                continue;
            }

            int local = CommitColors.get(filmId, commit.id);

            if (local == CommitColors.DEFAULT) {
                continue;
            }

            if (migratedCommitColors.add(filmId + '\t' + commit.id)) {
                sendCommitColor(filmId, commit.id, local);
            }
        }
    }

    private static void handleCommitRejectedPacket(MinecraftClient client, PacketByteBuf buf) {
        int reason = buf.readByte();
        client.execute(() -> CommitUi.showRejected(reason));
    }

    private static UIDashboard getDashboardIfOpen() {
        UIBaseMenu menu = UIScreen.getCurrentMenu();
        return menu instanceof UIDashboard ? (UIDashboard)menu : null;
    }

    private static UIDashboard getDashboardIfExists() {
        return BBSModClient.getDashboard();
    }

    /** Restore the authoritative values after the server rejects an undo or redo. */
    private static void handleUndoRejectedPacket(MinecraftClient client, byte[] payload) {
        TogetherClientConsent.Session session = TogetherClientConsent.session();
        if (session == null || payload == null) return;
        PacketByteBuf buf = new PacketByteBuf(Unpooled.wrappedBuffer(payload));
        try {
            String filmId = buf.readString();
            int count = buf.readInt();
            if (count < 0 || count > FilmSyncMetadata.MAX_UNDO_CHANGES) return;
            record Correction(List<String> path, BaseType value) {}
            List<Correction> corrections = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                List<String> path = FilmSyncMetadata.readPath(buf);
                BaseType value = DataStorageUtils.readFromBytes(FilmSyncMetadata.readUndoValue(buf));
                if (value == null) return;
                corrections.add(new Correction(path, value));
            }
            if (buf.isReadable()) return;
            client.execute(() -> {
                if (!session.active()) return;
                for (Correction correction : corrections) {
                    together_applyIncomingFilmDataSync(filmId, correction.path(), correction.value());
                }
                if (client.inGameHud != null) {
                    client.inGameHud.setOverlayMessage(Text.translatable("bbs_together.commit.undo.rejected")
                        .formatted(net.minecraft.util.Formatting.YELLOW), false);
                }
            });
        } catch (RuntimeException e) {
            LOGGER.warn("Invalid undo correction", e);
        } finally {
            buf.release();
        }
    }

    private static void handleFilmDataSyncPacket(MinecraftClient client, byte[] payload, PacketByteBuf buf) {
        TogetherClientConsent.Session session = TogetherClientConsent.session();
        if (session == null || payload == null || payload.length == 0) {
            return;
        }
        FilmSyncMetadata metadata;
        try {
            metadata = FilmSyncMetadata.readFromServer(buf);
        }
        catch (RuntimeException e) {
            LOGGER.warn("[BBSTogether] Dropping invalid film edit metadata: {}", e.getMessage());
            return;
        }
        String filmId = metadata.filmId();
        /* Live edit deltas arrive far more often than full saves — parse them off the netty
           thread so a burst of keyframe edits cannot stall other packets. */
        FILM_PARSE_EXECUTOR.execute(() -> {
            BaseType data;
            try {
                data = DataStorageUtils.readFromBytes(payload);
            }
            catch (Exception e) {
                LOGGER.warn("[BBSTogether] Malformed film data sync for " + filmId + ": " + e.getMessage());
                return;
            }
            if (data == null) {
                return;
            }
            client.execute(() -> {
                if (!session.active()) return;
                String known = TogetherClientNetwork.filmBranch(filmId);
                if (known.isEmpty()) {
                    /* Wait for the branch's full film: a delta before it would be applied to
                     * whatever film happens to be loaded locally. */
                    return;
                }
                if (!known.equals(metadata.branch())) {
                    /* In-flight delta from the branch we just left (or the new one arriving
                     * before its full film). */
                    return;
                }
                TogetherClientNetwork.together_applyIncomingFilmDataSync(filmId, metadata.path(), data);
            });
        });
    }

    private static boolean applyAtPath(BaseValueGroup current, List<String> path, int depth, BaseType data) {
        if (depth >= path.size()) return false;
        String segment = path.get(depth);
        BaseValue child = current instanceof ValueGroup owner ? PovData.resolve(owner, segment) : current.get(segment);
        if (current instanceof Replays replays && child == null) {
            /* A move can arrive after its replay was deleted. Passing a wrapped map to
             * Replays.fromData would clear the entire list. Recordings also use indices. */
            try {
                int index = Integer.parseInt(segment);
                if (index < 0 || index >= replays.getList().size()) return false;
                child = replays.getList().get(index);
            } catch (NumberFormatException ignored) {
                return false;
            }
        }
        if (child == null) {
            if (current instanceof FormProperties) {
                FormProperties formProps = (FormProperties)current;
                KeyframeChannel<?> channel = new KeyframeChannel<>(segment, null);
                channel.fromData(data);
                if (channel.getFactory() != null) {
                    formProps.tracks.put(TrackId.parse(segment), channel);
                    formProps.add((BaseValue)channel);
                    return true;
                }
            } else if (current instanceof Clips clips) {
                /* Clips.fromData only accepts a ListType; when the local side has no matching
                 * clip yet, only a complete clip MapType that carries a type is built through
                 * the factory, and the patch is dropped otherwise so feeding a MapType back
                 * in cannot raise a CCE. */
                if (data.isMap()) {
                    MapType map = data.asMap();
                    if (!map.getString("type").isEmpty()) {
                        try {
                            Clip clip = clips.getFactory().fromData(map);
                            if (clip != null) {
                                clips.addClip(clip);
                                return true;
                            }
                        } catch (Exception ignored) {}
                    }
                }
                return false;
            } else {
                BaseType wrapped = data;
                for (int j = path.size() - 1; j >= depth; --j) {
                    MapType wrapper = new MapType();
                    wrapper.put(path.get(j), wrapped);
                    wrapped = wrapper;
                }
                current.fromData(wrapped);
                return true;
            }
            return false;
        }
        if (depth == path.size() - 1) {
            child.fromData(data);
            return true;
        }
        if (child instanceof BaseValueGroup) {
            BaseValueGroup group = (BaseValueGroup)child;
            return TogetherClientNetwork.applyAtPath(group, path, depth + 1, data);
        }
        return false;
    }

    private static void together_applyIncomingFilmDataSync(String filmId, List<String> path, BaseType data) {
        /* An explicit, server-validated list can be empty after undoing the first clip.
         * The empty-camera safeguard still applies to unsolicited whole-film saves. */
        if (FilmSyncMetadata.cameraTrack(path)) {
            if (!data.isList()) return;
            evictCachedFilm(filmId);
        }
        UIDashboard dashboard = getDashboardIfOpen();
        UIFilmPanel panel = dashboard == null ? null : (UIFilmPanel)dashboard.getPanel(UIFilmPanel.class);
        if (panel == null || panel.getData() == null || !((Film)panel.getData()).getId().equals(filmId)) {
            return;
        }
        Film film = (Film)panel.getData();
        int currentIdx = together_getCurrentReplayIndex(panel, film);
        List<Replay> snapshot = new ArrayList<Replay>(film.replays.getList());
        boolean structureSync = together_isReplayStructurePath(path);
        int offset = together_applyPathOffset(film, path);
        boolean applied;
        RemoteSyncApplyDepth.beginRemoteSyncApply();
        try {
            applied = applyAtPath((BaseValueGroup)panel.getData(), path, offset, data);
        }
        finally {
            RemoteSyncApplyDepth.endRemoteSyncApply();
        }
        if (!applied) {
            return;
        }
        TogetherEditSyncQueue.markChanged();
        if (structureSync) {
            together_restoreReplayAfterStructureSync(panel, snapshot, currentIdx);
            return;
        }
        if (together_isKeyframeOnlySyncPath(path)) {
            together_refreshEmbeddedClipKeyframeEditor(panel, path);
            return;
        }
        panel.fillData();
        together_updateReplayList(panel);
        panel.getController().createEntities();
        Replay currentReplay = panel.replayEditor.getReplay();
        if (together_isCurrentReplayPath(panel, path, currentReplay) && together_shouldUpdateChannels(path)) {
            panel.replayEditor.updateChannelsList();
        }
        if (together_isReplayPath(path) && currentReplay != null) {
            together_bindReplayKeepingCamera(panel.replayEditor, currentReplay);
        }
        Replay openReplay = panel.replayEditor.getReplay();
        int newIdx = ReplayIndexes.identityReplayIndex(((Film)panel.getData()).replays.getList(), openReplay);
        sendReplaySelection(((Film)panel.getData()).getId(), newIdx);
    }

    private static void together_setLocalReplaySelection(String filmId, int replayIndex) {
        UUID playerId = together_localPlayerUuid();
        if (playerId == null) {
            return;
        }
        if (filmId == null || filmId.isEmpty()) {
            for (Map<Integer, List<UUID>> selections : replaySelections.values()) {
                together_removePlayerFromReplaySelections(selections, playerId);
            }
            return;
        }
        Map<Integer, List<UUID>> selections = replaySelections.computeIfAbsent(filmId, key -> new HashMap<Integer, List<UUID>>());
        together_removePlayerFromReplaySelections(selections, playerId);
        if (replayIndex >= 0) {
            List<UUID> players = selections.computeIfAbsent(replayIndex, idx -> new ArrayList<UUID>());
            if (!players.contains(playerId)) {
                players.add(playerId);
            }
            filmSelections.put(playerId, filmId);
        }
    }

    private static void together_removePlayerFromReplaySelections(Map<Integer, List<UUID>> selections, UUID playerId) {
        if (selections == null || playerId == null) {
            return;
        }
        for (List<UUID> players : selections.values()) {
            players.removeIf(playerId::equals);
        }
        selections.entrySet().removeIf(entry -> ((List)entry.getValue()).isEmpty());
    }

    private static UUID together_localPlayerUuid() {
        return MinecraftClient.getInstance().player == null ? null : MinecraftClient.getInstance().player.getUuid();
    }

    private static boolean together_isReplayPath(List<String> path) {
        return together_replayPathIndex(path) >= 0 && path.size() > together_replayPathIndex(path) + 1;
    }

    private static boolean together_isReplayStructurePath(List<String> path) {
        int idx = together_replayPathIndex(path);
        return idx >= 0 && path.size() <= idx + 2;
    }

    /**
     * Sync paths are rooted at the film, so the whole path has to be walked. Legacy packets
     * without the leading section keep the old skip of the first segment.
     */
    private static int together_applyPathOffset(Film film, List<String> path) {
        if (path == null || path.isEmpty()) {
            return 0;
        }
        return film != null && film.get(path.get(0)) != null ? 0 : 1;
    }

    private static int together_replayPathIndex(List<String> path) {
        if (path == null) {
            return -1;
        }
        for (int i = 0; i < path.size(); ++i) {
            if (!"replays".equals(path.get(i))) continue;
            return i;
        }
        return -1;
    }

    private static void together_restoreReplayAfterStructureSync(UIFilmPanel panel, List<Replay> snapshot, int previousIdx) {
        if (panel == null || panel.getData() == null || panel.replayEditor == null) {
            return;
        }
        Film film = (Film)panel.getData();
        List<Replay> replays = film.replays.getList();
        int remappedIdx = together_remapReplayIndex(snapshot, replays, previousIdx);
        together_remapClientReplaySelections(film.getId(), snapshot, replays);
        if (remappedIdx < 0 && !replays.isEmpty()) {
            remappedIdx = Math.min(Math.max(previousIdx, 0), replays.size() - 1);
        }
        panel.fillData();
        if (panel.replayEditor.replaysList != null && panel.replayEditor.replaysList.replays != null) {
            panel.replayEditor.replaysList.replays.refreshReplayList();
            panel.replayEditor.replaysList.replays.update();
        }
        panel.getController().createEntities();
        if (replays.isEmpty()) {
            panel.replayEditor.setReplay(null);
            together_setLocalReplaySelection(film.getId(), -1);
            sendReplaySelection(film.getId(), -1);
            return;
        }
        Replay replay = (Replay)replays.get(remappedIdx);
        together_bindReplayKeepingCamera(panel.replayEditor, replay);
        if (panel.replayEditor.replaysList != null && panel.replayEditor.replaysList.replays != null) {
            panel.replayEditor.replaysList.replays.scrollToReplay(replay);
        }
        together_setLocalReplaySelection(film.getId(), remappedIdx);
        sendReplaySelection(film.getId(), remappedIdx);
        ReplayBackupSlots.reannounceReplaySelectionAfterFullSync(panel);
    }

    private static Film together_getOpenOrStoredFilm(UIFilmPanel panel, String filmId) {
        if (panel != null && panel.getData() != null && ((Film)panel.getData()).getId().equals(filmId)) {
            return (Film)panel.getData();
        }
        if (MinecraftClient.getInstance().isIntegratedServerRunning()) {
            return BBSMod.getFilms().load(filmId);
        }
        MapType data = cachedFilmData(filmId);
        if (data == null) return null;
        Film film = new Film();
        film.setId(filmId);
        film.fromData(data);
        return film;
    }

    private static void together_applyHiddenFilmDataUpdate(UIFilmPanel panel, MapType data) {
        Film film = (Film)panel.getData();
        int currentIdx = together_getCurrentReplayIndex(panel, film);
        Film incoming = new Film();
        incoming.fromData((BaseType)data);
        int remappedIdx = together_remapReplayIndex(film.replays.getList(), incoming.replays.getList(), currentIdx);
        RemoteSyncApplyDepth.beginRemoteSyncApply();
        try {
            film.fromData(incoming.toData());
            if (panel.replayEditor != null && remappedIdx >= 0 && remappedIdx < film.replays.getList().size()) {
                together_bindReplayKeepingCamera(panel.replayEditor, (Replay)film.replays.getList().get(remappedIdx));
            }
            panel.getController().createEntities();
        }
        finally {
            RemoteSyncApplyDepth.endRemoteSyncApply();
        }
    }

    private static void together_notifyFilmSyncApplied(UIFilmPanel panel, String filmId) {
        UIContext context = panel.getContext();
        if (context == null) {
            return;
        }
        context.notifySuccess(UIKeys.PANELS_SAVED_NOTIFICATION.format(new Object[]{filmId}));
    }

    private static boolean together_isKeyframeOnlySyncPath(List<String> path) {
        int section = together_syncSectionIndex(path);
        if (section < 0) {
            return false;
        }
        if ("replays".equals(path.get(section))) {
            int depth = path.size() - section;
            return depth >= 4 || depth == 3 && "keyframes".equals(path.get(section + 2));
        }
        return together_isClipKeyframeOnlyPath(path);
    }

    private static boolean together_isCurrentReplayPath(UIFilmPanel panel, List<String> path, Replay replay) {
        if (!together_isReplayPath(path) || replay == null) {
            return false;
        }
        int idx = ReplayIndexes.identityReplayIndex(((Film)panel.getData()).replays.getList(), replay);
        int pathIdx = together_replayPathIndex(path);
        if (idx < 0 || pathIdx < 0 || path.size() <= pathIdx + 1) return false;
        String id = path.get(pathIdx + 1);
        return replay.getId().equals(id) || String.valueOf(idx).equals(id);
    }

    private static boolean together_shouldUpdateChannels(List<String> path) {
        int depth = path.size() - together_replayPathIndex(path);
        if (depth == 2) {
            return true;
        }
        if (depth != 3) {
            return false;
        }
        String segment = path.get(path.size() - 1);
        return "form".equals(segment) || "properties".equals(segment);
    }

    private static void together_updateReplayList(UIFilmPanel panel) {
        if (panel.replayEditor.replaysList != null && panel.replayEditor.replaysList.replays != null) {
            panel.replayEditor.replaysList.replays.update();
        }
    }

    private static int together_getCurrentReplayIndex(UIFilmPanel panel, Film film) {
        if (panel == null || panel.replayEditor == null || film == null) {
            return -1;
        }
        Replay replay = panel.replayEditor.getReplay();
        int idx = ReplayIndexes.identityReplayIndex(film.replays.getList(), replay);
        if (idx >= 0) {
            return idx;
        }
        if (panel.replayEditor.replaysList != null && panel.replayEditor.replaysList.replays != null) {
            Replay current = panel.replayEditor.replaysList.replays.getSelectedReplayFirst();
            return ReplayIndexes.identityReplayIndex(((Film)panel.getData()).replays.getList(), current);
        }
        return -1;
    }

    private static void together_restoreReplaySelection(UIFilmPanel panel, List<Replay> replays, int idx) {
        if (panel == null || panel.replayEditor == null || replays == null || replays.isEmpty()) {
            return;
        }
        int target = idx >= 0 && idx < replays.size() ? idx : 0;
        Replay replay = replays.get(target);
        together_bindReplayKeepingCamera(panel.replayEditor, replay);
        if (panel.replayEditor.replaysList != null && panel.replayEditor.replaysList.replays != null) {
            panel.replayEditor.replaysList.replays.scrollToReplay(replay);
        }
    }

    /**
     * Rebind the replay editor after a remote change without teleporting the orbit camera. The
     * default SWITCH reaction snaps the pivot back onto the replay subject, which looked like the
     * editor jumping back to an earlier shot after a save echo; KEEP is what BBS uses for undo.
     */
    private static void together_bindReplayKeepingCamera(UIReplaysEditor editor, Replay replay) {
        if (editor == null) {
            return;
        }
        editor.setReplay(replay, true, UIReplaysEditor.OrbitReaction.KEEP);
    }

    private static boolean together_wouldClearLocalCamera(Film film, MapType data) {
        BaseType camera = data.get("camera");
        if (camera == null || !camera.isList()) {
            return false;
        }
        return together_wouldClearLocalCamera(film, camera);
    }

    private static boolean together_wouldClearLocalCamera(Film film, BaseType data) {
        return film != null && data != null && data.isList() && together_clipCount(film.camera) > 0 && data.asList().size() == 0;
    }

    private static int together_clipCount(Clips clips) {
        return clips == null || clips.get() == null ? 0 : clips.get().size();
    }

    private static boolean together_isClipKeyframeOnlyPath(List<String> path) {
        int idx = path.indexOf("channels");
        if (idx >= 0 && path.size() > idx + 1) {
            return true;
        }
        for (String segment : path) {
            if (!"keyframes".equals(segment) && !"channel".equals(segment) && !"x".equals(segment) && !"y".equals(segment) && !"z".equals(segment) && !"yaw".equals(segment) && !"pitch".equals(segment) && !"roll".equals(segment) && !"fov".equals(segment) && !"distance".equals(segment)) continue;
            return true;
        }
        return false;
    }

    private static void together_refreshEmbeddedClipKeyframeEditor(UIFilmPanel panel, List<String> path) {
        int sectionIdx = together_syncSectionIndex(path);
        if (sectionIdx < 0) {
            return;
        }
        String section = path.get(sectionIdx);
        if (!("camera".equals(section) || "action".equals(section) || "actions".equals(section))) {
            return;
        }
        UIKeyframeEditor keyframeEditor = "camera".equals(section) ? CameraKeyframeSync.getCameraKeyframeEditor(panel) : null;
        if (keyframeEditor != null && keyframeEditor.editor != null) {
            keyframeEditor.editor.update();
        }
    }

    /** Index of the section segment ({@code camera}, {@code action(s)}, {@code replays}), or -1. */
    private static int together_syncSectionIndex(List<String> path) {
        if (path == null || path.isEmpty()) {
            return -1;
        }
        String head = path.get(0);
        if ("camera".equals(head) || "action".equals(head) || "actions".equals(head) || "replays".equals(head)) {
            return 0;
        }
        if (path.size() > 1) {
            String second = path.get(1);
            if ("camera".equals(second) || "action".equals(second) || "actions".equals(second) || "replays".equals(second)) {
                return 1;
            }
        }
        return -1;
    }

    private static void together_remapClientReplaySelections(String filmId, Film oldFilm, Film newFilm) {
        if (filmId == null || filmId.isEmpty() || oldFilm == null || newFilm == null) {
            return;
        }
        together_remapClientReplaySelections(filmId, oldFilm.replays.getList(), newFilm.replays.getList());
    }

    private static void together_remapClientReplaySelections(String filmId, List<Replay> oldReplays, List<Replay> newReplays) {
        if (filmId == null || filmId.isEmpty() || oldReplays == null || newReplays == null) {
            return;
        }
        if (oldReplays.size() == newReplays.size()) {
            /* A full sync can replace every replay without changing the count, so the index is
             * not the identity of anything here: report the new mapping instead of assuming the
             * list kept its shape. */
            int[] mapping = ReplayStructureRecovery.buildIdentityMapping(oldReplays, newReplays);

            if (ReplayStructureRecovery.hasStructuralChange(mapping, oldReplays.size(), newReplays.size())) {
                ReplayStructureReport.remapRemoteSelections(MinecraftClient.getInstance(), filmId, oldReplays.size(), newReplays.size(), mapping, -1);
            }
            return;
        }
        Map<Integer, List<UUID>> selections = replaySelections.get(filmId);
        if (selections == null || selections.isEmpty()) {
            return;
        }
        HashMap<Integer, List<UUID>> remapped = new HashMap<Integer, List<UUID>>();
        for (Map.Entry<Integer, List<UUID>> entry : selections.entrySet()) {
            int idx = together_remapReplayIndex(oldReplays, newReplays, entry.getKey());
            if (idx < 0) {
                if (newReplays.isEmpty()) continue;
                idx = Math.min(Math.max(entry.getKey(), 0), newReplays.size() - 1);
            }
            remapped.computeIfAbsent(idx, key -> new ArrayList<UUID>()).addAll((Collection<UUID>)entry.getValue());
        }
        replaySelections.put(filmId, remapped);
    }

    private static int together_remapReplayIndex(List<Replay> oldReplays, List<Replay> newReplays, int idx) {
        if (idx < 0 || newReplays == null || newReplays.isEmpty()) {
            return -1;
        }
        if (oldReplays == null || oldReplays.isEmpty()) {
            return Math.min(idx, newReplays.size() - 1);
        }
        int oldCount = oldReplays.size();
        int newCount = newReplays.size();
        if (newCount == oldCount + 1) {
            int changed = together_findChangedReplayIndex(oldReplays, newReplays);
            return idx >= changed ? idx + 1 : idx;
        }
        if (newCount == oldCount - 1) {
            int changed = together_findChangedReplayIndex(newReplays, oldReplays);
            if (idx > changed) {
                return idx - 1;
            }
            if (idx == changed) {
                return Math.min(changed, newCount - 1);
            }
            return Math.min(idx, newCount - 1);
        }
        return Math.min(idx, newCount - 1);
    }

    private static int together_findChangedReplayIndex(List<Replay> oldReplays, List<Replay> newReplays) {
        int count = Math.min(oldReplays.size(), newReplays.size());
        for (int i = 0; i < count; ++i) {
            if (together_replaySignature(oldReplays.get(i)).equals(together_replaySignature(newReplays.get(i)))) continue;
            return i;
        }
        return count;
    }

    private static String together_replaySignature(Replay replay) {
        return replay == null ? "" : replay.toData().toString();
    }

    private static List<Integer> together_copyClipSelection(UIClipsPanel clipsPanel) {
        if (clipsPanel == null || clipsPanel.clips == null) {
            return new ArrayList<Integer>();
        }
        return new ArrayList<Integer>(clipsPanel.clips.getSelection());
    }

    private static void together_restoreClipSelection(UIClipsPanel clipsPanel, List<Integer> selection) {
        if (clipsPanel == null || clipsPanel.clips == null || selection.isEmpty()) {
            return;
        }
        UIClips clips = clipsPanel.clips;
        clips.setSelection(selection);
        List clipList = clips.getClips() == null ? Collections.emptyList() : clips.getClips().get();
        int first = selection.get(0);
        if (first >= 0 && first < clipList.size()) {
            clips.pickClip((Clip)clipList.get(first));
        }
    }

    private static Map<String, List<Integer>> together_copyKeyframeSelection(UIFilmPanel panel) {
        HashMap<String, List<Integer>> saved = new HashMap<String, List<Integer>>();
        UIKeyframeEditor keyframeEditor = panel.replayEditor.keyframeEditor;
        if (keyframeEditor == null || keyframeEditor.view == null) {
            return saved;
        }
        IUIKeyframeGraph graph = keyframeEditor.view.getGraph();
        if (!(graph instanceof UIKeyframeDopeSheet)) {
            return saved;
        }
        UIKeyframeDopeSheet dopeSheet = (UIKeyframeDopeSheet)graph;
        for (UIKeyframeSheet sheet : dopeSheet.getSheets()) {
            if (sheet.selection == null || sheet.selection.getIndices().isEmpty()) continue;
            saved.put(sheet.id, new ArrayList<>(sheet.selection.getIndices()));
        }
        return saved;
    }

    private static void together_restoreKeyframeSelection(UIFilmPanel panel, Map<String, List<Integer>> saved) {
        if (saved.isEmpty()) {
            return;
        }
        UIKeyframeEditor keyframeEditor = panel.replayEditor.keyframeEditor;
        if (keyframeEditor == null || keyframeEditor.view == null) {
            return;
        }
        IUIKeyframeGraph graph = keyframeEditor.view.getGraph();
        if (!(graph instanceof UIKeyframeDopeSheet)) {
            return;
        }
        UIKeyframeDopeSheet dopeSheet = (UIKeyframeDopeSheet)graph;
        for (UIKeyframeSheet sheet : dopeSheet.getSheets()) {
            List<Integer> indices = saved.get(sheet.id);
            if (indices == null || sheet.selection == null) continue;
            for (Integer index : indices) {
                sheet.selection.add(index.intValue());
            }
        }
    }

    @Environment(value=EnvType.CLIENT)
    public static class CursorPosition {
        public int editorType;
        public float targetTick;
        public float currentTick;
        public float targetRow;
        public float currentRow;
        public List<Integer> selectedIndices = new ArrayList<Integer>();
        public int playheadTick;

        public CursorPosition(int editorType, float tick, float row, List<Integer> selected) {
            this.editorType = editorType;
            this.targetTick = tick;
            this.currentTick = tick;
            this.targetRow = row;
            this.currentRow = row;
            this.selectedIndices = new ArrayList<Integer>(selected);
        }

        public void updateTarget(int editorType, float tick, float row, List<Integer> selected, int playheadTick) {
            if (this.editorType != editorType || editorType == mchorse.bbs_together.compat.PovEditorCompat.EDITOR) {
                this.currentRow = row;
                this.currentTick = tick;
            }
            this.editorType = editorType;
            this.targetTick = tick;
            this.targetRow = row;
            this.selectedIndices = new ArrayList<Integer>(selected);
            this.playheadTick = playheadTick;
        }

        public void interpolate(float delta) {
            float factor = Math.min(1.0f, 8.0f * delta);
            this.currentTick += (this.targetTick - this.currentTick) * factor;
            this.currentRow += (this.targetRow - this.currentRow) * factor;
        }
    }

    /** One player editing a clip in the film timeline, as sent by the server. */
    public static class ClipEditor {
        public final UUID uuid;
        public final String name;
        public final int clipIndex;

        public ClipEditor(UUID uuid, String name, int clipIndex) {
            this.uuid = uuid;
            this.name = name;
            this.clipIndex = clipIndex;
        }
    }
}
