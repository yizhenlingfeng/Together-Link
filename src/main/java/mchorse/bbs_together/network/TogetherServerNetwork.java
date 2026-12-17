package mchorse.bbs_together.network;

import io.netty.buffer.Unpooled;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import mchorse.bbs_mod.BBSMod;
import mchorse.bbs_mod.data.DataStorageUtils;
import mchorse.bbs_mod.data.types.BaseType;
import mchorse.bbs_mod.data.types.ListType;
import mchorse.bbs_mod.data.types.MapType;
import mchorse.bbs_mod.film.Film;
import mchorse.bbs_mod.film.replays.Replay;
import mchorse.bbs_mod.film.replays.tracks.TrackId;
import mchorse.bbs_mod.network.IBufferReceiver;
import mchorse.bbs_mod.settings.values.base.BaseValue;
import mchorse.bbs_mod.settings.values.base.BaseValueGroup;

import mchorse.bbs_mod.settings.values.core.ValueGroup;
import mchorse.bbs_mod.settings.values.core.ValueList;
import mchorse.bbs_mod.utils.colors.Colors;

import mchorse.bbs_mod.utils.clips.Clip;
import mchorse.bbs_mod.utils.clips.Clips;
import mchorse.bbs_together.PovData;
import mchorse.bbs_together.ReplayMerge;
import mchorse.bbs_together.duck.ValueGroupForeign;
import mchorse.bbs_together.ReplayStructureRecovery;
import mchorse.bbs_together.FilmSnapshotServer;
import mchorse.bbs_together.TogetherSettings;
import mchorse.bbs_together.bbsop.BbsOpDomain;
import mchorse.bbs_together.bbsop.BbsOpManager;
import mchorse.bbs_together.bbsop.BbsOpPermission;
import mchorse.bbs_together.behaviors.BehaviorEntry;
import mchorse.bbs_together.behaviors.BehaviorLogManager;
import mchorse.bbs_together.behaviors.BehaviorType;
import mchorse.bbs_together.commits.FilmBranchStore;
import mchorse.bbs_together.commits.FilmCommit;
import mchorse.bbs_together.commits.FilmCommitStore;
import mchorse.bbs_together.compat.PlayerCompat;
import mchorse.bbs_together.locks.AssetLock;
import mchorse.bbs_together.locks.AssetLockManager;
import mchorse.bbs_together.locks.AssetLockMode;
import mchorse.bbs_together.locks.AssetLockType;
import mchorse.bbs_together.locks.AssetTombstones;
import mchorse.bbs_together.locks.ClipLockGuard;
import mchorse.bbs_together.locks.KeyframeLockData;
import mchorse.bbs_together.locks.KeyframeLockGuard;
import mchorse.bbs_together.utils.AssetPaths;
import mchorse.bbs_together.utils.FileHashes;
import mchorse.bbs_together.utils.ModelPathUtils;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class TogetherServerNetwork {
    private static final Logger LOGGER = LoggerFactory.getLogger("bbs_together/TogetherServerNetwork");
    public static final Identifier SERVER_SYNC_PREF = Identifier.of("bbs_together", "s_sync_pref");
    public static final Identifier CLIENT_PLAYER_COLORS = Identifier.of("bbs_together", "c_player_colors");
    public static final Identifier CLIENT_CURSOR_POSITIONS = Identifier.of("bbs_together", "c_cursor_positions");
    public static final Identifier CLIENT_FILM_SELECTIONS = Identifier.of("bbs_together", "c_film_selections");
    public static final Identifier CLIENT_REPLAY_STRUCTURE = Identifier.of("bbs_together", "c_replay_structure_fix1615");
    public static final Identifier CLIENT_REPLAY_SELECTIONS = Identifier.of("bbs_together", "c_replay_selections");
    public static final Identifier CLIENT_REPLAY_FORM_LOCKS = Identifier.of("bbs_together", "c_replay_form_locks");
    public static final Identifier CLIENT_TOGGLE_RECORDING = Identifier.of("bbs_together", "c_toggle_recording");
    public static final Identifier CLIENT_ASSET_MANIFEST = Identifier.of("bbs_together", "c_asset_manifest");
    public static final Identifier CLIENT_ASSET_FILE = Identifier.of("bbs_together", "c_asset_file");
    public static final Identifier CLIENT_ASSET_UPLOAD_ACK = Identifier.of("bbs_together", "c_asset_upload_ack");
    public static final Identifier CLIENT_ASSET_REJECTED = Identifier.of("bbs_together", "c_asset_rejected");
    public static final Identifier CLIENT_FILM_SCREENS = Identifier.of("bbs_together", "c_film_screens");
    public static final Identifier SERVER_FILM_DOWNLOAD_REQUEST = Identifier.of("bbs_together", "s_film_download_request");
    public static final Identifier SERVER_FILM_DOWNLOAD_DECISION = Identifier.of("bbs_together", "s_film_download_decision");
    public static final Identifier CLIENT_FILM_DOWNLOAD_OFFER = Identifier.of("bbs_together", "c_film_download_offer");
    public static final Identifier CLIENT_FILM_DOWNLOAD_CHUNK = Identifier.of("bbs_together", "c_film_download_chunk");
    public static final Identifier CLIENT_FILM_DOWNLOAD_CANCEL = Identifier.of("bbs_together", "c_film_download_cancel");
    /** Tiny packet that only names the branch, used when the full branch data was already sent. */
    public static final Identifier CLIENT_FILM_BRANCH = Identifier.of("bbs_together", "c_film_branch");
    public static final Identifier SERVER_UNDO_SYNC = Identifier.of("bbs_together", "s_undo_sync");
    public static final Identifier CLIENT_UNDO_REJECTED = Identifier.of("bbs_together", "c_undo_rejected");
    public static final Identifier CLIENT_FILM_DATA_SYNC = Identifier.of("bbs_together", "c_film_data_sync");
    public static final Identifier CLIENT_FILM_LIST_CHANGED = Identifier.of("bbs_together", "c_film_list_changed");
    public static final Identifier CLIENT_ASSETS_CHANGED = Identifier.of("bbs_together", "c_assets_changed");
    public static final Identifier SERVER_FILM_LIST_CHANGED = Identifier.of("bbs_together", "s_film_list_changed");
    public static final Identifier CLIENT_FILM_DELETED = Identifier.of("bbs_together", "c_film_deleted");
    public static final Identifier CLIENT_FILM_RENAMED = Identifier.of("bbs_together", "c_film_renamed");
    public static final Identifier SERVER_PLAYER_COLOR = Identifier.of("bbs_together", "s_player_color");
    public static final Identifier SERVER_CURSOR_POSITION = Identifier.of("bbs_together", "s_cursor_position");
    public static final Identifier SERVER_KEYFRAME_EDIT_FOCUS = Identifier.of("bbs_together", "s_keyframe_edit_focus");
    /** Player's open keyframe-editor clip (timeline avatar source, independent of edit locks). */
    public static final Identifier SERVER_CLIP_EDITOR_FOCUS = Identifier.of("bbs_together", "s_clip_editor_focus");
    /** Film editor snapshot: film id, count, then (uuid, name, clip index) per editor. */
    public static final Identifier CLIENT_CLIP_EDITORS = Identifier.of("bbs_together", "c_clip_editors");
    public static final Identifier SERVER_FILM_SELECTION = Identifier.of("bbs_together", "s_film_selection");
    public static final Identifier SERVER_REPLAY_SELECTION = Identifier.of("bbs_together", "s_replay_selection");
    public static final Identifier SERVER_REPLAY_FORM_LOCK = Identifier.of("bbs_together", "s_replay_form_lock");
    public static final Identifier SERVER_ASSET_APPLIED = Identifier.of("bbs_together", "s_asset_applied");
    public static final Identifier SERVER_ASSET_REQUEST = Identifier.of("bbs_together", "s_asset_request");
    public static final Identifier SERVER_ASSET_UPLOAD = Identifier.of("bbs_together", "s_asset_upload");
    public static final Identifier SERVER_HELLO = Identifier.of("bbs_together", "s_hello");
    public static final Identifier SERVER_CONSENT_REVOKE = Identifier.of("bbs_together", "s_consent_revoke");
    public static final Identifier CLIENT_HELLO = Identifier.of("bbs_together", "c_hello");
    public static final String FILM_CREATE_KEY = "together_create";
    public static final int PROTOCOL_VERSION = 11;

    public static final Identifier SERVER_ASSET_RESYNC = Identifier.of("bbs_together", "s_asset_resync");
    public static final Identifier SERVER_FILM_SCREEN = Identifier.of("bbs_together", "s_film_screen");
    public static final Identifier SERVER_RECORDING_FINISHED = Identifier.of("bbs_together", "s_recording_finished");
    public static final Identifier SERVER_FILM_DATA_SYNC = Identifier.of("bbs_together", "s_film_data_sync");
    public static final Identifier SERVER_FILM_SAVE_SYNC = Identifier.of("bbs_together", "s_film_save_sync");
    public static final Identifier SERVER_BEHAVIOR_REPORT = Identifier.of("bbs_together", "s_behavior_report");
    public static final Identifier SERVER_BEHAVIOR_QUERY = Identifier.of("bbs_together", "s_behavior_query");
    public static final Identifier SERVER_SET_OPERATOR = Identifier.of("bbs_together", "s_set_operator");
    public static final Identifier SERVER_REMOVE_PLAYER_LOGS = Identifier.of("bbs_together", "s_remove_player_logs");
    public static final Identifier SERVER_MODEL_DELETE_REQUEST = Identifier.of("bbs_together", "s_model_delete_request");
    public static final Identifier SERVER_MODEL_DELETE_DECISION = Identifier.of("bbs_together", "s_model_delete_decision");
    public static final Identifier CLIENT_MODEL_DELETED = Identifier.of("bbs_together", "c_model_deleted");
    public static final Identifier CLIENT_BEHAVIOR_LIST = Identifier.of("bbs_together", "c_behavior_list");
    public static final Identifier CLIENT_PERMISSIONS = Identifier.of("bbs_together", "c_permissions");
    public static final Identifier CLIENT_BBSOP_SYNC = Identifier.of("bbs_together", "c_bbsop_sync");
    public static final Identifier SERVER_BBSOP_SET = Identifier.of("bbs_together", "s_bbsop_set");
    public static final Identifier SERVER_BBSOP_GRANT = Identifier.of("bbs_together", "s_bbsop_grant");
    public static final Identifier CLIENT_ASSET_LOCKS = Identifier.of("bbs_together", "c_asset_locks");
    public static final Identifier SERVER_ASSET_LOCK = Identifier.of("bbs_together", "s_asset_lock");
    public static final Identifier SERVER_COOP_INVITE = Identifier.of("bbs_together", "s_coop_invite");
    public static final Identifier SERVER_COOP_RESPOND = Identifier.of("bbs_together", "s_coop_respond");
    public static final Identifier SERVER_COOP_PICK = Identifier.of("bbs_together", "s_coop_pick");
    public static final Identifier SERVER_COOP_READY = Identifier.of("bbs_together", "s_coop_ready");
    public static final Identifier SERVER_COOP_LEAVE = Identifier.of("bbs_together", "s_coop_leave");
    public static final Identifier SERVER_COOP_START = Identifier.of("bbs_together", "s_coop_start");
    public static final Identifier SERVER_COOP_CANCEL = Identifier.of("bbs_together", "s_coop_cancel");
    public static final Identifier SERVER_COOP_MOUSE = Identifier.of("bbs_together", "s_coop_mouse");
    public static final Identifier CLIENT_COOP_REQUEST = Identifier.of("bbs_together", "c_coop_request");
    public static final Identifier CLIENT_COOP_REQUEST_CLOSED = Identifier.of("bbs_together", "c_coop_request_closed");
    public static final Identifier CLIENT_COOP_ROOM = Identifier.of("bbs_together", "c_coop_room");
    public static final Identifier CLIENT_COOP_END = Identifier.of("bbs_together", "c_coop_end");
    public static final Identifier CLIENT_COOP_BEGIN = Identifier.of("bbs_together", "c_coop_begin");
    public static final Identifier CLIENT_COOP_MOUSE = Identifier.of("bbs_together", "c_coop_mouse");
    public static final Identifier SERVER_COMMITS_QUERY = Identifier.of("bbs_together", "s_commits_query");
    public static final Identifier SERVER_COMMIT_INDEX = Identifier.of("bbs_together", "s_commit_index");
    public static final Identifier SERVER_COMMIT_DIFF = Identifier.of("bbs_together", "s_commit_diff");
    public static final Identifier SERVER_COMMIT_RENAME = Identifier.of("bbs_together", "s_commit_rename");
    public static final Identifier SERVER_COMMIT_SELECTION = Identifier.of("bbs_together", "s_commit_selection");
    public static final Identifier SERVER_COMMIT_COLOR = Identifier.of("bbs_together", "s_commit_color");
    public static final Identifier SERVER_COMMIT_REVERT = Identifier.of("bbs_together", "s_commit_revert");
    public static final Identifier SERVER_COMMIT_SQUASH = Identifier.of("bbs_together", "s_commit_squash");
    public static final Identifier SERVER_COMMIT_CREATE = Identifier.of("bbs_together", "s_commit_create");
    public static final Identifier SERVER_COMMIT_HEAD = Identifier.of("bbs_together", "s_commit_head");
    public static final Identifier SERVER_BRANCH_CREATE = Identifier.of("bbs_together", "s_branch_create");
    public static final Identifier SERVER_BRANCH_CHECKOUT = Identifier.of("bbs_together", "s_branch_checkout");
    public static final Identifier CLIENT_COMMITS = Identifier.of("bbs_together", "c_commits");
    public static final Identifier CLIENT_COMMIT_INDEX = Identifier.of("bbs_together", "c_commit_index");
    public static final Identifier CLIENT_COMMIT_ADDED = Identifier.of("bbs_together", "c_commit_added");
    public static final Identifier CLIENT_COMMIT_RENAMED = Identifier.of("bbs_together", "c_commit_renamed");
    public static final Identifier CLIENT_COMMIT_COLOR = Identifier.of("bbs_together", "c_commit_color");
    public static final Identifier CLIENT_COMMIT_SELECTIONS = Identifier.of("bbs_together", "c_commit_selections");
    public static final Identifier CLIENT_PLAYER_COMMIT_POSITIONS = Identifier.of("bbs_together", "c_player_commit_positions");
    public static final Identifier CLIENT_COMMIT_REJECTED = Identifier.of("bbs_together", "c_commit_rejected");
    private static final ConcurrentHashMap<UUID, CompressedServerPacketCrusher> playerCrushers = new ConcurrentHashMap<>();
    private static final LinkedHashMap<UUID, Integer> playerReplaySelections = new LinkedHashMap<>();
    private static final ConcurrentHashMap<UUID, String> playerEditingFilm = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<UUID, String> lastBranchStateSent = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<UUID, Long> lastBranchStateAt = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<UUID, String> playerInFilmScreen = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<UUID, Integer> playerColors = new ConcurrentHashMap<>();
    private static final Set<String> deletedFilmIds = Collections.synchronizedSet(new HashSet<>());
    /** Limit full serialized snapshots retained per film and branch. */
    private static final int FILM_SNAPSHOT_CACHE_MAX = 32;
    /** Access-order LRU: a snapshot that is asked for stays, the least recently used is evicted. */
    private static final Map<String, MapType> lastSavedFilmSnapshots = Collections.synchronizedMap(
        new LinkedHashMap<String, MapType>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, MapType> eldest) {
                return size() > FILM_SNAPSHOT_CACHE_MAX;
            }
        });
    /** The film each player last received in full, keyed by uuid\tfilm\tbranch.  It is the base
     *  of the save three-way merge, so a late save cannot undo edits made by collaborators. */
    private static final int FILM_BASELINE_CACHE_MAX = 256;
    private static final Map<String, Film> playerFilmBaselines = Collections.synchronizedMap(
        new LinkedHashMap<String, Film>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Film> eldest) {
                return size() > FILM_BASELINE_CACHE_MAX;
            }
        });
    /** Serializes merge+persist of a branch between manager SAVE and the Together save packet. */
    private static final Object FILM_SAVE_MERGE_LOCK = new Object();
    private static final ConcurrentHashMap<UUID, CursorData> playerCursors = new ConcurrentHashMap<>();
    /** Player -> open keyframe-editor clip (timeline avatar source). */
    private static final ConcurrentHashMap<UUID, ClipEditorFocus> playerClipEditors = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<UUID, CommitSelection> playerCommitSelections = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<UUID, FormLockData> playerFormLocks = new ConcurrentHashMap<>();
    private static final Map<ServerPlayerEntity, Map<UUID, AssetSendTask>> awaitingAssetReceipts = new HashMap<>();
    private static final Map<ServerPlayerEntity, AssetSendQueue> assetSendQueues = new ConcurrentHashMap<>();
    private record UploadKey(UUID session, UUID task) {}
    private record UploadFile(Path target, int slices, long bytes, String digest, String base, AssetBundle.Header bundle) {}
    private static final Map<UUID, AssetBundle.Incoming> incomingBundles = new ConcurrentHashMap<>();
    private record UploadPart(UploadFile file, int next, Path temp, long expires) {}
    private static final Map<UploadKey, UploadPart> assetUploadTemps = new ConcurrentHashMap<>();
    private static final Map<ServerPlayerEntity, AssetManifest> assetManifests = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<UUID, Boolean> recordingPlayers = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<UUID, Boolean> playerReceivePush = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, AtomicBoolean> filmSaveDirty = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, ScheduledFuture<?>> filmSaveTasks = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> filmSaveFirstDirty = new ConcurrentHashMap<>();
    private static final ScheduledExecutorService FILM_SAVE_SCHEDULER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "BBSTogether-FilmSaver");
        t.setDaemon(true);
        return t;
    });
    private static final long FILM_SAVE_DELAY_MS = 5000L;
    /** Continuous editing must not delay persisting forever. */
    private static final long FILM_SAVE_MAX_MS = 15000L;
    /**
     * How long a full branch state counts as already delivered. Opening a film does three
     * requests in quick succession (BBS' manager load, the film selection and the join request);
     * only the first one needs to carry the whole film. The window is short enough that a real
     * re-enter later still resynchronizes from disk.
     */
    private static final long BRANCH_DATA_FRESH_MS = 3000L;
    /** Sentinels the client uses for "the dashboard is open" instead of a film id. */
    private static final String FILM_SCREEN_OPEN = "open";

    private static final AtomicLong assetBytesSent = new AtomicLong();
    private static final AtomicLong assetTasksSent = new AtomicLong();
    private static final AtomicLong assetRequestsSeen = new AtomicLong();
    private static final AtomicLong assetPendingDropped = new AtomicLong();
    private static final ScheduledExecutorService ASSET_CHANGE_SCHEDULER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "BBSTogether-AssetChangePing");
        t.setDaemon(true);
        return t;
    });
    /** Shared I/O pool for manifests and download requests. A bounded pool avoids a thread
     *  per packet, so a client spamming resync cannot exhaust the JVM. */
    private static final ThreadPoolExecutor ASSET_IO_EXECUTOR = new ThreadPoolExecutor(
        3, 3, 0L, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(128),
        r -> {
            Thread t = new Thread(r, "BBSTogether-AssetIO");
            t.setDaemon(true);
            return t;
        },
        new ThreadPoolExecutor.DiscardPolicy()
    );
    /** Upload slices must hit the disk in packet order; one writer also keeps the
     *  server thread free of large file writes. */
    private static final ThreadPoolExecutor ASSET_WRITE_EXECUTOR = new ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS,
        new LinkedBlockingQueue<>(2048),
        r -> {
            Thread t = new Thread(r, "BBSTogether-AssetWrite");
            t.setDaemon(true);
            return t;
        },
        new ThreadPoolExecutor.AbortPolicy()
    );
    /** Parse edits, undo requests and saves in arrival order before dispatching to the server. */
    private static final ThreadPoolExecutor FILM_IO_EXECUTOR = new ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS,
        new LinkedBlockingQueue<>(256),
        r -> {
            Thread t = new Thread(r, "BBSTogether-FilmIO");
            t.setDaemon(true);
            return t;
        },
        new ThreadPoolExecutor.DiscardPolicy()
    );
    private static final AtomicBoolean assetChangePingPending = new AtomicBoolean(false);
    private static final ConcurrentHashMap<UUID, Long> uploadRejectNoticeAt = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> manifestQueryAt = new HashMap<>();
    private static final Map<UUID, Long> deferredManifestVersions = new HashMap<>();
    private static final ConcurrentHashMap<UUID, Long> behaviorReportAt = new ConcurrentHashMap<>();
    private static final int ASSET_QUEUE_MAX = 4096;
    private static final Map<UUID, Map<String, PendingUpload>> pendingUploadAggregates = new ConcurrentHashMap<UUID, Map<String, PendingUpload>>();
    private static final long UPLOAD_AGGREGATE_WINDOW_MS = 3000L;

    private static long maxAssetBytes() {
        return 0x80000000L;
    }

    private static long syncMaxBytes() {
        int mb = TogetherSettings.getAssetSyncMaxMb();
        return mb <= 0 ? 0L : (long)mb * 1024L * 1024L;
    }

    private static String branchKey(String filmId, String branch) {
        return filmId + "\t" + branch;
    }

    private static String playerBranch(String filmId, ServerPlayerEntity player) {
        return FilmBranchStore.branchOf(filmId, player.getUuid());
    }

    private static String playerBranch(String filmId, UUID playerId) {
        return FilmBranchStore.branchOf(filmId, playerId);
    }

    private static boolean sameBranch(String filmId, ServerPlayerEntity a, ServerPlayerEntity b) {
        return TogetherServerNetwork.playerBranch(filmId, a).equals(TogetherServerNetwork.playerBranch(filmId, b));
    }

    private static boolean sameBranch(String filmId, UUID a, UUID b) {
        return TogetherServerNetwork.playerBranch(filmId, a).equals(TogetherServerNetwork.playerBranch(filmId, b));
    }

    private static void saveBranchNow(String filmId, String branch, MapType data) {
        FilmBranchStore.setWorking(filmId, branch, data);
        FilmBranchStore.save(filmId, branch);
    }

    private static String playerBaselineKey(UUID playerId, String filmId, String branch) {
        return playerId + "\t" + filmId + "\t" + branch;
    }

    /** Remember the complete film that was just sent to a player, to use as the save-merge base. */
    public static void recordPlayerFilmBaseline(ServerPlayerEntity player, String filmId, String branch, MapType data) {
        if (player == null || filmId == null || filmId.isEmpty() || branch == null || data == null) return;
        try {
            Film film = new Film();
            film.fromData(data);
            playerFilmBaselines.put(playerBaselineKey(player.getUuid(), filmId, branch), film);
        } catch (RuntimeException e) {
            LOGGER.warn("[BBSTogether] Could not record the film baseline for {} / {}: {}", filmId, player.getUuid(), e);
        }
    }

    /** Apply an accepted edit to a player's known film, keeping the baseline in step with deltas. */
    private static void applyPlayerFilmBaselineDelta(ServerPlayerEntity player, String filmId, String branch, List<String> path, BaseType payload) {
        if (player == null) return;
        Film baseline = playerFilmBaselines.get(playerBaselineKey(player.getUuid(), filmId, branch));
        if (baseline == null) return;
        try {
            BaseValue target = resolveSyncTarget(baseline, path);
            if (target != null) {
                applyEdit(target, payload);
            }
        } catch (RuntimeException e) {
            LOGGER.warn("[BBSTogether] Could not update the film baseline for {} / {}: {}", filmId, player.getUuid(), e);
        }
    }

    private static MapType getPlayerFilmBaseline(UUID playerId, String filmId, String branch) {
        Film baseline = playerFilmBaselines.get(playerBaselineKey(playerId, filmId, branch));
        return baseline == null ? null : baseline.toData().asMap();
    }

    /**
     * Merge a full film save into the branch working copy and persist the result. Both BBS'
     * manager SAVE and the Together save packet arrive here, on the server thread, so a save
     * running slightly behind the other player's edit cannot wipe that edit out.
     */
    public static MapType mergeAndSaveFilm(ServerPlayerEntity player, String filmId, String branch, MapType incoming) {
        if (player == null || filmId == null || filmId.isEmpty() || branch == null || incoming == null) return null;
        synchronized (FILM_SAVE_MERGE_LOCK) {
            MapType stored = FilmBranchStore.workingData(filmId, branch);
            if (stored == null) return null;
            MapType base = getPlayerFilmBaseline(player.getUuid(), filmId, branch);
            if (base == null) {
                MapType cached = lastSavedFilmSnapshots.get(branchKey(filmId, branch));
                if (cached != null) base = (MapType) cached.copy();
            }
            MapType merged = FilmSaveMerge.merge(base, incoming, stored, BbsOpManager.canManage(player), player.getUuid());
            /* FilmBranchStore.save writes the main BBS file for the default branch; keep
             * FilmLoadQuietMixin from intercepting that write again as an incoming save. */
            boolean branchSave = FilmLoadContext.beginBranchSave();
            try {
                saveBranchNow(filmId, branch, merged);
            } finally {
                if (branchSave) FilmLoadContext.endBranchSave();
            }
            return merged;
        }
    }

    private static void sendFilmBranchState(MinecraftServer server, ServerPlayerEntity player, String filmId) {
        if (filmId == null || filmId.isEmpty()) {
            return;
        }
        String branch = FilmBranchStore.branchOf(filmId, player.getUuid());
        MapType data = FilmBranchStore.workingData(filmId, branch);

        TogetherServerNetwork.sendFilmBranchStateTo(server, player, filmId, branch, data);
        TogetherServerNetwork.sendFilmBranchMeta(server, player, filmId, branch);
    }

    /**
     * Send the current branch state unless the full film was already delivered moments ago.
     * In that case only the branch name and the commit graph are refreshed, which avoids
     * re-sending a large film two more times every time the editor opens.
     */
    public static void syncFilmBranchState(MinecraftServer server, ServerPlayerEntity player, String filmId) {
        if (filmId == null || filmId.isEmpty()) {
            return;
        }
        String branch = TogetherServerNetwork.playerBranch(filmId, player);
        String key = TogetherServerNetwork.branchKey(filmId, branch);
        Long at = lastBranchStateAt.get(player.getUuid());
        boolean fresh = key.equals(lastBranchStateSent.get(player.getUuid()))
            && at != null
            && System.currentTimeMillis() - at <= BRANCH_DATA_FRESH_MS;

        if (fresh) {
            TogetherServerNetwork.sendFilmBranchMeta(server, player, filmId, branch);
        } else {
            TogetherServerNetwork.sendFilmBranchState(server, player, filmId);
        }
    }

    /** Record that the full film for this player/film/branch is already on the wire. */
    private static void markBranchStateDelivered(ServerPlayerEntity player, String filmId, String branch) {
        if (player == null || filmId == null || filmId.isEmpty()) {
            return;
        }
        lastBranchStateSent.put(player.getUuid(), TogetherServerNetwork.branchKey(filmId, branch));
        lastBranchStateAt.put(player.getUuid(), System.currentTimeMillis());
    }

    private static void sendFilmBranchLabel(ServerPlayerEntity player, String filmId, String branch) {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(filmId);
        buf.writeString(branch == null ? "" : branch);
        TogetherServerNetworking.send(player, CLIENT_FILM_BRANCH, buf);
    }

    private static void sendFilmBranchMeta(MinecraftServer server, ServerPlayerEntity player, String filmId, String branch) {
        TogetherServerNetwork.sendFilmBranchLabel(player, filmId, branch);
        TogetherServerNetwork.sendCommits(player, FilmCommitStore.list(filmId), filmId, branch);
        TogetherServerNetwork.sendCommitSelectionsTo(player, filmId);
        TogetherServerNetwork.sendPlayerCommitPositionsTo(server, player, filmId);
    }

    private static void sendFilmBranchStateTo(MinecraftServer server, ServerPlayerEntity player, String filmId, String branch, MapType data) {
        String previous = playerBranch(filmId, player);
        FilmTransferServer.offer(server, player, FilmTransferOffer.Purpose.BRANCH, filmId, branch, "", null, data,
            () -> previous.equals(playerBranch(filmId, player)), () -> {
                markBranchStateDelivered(player, filmId, branch);
                recordPlayerFilmBaseline(player, filmId, branch, data);
            });
    }

    static void offerFilmOpen(MinecraftServer server, ServerPlayerEntity player, String filmId, UUID request, boolean copy) {
        if (!mchorse.bbs_mod.utils.PermissionUtils.arePanelsAllowed(server, player) || filmId.isEmpty()) {
            FilmTransferServer.cancel(player, request, true);
            return;
        }
        String branch = playerBranch(filmId, player);
        Film film;
        FilmLoadContext.set(player);
        try {
            film = BBSMod.getFilms().load(filmId);
        } finally {
            FilmLoadContext.clear();
        }
        MapType data = film == null ? null : film.toData().asMap();
        FilmTransferServer.offer(server, player, copy ? FilmTransferOffer.Purpose.COPY : FilmTransferOffer.Purpose.OPEN,
            filmId, branch, "", request, data,
            () -> branch.equals(playerBranch(filmId, player)), () -> {
                markBranchStateDelivered(player, filmId, branch);
                recordPlayerFilmBaseline(player, filmId, branch, data);
            });
    }

    /** Deliver one branch's complete film to a player, whichever branch that player is on. */
    public static void sendBranchFilmTo(MinecraftServer server, ServerPlayerEntity player, String filmId, String branch) {
        if (filmId == null || filmId.isEmpty()) {
            return;
        }
        MapType data;
        try {
            data = FilmBranchStore.workingData(filmId, branch);
        } catch (RuntimeException exception) {
            LOGGER.warn("[BBSTogether] Could not serialize film " + filmId + " / " + branch + ": " + exception);
            return;
        }
        if (data == null) {
            return;
        }
        TogetherServerNetwork.sendFilmBranchStateTo(server, player, filmId, branch, data);
    }

    private static long sendIntervalMs() {
        try {
            return ((Number)TogetherSettings.assetSendIntervalMs.get()).longValue();
        }
        catch (Exception e) {
            return 40L;
        }
    }

    private static long sendBatchBytes() {
        try {
            return Math.max(30720L, ((Number)TogetherSettings.assetSendBatchKb.get()).longValue() * 1024L);
        }
        catch (Exception e) {
            return 524288L;
        }
    }

    private static CompressedServerPacketCrusher crusherFor(ServerPlayerEntity player) {
        return playerCrushers.computeIfAbsent(player.getUuid(), k -> new CompressedServerPacketCrusher());
    }

    /**
     * Send a fully built payload through the crusher so it is chunked like every other sync
     * packet. Direct {@link TogetherServerNetworking#send} goes straight to the encoder, so a
     * packet whose size grows with the number of locks, selections or players (asset lock list,
     * film/replay/commit selections, player colors, cursor snapshot) could exceed the encoder
     * limit and drop the connection. Building a {@link PacketByteBuf} then handing its bytes to
     * the crusher keeps those paths bounded. The caller keeps ownership of {@code buf} and must
     * release it after this returns.
     */
    private static void sendChunked(ServerPlayerEntity player, Identifier channel, PacketByteBuf buf) {
        if (player == null || buf == null) {
            return;
        }
        byte[] payload = new byte[buf.readableBytes()];
        buf.getBytes(buf.readerIndex(), payload);
        TogetherServerNetwork.crusherFor(player).sendGuarded(player, channel, payload, null);
    }

    public static void receiveCrusher(ServerPlayerEntity player, PacketByteBuf buf, IBufferReceiver receiver) {
        TogetherServerNetwork.crusherFor(player).receive(buf, receiver);
    }

    public static void setup() {
        TogetherServerNetwork.registerReplayStructureChannels();
        TogetherServerNetworking.preRegister();
        FilmTransferServer.register();
        TogetherServerNetworking.register((Identifier)SERVER_PLAYER_COLOR, (server, player, handler, buf, resp) -> TogetherServerNetwork.handlePlayerColor(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_CURSOR_POSITION, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleCursorPosition(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_KEYFRAME_EDIT_FOCUS, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleKeyframeEditFocus(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_CLIP_EDITOR_FOCUS, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleClipEditorFocus(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_FILM_SELECTION, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleFilmSelection(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_REPLAY_SELECTION, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleReplaySelection(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_REPLAY_FORM_LOCK, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleReplayFormLock(server, player, buf));
        TogetherServerNetworking.register(SERVER_ASSET_APPLIED, (server, player, handler, buf, resp) -> {
            UUID session = TogetherWire.session(player);
            UUID taskId = buf.readUuid();
            String digest = buf.readString(64);
            boolean applied = buf.readBoolean();
            if (buf.isReadable()) return;
            server.execute(() -> {
                if (!TogetherWire.active(player, session)) return;
                Map<UUID, AssetSendTask> receipts = awaitingAssetReceipts.get(player);
                AssetSendTask task = receipts == null ? null : receipts.remove(taskId);
                if (task == null || !task.session.equals(session) || !task.entry.sha256().equals(digest)) return;
                TransferLog.applied(taskId, applied);
                if (applied) {
                    String subject = assetSubject(task.path);
                    BehaviorLogManager.record(player, BehaviorType.DOWNLOAD.id, 3, subject, List.of(subject),
                        Map.of("bytes", Long.toString(task.entry.size()), "status", "applied"));
                } else {
                    LOGGER.debug("Client could not apply asset transfer {}", taskId);
                }
            });
        });
        TogetherServerNetworking.register((Identifier)SERVER_ASSET_REQUEST, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleAssetRequest(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_ASSET_UPLOAD, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleAssetUpload(server, player, buf));
        TogetherServerNetworking.register(SERVER_HELLO, (server, player, handler, buf, resp) -> handleHello(server, player, buf));
        TogetherServerNetworking.register(SERVER_CONSENT_REVOKE, (server, player, handler, buf, resp) -> {
            if (!buf.isReadable(16)) return;
            UUID session = buf.readUuid();
            server.execute(() -> {
                if (TogetherWire.active(player, session)) clearPlayerState(player, server);
            });
        });
        TogetherServerNetworking.register(SERVER_ASSET_RESYNC, (server, player, handler, buf, resp) -> {
            UUID session = TogetherWire.session(player);
            long version = buf.isReadable(Long.BYTES) ? buf.readLong() : 0L;
            server.execute(() -> {
                if (TogetherWire.active(player, session)) deferredManifestVersions.put(player.getUuid(), version);
            });
        });
        TogetherServerNetworking.register((Identifier)SERVER_SYNC_PREF, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleSyncPref(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_FILM_SCREEN, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleFilmScreen(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_RECORDING_FINISHED, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleRecordingFinished(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_FILM_DATA_SYNC, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleFilmDataSync(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_UNDO_SYNC, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleUndoSync(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_FILM_SAVE_SYNC, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleFilmSaveSync(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_FILM_LIST_CHANGED, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleFilmListChanged(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_BEHAVIOR_REPORT, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleBehaviorReport(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_BEHAVIOR_QUERY, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleBehaviorQuery(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_SET_OPERATOR, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleSetOperator(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_REMOVE_PLAYER_LOGS, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleRemovePlayerLogs(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_MODEL_DELETE_REQUEST, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleModelDeleteRequest(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_MODEL_DELETE_DECISION, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleModelDeleteDecision(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_BBSOP_SET, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleBbsopSet(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_BBSOP_GRANT, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleBbsopGrant(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_ASSET_LOCK, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleAssetLock(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_COOP_INVITE, (server, player, handler, buf, resp) -> CoopSessionManager.handleInvite(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_COOP_RESPOND, (server, player, handler, buf, resp) -> CoopSessionManager.handleRespond(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_COOP_PICK, (server, player, handler, buf, resp) -> CoopSessionManager.handlePick(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_COOP_LEAVE, (server, player, handler, buf, resp) -> CoopSessionManager.handleLeave(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_COOP_START, (server, player, handler, buf, resp) -> CoopSessionManager.handleStart(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_COOP_CANCEL, (server, player, handler, buf, resp) -> CoopSessionManager.handleCancel(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_COOP_MOUSE, (server, player, handler, buf, resp) -> CoopSessionManager.handleMouse(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_COMMITS_QUERY, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleCommitsQuery(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_COMMIT_INDEX, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleCommitIndex(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_COMMIT_DIFF, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleCommitDiff(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_COMMIT_HEAD, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleCommitHead(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_COMMIT_RENAME, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleCommitRename(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_COMMIT_SELECTION, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleCommitSelection(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_COMMIT_COLOR, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleCommitColor(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_COMMIT_REVERT, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleCommitRevert(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_COMMIT_SQUASH, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleCommitSquash(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_COMMIT_CREATE, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleCommitCreate(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_BRANCH_CREATE, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleBranchCreate(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_BRANCH_CHECKOUT, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleBranchCheckout(server, player, buf));
        FilmSnapshotServer.registerReceivers();
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            flushManifestQueries(server);
            if ((!assetUploadTemps.isEmpty() || !incomingBundles.isEmpty()) && server.getTicks() % 200 == 0) {
                long now = System.nanoTime();
                incomingBundles.forEach((session, bundle) -> {
                    if (now - bundle.expires >= 0 && incomingBundles.remove(session, bundle)) bundle.close();
                });
                assetUploadTemps.forEach((key, part) -> {
                    if (now - part.expires >= 0 && assetUploadTemps.remove(key, part)) AssetBundle.discard(part.temp);
                });
            }
            FilmTransferServer.tick(server);
            TogetherServerNetwork.sweepUploadAggregates(server);
            CoopSessionManager.sweep(server);
        });
    }

    /** Coalesce bursts without losing the most recent request during the one-second cooldown. */
    private static void flushManifestQueries(MinecraftServer server) {
        if (deferredManifestVersions.isEmpty()) return;
        long now = System.currentTimeMillis();
        deferredManifestVersions.entrySet().removeIf(entry -> {
            UUID id = entry.getKey();
            if (now - manifestQueryAt.getOrDefault(id, 0L) < 1000L) return false;
            ServerPlayerEntity player = server.getPlayerManager().getPlayer(id);
            if (player != null) {
                manifestQueryAt.put(id, now);
                sendAssetManifest(server, player, entry.getValue());
            }
            return true;
        });
    }

    public static void reset() {
        List<Path> uploadTemps = new ArrayList<>();
        synchronized (TogetherWire.class) {
            TogetherWire.reset();
            assetUploadTemps.values().forEach(part -> uploadTemps.add(part.temp));
            assetUploadTemps.clear();
            incomingBundles.values().forEach(AssetBundle.Incoming::close);
            incomingBundles.clear();
        }
        uploadTemps.forEach(AssetBundle::discard);
        FilmTransferServer.reset();
        ASSET_IO_EXECUTOR.getQueue().clear();
        FILM_IO_EXECUTOR.getQueue().clear();
        ASSET_WRITE_EXECUTOR.getQueue().clear();
        playerCrushers.clear();
        ServerCrusherPool.reset();
        pendingUploadAggregates.clear();
        playerEditingFilm.clear();
        lastBranchStateSent.clear();
        lastBranchStateAt.clear();
        playerColors.clear();
        playerCursors.clear();
        playerCommitSelections.clear();
        playerFormLocks.clear();
        playerInFilmScreen.clear();
        deletedFilmIds.clear();
        lastSavedFilmSnapshots.clear();
        playerFilmBaselines.clear();
        FilmCommitStore.unload();
        FilmBranchStore.unload();
        synchronized (playerReplaySelections) {
            playerReplaySelections.clear();
        }
        recordingPlayers.clear();
        playerReceivePush.clear();
        manifestQueryAt.clear();
        deferredManifestVersions.clear();
        for (ScheduledFuture<?> task : filmSaveTasks.values()) {
            task.cancel(false);
        }
        filmSaveTasks.clear();
        filmSaveFirstDirty.clear();
        filmSaveDirty.clear();
        assetChangePingPending.set(false);
        assetSendQueues.values().forEach(queue -> queue.pending.clear());
        assetSendQueues.clear();
        awaitingAssetReceipts.clear();
        assetManifests.clear();
        AssetEgressBudget.reset();
        AssetIngressBudget.reset();
        assetBytesSent.set(0L);
        assetTasksSent.set(0L);
        assetRequestsSeen.set(0L);
        assetPendingDropped.set(0L);
        TransferLog.reset();
        CoopSessionManager.reset();
        ClipLockGuard.reset();
        FilmSnapshotServer.resetState();
    }

    public static List<Text> diagLines(MinecraftServer server) {
        ArrayList<Text> lines = new ArrayList<Text>();
        long rate = AssetEgressBudget.rateBytesPerSec();
        lines.add(Text.translatable("bbs_together.diag.title").formatted(Formatting.GOLD));

        Text budget = rate <= 0L
            ? Text.translatable("bbs_together.diag.budget.unlimited")
            : Text.literal(rate / 1024L + " KiB/s (" + (double)(rate / 1024L) / 1024.0 + " MiB/s)");

        lines.add(Text.translatable("bbs_together.diag.budget", budget).formatted(Formatting.GRAY));
        lines.add(Text.translatable("bbs_together.diag.available", diagValue(AssetEgressBudget.availableBytes() / 1024L)).formatted(Formatting.GRAY));
        int queued = 0;
        boolean anyQueue = false;
        if (server != null) {
            for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
                int n;
                AssetSendQueue queue = assetSendQueues.get(p);
                LinkedBlockingQueue<AssetSendTask> q = queue == null ? null : queue.pending;
                if (q == null || (n = q.size()) <= 0) continue;
                anyQueue = true;
                queued += n;
                Text state = Text.translatable(queue != null && queue.draining.get() ? "bbs_together.diag.player.sending" : "bbs_together.diag.player.idle");
                lines.add(Text.translatable("bbs_together.diag.player", Text.literal(PlayerCompat.name(p.getGameProfile())), diagValue(n), state).formatted(Formatting.GRAY));
            }
        }
        if (!anyQueue) {
            lines.add(Text.translatable("bbs_together.diag.queue.empty").formatted(Formatting.GRAY));
        } else {
            lines.add(Text.translatable("bbs_together.diag.queue.total", diagValue(queued)).formatted(Formatting.GRAY));
        }
        lines.add(Text.translatable("bbs_together.diag.sent", diagValue(assetBytesSent.get() / 1024L / 1024L), diagValue(assetTasksSent.get())).formatted(Formatting.GRAY));
        lines.add(Text.translatable("bbs_together.diag.requests", diagValue(assetRequestsSeen.get())).formatted(Formatting.GRAY));
        lines.add(Text.translatable("bbs_together.diag.pacing", diagValue(TogetherServerNetwork.sendIntervalMs()), diagValue(TogetherServerNetwork.sendBatchBytes() / 1024L)).formatted(Formatting.GRAY));
        long syncMax = TogetherServerNetwork.syncMaxBytes();
        Text limit = syncMax <= 0L
            ? Text.translatable("bbs_together.diag.sync_max.unlimited")
            : Text.translatable("bbs_together.diag.sync_max.value", diagValue(syncMax / 1024L / 1024L));
        lines.add(Text.translatable("bbs_together.diag.sync_max", limit).formatted(Formatting.GRAY));
        lines.add(Text.translatable("bbs_together.diag.dropped", diagValue(assetPendingDropped.get())).formatted(Formatting.GRAY));
        lines.add(Text.translatable("bbs_together.diag.transfer",
            diagValue(TransferLog.egressCompleted()),
            diagValue(TransferLog.egressFailed()),
            diagValue(TransferLog.ingressCompleted()),
            diagValue(TransferLog.averageKiBPerSec()),
            diagValue(TransferLog.budgetWaitMillis())).formatted(Formatting.GRAY));
        lines.add(Text.translatable("bbs_together.diag.hint").formatted(Formatting.GRAY));
        return lines;
    }

    private static Text diagValue(long value) {
        return Text.literal(String.valueOf(value)).formatted(Formatting.WHITE);
    }

    public static void clearPlayerState(ServerPlayerEntity player, MinecraftServer server) {
        UUID session;
        synchronized (TogetherWire.class) {
            session = TogetherWire.session(player);
            TogetherWire.clear(player);
        }
        assetUploadTemps.forEach((key, part) -> {
            if (key.session.equals(session) && assetUploadTemps.remove(key, part)) AssetBundle.discard(part.temp);
        });
        if (session != null) {
            var pending = incomingBundles.remove(session);
            if (pending != null) pending.close();
        }
        FilmTransferServer.clear(player);
        FilmSnapshotServer.leave(player.getUuid());
        try {
            TogetherServerNetwork.flushUploadAggregates(player, true);
            UUID uuid = player.getUuid();
            CoopSessionManager.onDisconnect(uuid, server);
            ClipLockGuard.forgetPlayer(server, uuid);
            ClipEditorFocus goneEditor = playerClipEditors.remove(uuid);
            synchronized (playerReplaySelections) {
                playerReplaySelections.remove(uuid);
            }
            FormLockData formLock = playerFormLocks.remove(uuid);
            recordingPlayers.remove(uuid);
            String goneEditingFilm = playerEditingFilm.remove(uuid);
            playerColors.remove(uuid);
            CursorData goneCursor = playerCursors.remove(uuid);
            CommitSelection goneSelection = playerCommitSelections.remove(uuid);
            playerCrushers.remove(uuid);
            ServerCrusherPool.remove(uuid);
            uploadRejectNoticeAt.remove(uuid);
            manifestQueryAt.remove(uuid);
            deferredManifestVersions.remove(uuid);
            behaviorReportAt.remove(uuid);
            String goneScreenFilm = playerInFilmScreen.remove(uuid);
            playerReceivePush.remove(uuid);
            lastBranchStateSent.remove(uuid);
            lastBranchStateAt.remove(uuid);
            synchronized (playerFilmBaselines) {
                playerFilmBaselines.keySet().removeIf(key -> key.startsWith(uuid + "\t"));
            }
            assetManifests.remove(player);
            var unconfirmed = awaitingAssetReceipts.remove(player);
            if (unconfirmed != null) TransferLog.unconfirmed(unconfirmed.size());
            AssetSendQueue queue = assetSendQueues.remove(player);
            if (queue != null) queue.pending.clear();
            if (!server.isStopping() && !server.isStopped()) {
                if (goneCursor != null) {
                    TogetherServerNetwork.broadcastCursorRemoval(server, goneCursor.filmId, uuid);
                }
                TogetherServerNetwork.broadcastReplaySelections(server, "");
                if (goneSelection != null) {
                    TogetherServerNetwork.broadcastCommitSelections(server, goneSelection.filmId);
                }
                if (goneEditingFilm != null) {
                    TogetherServerNetwork.broadcastPlayerCommitPositions(server, goneEditingFilm);
                }
                if (goneScreenFilm != null && !goneScreenFilm.equals(goneEditingFilm)) {
                    TogetherServerNetwork.broadcastPlayerCommitPositions(server, goneScreenFilm);
                }
                if (goneEditor != null) {
                    TogetherServerNetwork.broadcastClipEditors(server, goneEditor.filmId);
                }
                if (formLock != null) {
                    TogetherServerNetwork.broadcastReplayFormLocks(server, formLock.filmId);
                }
            }
        }
        catch (Exception e) {
            LOGGER.warn("Could not clear player collaboration state", e);
        }
    }

    private static void handlePlayerColor(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        int color = buf.readInt();
        server.execute(() -> {
            playerColors.put(player.getUuid(), color);
            for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
                ConcurrentHashMap<UUID, Integer> concurrentHashMap;
                PacketByteBuf outBuf = PacketByteBufs.create();
                ConcurrentHashMap<UUID, Integer> concurrentHashMap2 = concurrentHashMap = playerColors;
                synchronized (concurrentHashMap2) {
                    outBuf.writeInt(playerColors.size());
                    for (Map.Entry<UUID, Integer> entry : playerColors.entrySet()) {
                        outBuf.writeUuid(entry.getKey());
                        outBuf.writeInt(entry.getValue().intValue());
                    }
                }
                TogetherServerNetwork.sendChunked((ServerPlayerEntity)p, CLIENT_PLAYER_COLORS, outBuf);
                outBuf.release();
            }
        });
    }

    private static void handleCursorPosition(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        int mark = buf.readerIndex();
        try {
            String clearFilmId = buf.readString();
            int clearEditorType = buf.readInt();
            float clearTick = buf.readFloat();
            float clearRow = buf.readFloat();
            int clearSelCount = buf.readInt();
            for (int i = 0; i < clearSelCount; ++i) {
                buf.readInt();
            }
            buf.readInt();
            if (!(clearFilmId == null || clearFilmId.isEmpty() || clearEditorType >= 0 || clearTick >= 0.0f || clearRow >= 0.0f || clearSelCount > 0)) {
                UUID leaver = player.getUuid();
                server.execute(() -> {
                    playerEditingFilm.remove(leaver, clearFilmId);
                    playerCursors.remove(leaver);
                    ClipEditorFocus goneEditor = playerClipEditors.remove(leaver);
                    ClipLockGuard.forgetPlayer(server, leaver);
                    TogetherServerNetwork.broadcastFilmSelections(server);
                    TogetherServerNetwork.together_broadcastCursorSnapshot(server, clearFilmId);
                    if (goneEditor != null) {
                        TogetherServerNetwork.broadcastClipEditors(server, goneEditor.filmId);
                    }
                });
                return;
            }
            buf.readerIndex(mark);
        }
        catch (RuntimeException runtimeException) {
            buf.readerIndex(mark);
        }
        String filmId = buf.readString();
        int editorType = buf.readInt();
        float tick = buf.readFloat();
        float row = buf.readFloat();
        int selCount = buf.readInt();
        ArrayList<Integer> selected = new ArrayList<Integer>(Math.min(selCount, 512));
        for (int i = 0; i < selCount; ++i) {
            selected.add(buf.readInt());
        }
        int playheadTick = buf.readInt();
        boolean leaving = editorType < 0;
        server.execute(() -> {
            playerEditingFilm.put(player.getUuid(), filmId);
            ClipEditorFocus previousEditor = playerClipEditors.get(player.getUuid());
            if (previousEditor != null && !previousEditor.filmId.equals(filmId)) {
                playerClipEditors.remove(player.getUuid());
                TogetherServerNetwork.broadcastClipEditors(server, previousEditor.filmId);
            }
            ClipLockGuard.trackCursor(player.getUuid(), editorType);
            if (leaving) {
                playerCursors.remove(player.getUuid());
            } else {
                playerCursors.put(player.getUuid(), new CursorData(filmId, editorType, tick, row, selected, playheadTick));
            }
            for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
                CursorData fallback;
                if (p.getUuid().equals(player.getUuid())) continue;
                String otherFilm = playerEditingFilm.get(p.getUuid());
                if (otherFilm == null && (fallback = playerCursors.get(p.getUuid())) != null) {
                    otherFilm = fallback.filmId;
                }
                if (otherFilm == null || !otherFilm.equals(filmId) || !TogetherServerNetwork.sameBranch(filmId, player, p)) continue;
                PacketByteBuf outBuf = PacketByteBufs.create();
                outBuf.writeBoolean(false);
                outBuf.writeInt(1);
                outBuf.writeUuid(player.getUuid());
                outBuf.writeInt(editorType);
                outBuf.writeFloat(tick);
                outBuf.writeFloat(row);
                outBuf.writeInt(selected.size());
                Iterator iterator = selected.iterator();
                while (iterator.hasNext()) {
                    int idx = (Integer)iterator.next();
                    outBuf.writeInt(idx);
                }
                outBuf.writeInt(playheadTick);
                TogetherServerNetwork.sendChunked((ServerPlayerEntity)p, CLIENT_CURSOR_POSITIONS, outBuf);
                outBuf.release();
            }
        });
    }

    private static void handleKeyframeEditFocus(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        String filmId = buf.readString();
        int clipIndex = buf.readInt();
        server.execute(() -> ClipLockGuard.trackKeyframeFocus(player.getUuid(), filmId, TogetherServerNetwork.playerBranch(filmId, player), clipIndex));
    }

    /** Updates a player's open keyframe editor; an empty film id or negative index clears it. */
    private static void handleClipEditorFocus(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        String filmId = buf.readString();
        int clipIndex = buf.readInt();
        server.execute(() -> {
            UUID uuid = player.getUuid();
            ClipEditorFocus previous = playerClipEditors.get(uuid);
            String oldFilm = previous == null ? null : previous.filmId;
            String newFilm = (filmId == null || filmId.isEmpty() || clipIndex < 0) ? null : filmId;
            if (newFilm == null) {
                playerClipEditors.remove(uuid);
            } else {
                playerClipEditors.put(uuid, new ClipEditorFocus(uuid, newFilm, clipIndex));
            }
            if (oldFilm != null && !oldFilm.equals(newFilm)) {
                TogetherServerNetwork.broadcastClipEditors(server, oldFilm);
            }
            if (newFilm != null) {
                TogetherServerNetwork.broadcastClipEditors(server, newFilm);
            }
        });
    }

    /** Sends a film's editor snapshot to its viewers, keeping only editors on the viewer's branch. */
    static void broadcastClipEditors(MinecraftServer server, String filmId) {
        if (server == null || filmId == null || filmId.isEmpty()) {
            return;
        }
        for (ServerPlayerEntity recipient : server.getPlayerManager().getPlayerList()) {
            UUID recipientId = recipient.getUuid();
            String recipientFilm = playerEditingFilm.get(recipientId);
            if (recipientFilm == null) {
                CursorData ownCursor = playerCursors.get(recipientId);
                recipientFilm = ownCursor == null ? null : ownCursor.filmId;
            }
            if (!filmId.equals(recipientFilm)) {
                continue;
            }
            ArrayList<ClipEditorFocus> entries = new ArrayList<>();
            for (Map.Entry<UUID, ClipEditorFocus> entry : playerClipEditors.entrySet()) {
                ClipEditorFocus focus = entry.getValue();
                if (!filmId.equals(focus.filmId) || !TogetherServerNetwork.sameBranch(filmId, recipientId, entry.getKey())) {
                    continue;
                }
                if (server.getPlayerManager().getPlayer(entry.getKey()) == null) {
                    continue;
                }
                entries.add(focus);
            }
            PacketByteBuf out = PacketByteBufs.create();
            out.writeString(filmId);
            out.writeInt(entries.size());
            for (int i = 0; i < entries.size(); ++i) {
                ClipEditorFocus focus = entries.get(i);
                ServerPlayerEntity editor = server.getPlayerManager().getPlayer(focus.playerId);
                out.writeUuid(focus.playerId);
                out.writeString(PlayerCompat.name(editor.getGameProfile()));
                out.writeInt(focus.clipIndex);
            }
            TogetherServerNetwork.sendChunked(recipient, CLIENT_CLIP_EDITORS, out);
            out.release();
        }
    }

    private static void broadcastCursorRemoval(MinecraftServer server, String filmId, UUID gone) {
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            String otherFilm;
            if (p.getUuid().equals(gone) || (otherFilm = playerEditingFilm.get(p.getUuid())) == null || !otherFilm.equals(filmId) || !TogetherServerNetwork.sameBranch(filmId, gone, p.getUuid())) continue;
            PacketByteBuf outBuf = PacketByteBufs.create();
            outBuf.writeBoolean(false);
            outBuf.writeInt(1);
            outBuf.writeUuid(gone);
            outBuf.writeInt(-1);
            outBuf.writeFloat(0.0f);
            outBuf.writeFloat(0.0f);
            outBuf.writeInt(0);
            outBuf.writeInt(0);
            TogetherServerNetwork.sendChunked((ServerPlayerEntity)p, CLIENT_CURSOR_POSITIONS, outBuf);
            outBuf.release();
        }
    }

    private static void handleFilmSelection(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        String filmId = buf.readString();
        server.execute(() -> {
            if (filmId.isEmpty()) {
                String goneFilm = playerEditingFilm.remove(player.getUuid());
                ClipEditorFocus goneEditor = playerClipEditors.remove(player.getUuid());
                lastBranchStateSent.remove(player.getUuid());
                lastBranchStateAt.remove(player.getUuid());
                CommitSelection gone = playerCommitSelections.remove(player.getUuid());
                if (gone != null) {
                    TogetherServerNetwork.broadcastCommitSelections(server, gone.filmId);
                }
                if (goneFilm != null) {
                    TogetherServerNetwork.broadcastPlayerCommitPositions(server, goneFilm);
                }
                if (goneEditor != null) {
                    TogetherServerNetwork.broadcastClipEditors(server, goneEditor.filmId);
                }
            } else {
                playerEditingFilm.put(player.getUuid(), filmId);
                ClipEditorFocus previousEditor = playerClipEditors.get(player.getUuid());
                if (previousEditor != null && !previousEditor.filmId.equals(filmId)) {
                    playerClipEditors.remove(player.getUuid());
                    TogetherServerNetwork.broadcastClipEditors(server, previousEditor.filmId);
                }
                /* The manager load that just opened this film may already have delivered the
                 * branch content; only refresh the branch label and commit graph then. */
                TogetherServerNetwork.syncFilmBranchState(server, player, filmId);
                TogetherServerNetwork.broadcastClipEditors(server, filmId);
            }
            TogetherServerNetwork.broadcastFilmSelections(server);
            if (!filmId.isEmpty()) {
                TogetherServerNetwork.broadcastPlayerCommitPositions(server, filmId);
            }
        });
    }

    private static void broadcastFilmSelections(MinecraftServer server) {
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeInt(playerEditingFilm.size());
            for (Map.Entry<UUID, String> entry : playerEditingFilm.entrySet()) {
                buf.writeUuid(entry.getKey());
                buf.writeString(entry.getValue());
            }
            TogetherServerNetwork.sendChunked((ServerPlayerEntity)p, CLIENT_FILM_SELECTIONS, buf);
            buf.release();
        }
    }

    private static void handleReplaySelection(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        int mark = buf.readerIndex();
        try {
            String clearFilmId = buf.readString();
            int clearIndex = buf.readInt();
            if (clearFilmId != null && !clearFilmId.isEmpty() && clearIndex < 0) {
                UUID leaver = player.getUuid();
                server.execute(() -> {
                    LinkedHashMap<UUID, Integer> selections;
                    LinkedHashMap<UUID, Integer> linkedHashMap = selections = playerReplaySelections;
                    synchronized (linkedHashMap) {
                        selections.remove(leaver);
                    }
                    TogetherServerNetwork.broadcastReplaySelections(server, clearFilmId);
                });
                return;
            }
            buf.readerIndex(mark);
        }
        catch (RuntimeException runtimeException) {
            buf.readerIndex(mark);
        }
        String filmId = buf.readString();
        int replayIndex = buf.readInt();
        server.execute(() -> {
            LinkedHashMap<UUID, Integer> linkedHashMap;
            if (!filmId.isEmpty()) {
                playerEditingFilm.put(player.getUuid(), filmId);
            }
            LinkedHashMap<UUID, Integer> linkedHashMap2 = linkedHashMap = playerReplaySelections;
            synchronized (linkedHashMap2) {
                playerReplaySelections.remove(player.getUuid());
                if (replayIndex >= 0) {
                    playerReplaySelections.put(player.getUuid(), replayIndex);
                }
            }
            TogetherServerNetwork.broadcastReplaySelections(server, filmId);
        });
    }

    public static void broadcastReplaySelections(MinecraftServer server, String filmId) {
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeBoolean(false);
            buf.writeString(filmId);
            List<Map.Entry<UUID, Integer>> replayEntries = new ArrayList<>();
            synchronized (playerReplaySelections) {
                for (Map.Entry<UUID, Integer> entry : playerReplaySelections.entrySet()) {
                    if (!filmId.isEmpty() && !TogetherServerNetwork.sameBranch(filmId, p.getUuid(), entry.getKey())) continue;
                    replayEntries.add(entry);
                }
            }
            buf.writeInt(replayEntries.size());
            for (Map.Entry<UUID, Integer> entry : replayEntries) {
                buf.writeUuid(entry.getKey());
                buf.writeInt(entry.getValue());
            }
            synchronized (playerColors) {
                buf.writeInt(playerColors.size());
                for (Map.Entry<UUID, Integer> entry : playerColors.entrySet()) {
                    buf.writeUuid(entry.getKey());
                    buf.writeInt(entry.getValue());
                }
            }
            TogetherServerNetwork.sendChunked((ServerPlayerEntity)p, CLIENT_REPLAY_SELECTIONS, buf);
            buf.release();
        }
    }

    private static void handleReplayFormLock(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        String filmId = buf.readString();
        int replayIndex = buf.readInt();
        boolean locked = buf.readBoolean();
        server.execute(() -> {
            if (locked && replayIndex >= 0) {
                playerFormLocks.put(player.getUuid(), new FormLockData(filmId, replayIndex));
            } else {
                playerFormLocks.remove(player.getUuid());
            }
            TogetherServerNetwork.broadcastReplayFormLocks(server, filmId);
        });
    }

    private static void broadcastReplayFormLocks(MinecraftServer server, String filmId) {
        ArrayList<Map.Entry<UUID, FormLockData>> entries = new ArrayList<Map.Entry<UUID, FormLockData>>();
        for (Map.Entry<UUID, FormLockData> entry : playerFormLocks.entrySet()) {
            if (!entry.getValue().filmId.equals(filmId)) continue;
            entries.add(entry);
        }
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            PacketByteBuf outBuf = PacketByteBufs.create();
            outBuf.writeString(filmId);
            ArrayList<Map.Entry> visible = new ArrayList<Map.Entry>();
            for (Map.Entry entry : entries) {
                if (!TogetherServerNetwork.sameBranch(filmId, p.getUuid(), (UUID)entry.getKey())) continue;
                visible.add(entry);
            }
            outBuf.writeInt(visible.size());
            for (Map.Entry entry : visible) {
                outBuf.writeUuid((UUID)entry.getKey());
                outBuf.writeInt(((FormLockData)entry.getValue()).replayIndex);
            }
            TogetherServerNetwork.sendChunked((ServerPlayerEntity)p, CLIENT_REPLAY_FORM_LOCKS, outBuf);
            outBuf.release();
        }
    }

    public static void sendAssetManifest(MinecraftServer server, ServerPlayerEntity player) {
        TogetherServerNetwork.sendAssetManifest(server, player, 0L);
    }

    public static void sendAssetManifest(MinecraftServer server, ServerPlayerEntity player, long clientVersion) {
        UUID session = TogetherWire.session(player);
        File assetsFolder = BBSMod.getAssetsFolder();
        if (session == null || assetsFolder == null || FilmTransferServer.isLocal(server, player)) return;
        Path root = assetsFolder.toPath();
        ASSET_IO_EXECUTOR.execute(() -> {
            if (!TogetherWire.active(player, session)) return;
            long stamp = AssetBundle.beginScan();
            try {
                Map<String, AssetDownloadEntry> entries = new java.util.TreeMap<>();
                if (Files.isDirectory(root)) {
                    Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
                        @Override
                        public FileVisitResult visitFile(Path path, BasicFileAttributes attrs) throws IOException {
                            if (!TogetherWire.active(player, session)) return FileVisitResult.TERMINATE;
                            String relativePath = root.relativize(path).toString().replace(File.separator, "/");
                            if (!attrs.isRegularFile() || !isAdvertisedAsset(relativePath)) return FileVisitResult.CONTINUE;
                            AssetDownloadEntry entry = describeAsset(path, attrs);
                            if (entry == null) throw new IOException("Asset changed during manifest scan");
                            entries.put(relativePath, entry);
                            return FileVisitResult.CONTINUE;
                        }
                    });
                }
                MapType manifest = new MapType();
                StringBuilder fingerprint = new StringBuilder();
                MapType removed = new MapType();
                AssetHistory.removals(assetsFolder).forEach((path, digest) -> {
                    if (entries.containsKey(path)) return;
                    removed.putString(path, digest);
                    fingerprint.append('-').append(path.length()).append(':').append(path).append(digest).append('\n');
                });
                if (!removed.isEmpty()) manifest.put(AssetHistory.REMOVED, removed);
                entries.forEach((path, entry) -> {
                    String encoded = entry.encode();
                    manifest.putString(path, encoded);
                    fingerprint.append(path.length()).append(':').append(path).append(encoded).append('\n');
                });
                long version = fingerprintVersion(fingerprint.toString());
                boolean unchanged = clientVersion != 0L && clientVersion == version;
                server.execute(() -> {
                    if (!TogetherWire.active(player, session)) return;
                    if (!AssetBundle.validScan(stamp)) {
                        deferredManifestVersions.putIfAbsent(player.getUuid(), clientVersion);
                        return;
                    }
                    assetManifests.put(player, new AssetManifest(session, Map.copyOf(entries)));
                    crusherFor(player).sendGuarded(player, CLIENT_ASSET_MANIFEST, unchanged ? new MapType() : manifest, out -> {
                        out.writeBoolean(unchanged);
                        out.writeLong(version);
                    });
                });
            }
            catch (Exception e) {
                if (AssetBundle.validScan(stamp)) {
                    LOGGER.warn("Could not describe the assets on this server", e);
                } else {
                    server.execute(() -> {
                        if (TogetherWire.active(player, session)) deferredManifestVersions.putIfAbsent(player.getUuid(), clientVersion);
                    });
                }
            }
        });
    }

    private static boolean isAdvertisedAsset(String path) {
        if (!AssetPaths.isPublishable(path)) return false;
        // Tombstones apply to every descendant. No directory scan is needed per file or chunk.
        if (!path.regionMatches(true, 0, "models/", 0, 7)) return true;
        String model = path.indexOf('/', 7) < 0 ? ModelPathUtils.extractModelId(path) : path.substring(7);
        return !AssetTombstones.isTombstoned(model);
    }

    private static AssetDownloadEntry describeAsset(Path path, BasicFileAttributes attrs) throws IOException {
        String sha256 = FileHashes.sha256(path);
        BasicFileAttributes current = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (sha256 == null || !AssetRevision.same(attrs, current)) return null;
        return new AssetDownloadEntry(attrs.size(), attrs.lastModifiedTime().toMillis(), sha256);
    }

    private static long fingerprintVersion(String content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] hash = digest.digest(content.getBytes(StandardCharsets.UTF_8));
            long v = 0L;
            for (int i = 0; i < 8; ++i) {
                v = v << 8 | (long)(hash[i] & 0xFF);
            }
            return v;
        }
        catch (NoSuchAlgorithmException e) {
            return content.hashCode();
        }
    }
    public static void sendInitialFilmSync(MinecraftServer server, ServerPlayerEntity player) {
        try {
            TogetherServerNetwork.broadcastFilmSelections(server);
            TogetherServerNetwork.broadcastReplaySelections(server, "");
            TogetherServerNetwork.broadcastFilmScreens(server);
            TogetherServerNetwork.sendAllCommitSelections(server, player);
            TogetherServerNetwork.sendAllPlayerCommitPositions(server, player);
        }
        catch (Exception e) {
            LOGGER.warn("Could not send initial film state", e);
        }
    }

    private static void handleAssetRequest(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        UUID session = TogetherWire.session(player);
        if (session == null || FilmTransferServer.isLocal(server, player)) return;
        int count = buf.readUnsignedShort();
        if (count == 0 || count > 256) return;
        List<AssetDownloadRequest> requests = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            requests.add(new AssetDownloadRequest(buf.readUuid(), buf.readString(AssetPaths.MAX_PATH), buf.readString(64)));
        }
        if (buf.isReadable()) return;
        server.execute(() -> {
            if (!TogetherWire.active(player, session)) return;
            AssetManifest manifest = assetManifests.get(player);
            long limit = syncMaxBytes() > 0 ? Math.min(syncMaxBytes(), maxAssetBytes()) : maxAssetBytes();
            assetRequestsSeen.addAndGet(requests.size());
            for (AssetDownloadRequest request : requests) {
                AssetDownloadEntry entry = manifest == null || !manifest.session.equals(session)
                    ? null : manifest.entries.get(request.path);
                if (entry == null || !entry.sha256().equals(request.digest) || !isAdvertisedAsset(request.path)) {
                    rejectAssetSend(player, session, request.id, "changed");
                } else if (entry.size() > limit) {
                    rejectAssetSend(player, session, request.id, "too_large");
                } else {
                    enqueueAssetSend(server, player, new AssetSendTask(session, request.id, request.path, entry));
                }
            }
        });
    }

    private static void noticeUploadRejected(MinecraftServer server, ServerPlayerEntity player, UUID session) {
        long now = System.currentTimeMillis();
        /* Account-level rejection: no path is known yet, so ack with an empty path. Clients
         * waiting on any upload ack fail fast instead of timing out after 60 s. */
        TogetherServerNetwork.ackAssetUpload(server, player, session, new UUID(0, 0), "", "", false, "no_permission");
        Long last = uploadRejectNoticeAt.get(player.getUuid());
        if (last != null && now - last < 30000L) {
            return;
        }
        uploadRejectNoticeAt.put(player.getUuid(), now);
        server.execute(() -> player.sendMessage(Text.translatable("bbs_together.sync.upload.rejected"), false));
    }

    /** Tell an uploader the terminal fate of one uploaded file. Sent after the bytes are on
     *  disk (ok) or after a rejection that will never succeed on retry (not ok). Best-effort:
     *  a dropped receipt only costs the client a timeout, never a corrupted file. */
    private static void ackAssetUpload(MinecraftServer server, ServerPlayerEntity uploader, UUID session, UUID task, String relativePath, String digest, boolean ok, String code) {
        if (uploader == null) {
            return;
        }
        String path = relativePath == null ? "" : relativePath;
        String hash = digest == null ? "" : digest;
        String reason = code == null ? "" : code;
        server.execute(() -> {
            if (!TogetherWire.active(uploader, session) || server.getPlayerManager().getPlayer(uploader.getUuid()) != uploader) {
                return;
            }
            try {
                TogetherServerNetwork.crusherFor(uploader).sendGuarded((PlayerEntity)uploader, CLIENT_ASSET_UPLOAD_ACK, new byte[0], out -> {
                    out.writeUuid(task);
                    out.writeString(path, AssetPaths.MAX_PATH);
                    out.writeString(hash, 64);
                    out.writeBoolean(ok);
                    out.writeString(reason, 64);
                });
            }
            catch (Exception e) {
                LOGGER.warn("Could not send asset upload result", e);
            }
        });
    }

    /** Report a failed approved attempt to its originating connection. */
    private static void rejectAssetSend(ServerPlayerEntity player, UUID session, UUID request, String reason) {
        if (!TogetherWire.active(player, session)) return;
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeUuid(request);
        buf.writeString(reason, 32);
        TogetherServerNetworking.send(player, CLIENT_ASSET_REJECTED, buf);
    }

    private static void handleAssetUpload(MinecraftServer server, ServerPlayerEntity uploader, PacketByteBuf buf) {
        UUID session = TogetherWire.session(uploader);
        if (session == null) return;
        if (!BbsOpManager.isAllowed(uploader, BbsOpDomain.UPLOAD)) {
            noticeUploadRejected(server, uploader, session);
            return;
        }
        crusherFor(uploader).receive(buf, (bytes, sourceBuf) -> {
            if (sourceBuf.readableBytes() > 8192) return;
            UUID task = sourceBuf.readUuid();
            String path = sourceBuf.readString(AssetPaths.MAX_PATH);
            byte[] header = new byte[sourceBuf.readableBytes()];
            sourceBuf.readBytes(header);
            try {
                ASSET_WRITE_EXECUTOR.execute(() -> {
                    if (!TogetherWire.active(uploader, session)) return;
                    PacketByteBuf data = PacketByteBufs.create();
                    try {
                        data.writeBytes(header);
                        writeAssetUpload(server, uploader, session, task, path, bytes, data);
                    } catch (RuntimeException e) {
                        ackAssetUpload(server, uploader, session, task, path, "", false, "bad_seq");
                        LOGGER.debug("Malformed asset upload", e);
                    } finally {
                        data.release();
                    }
                });
            } catch (RejectedExecutionException busy) {
                ackAssetUpload(server, uploader, session, task, path, "", false, "busy");
            }
        });
    }

    private static void writeAssetUpload(MinecraftServer server, ServerPlayerEntity uploader, UUID session,
                                         UUID task, String path, byte[] bytes, PacketByteBuf data) {
        BbsOpDomain domain = BbsOpDomain.assetDomain(path);
        if (!BbsOpManager.isAllowed(uploader, BbsOpDomain.UPLOAD) || !BbsOpManager.isAllowed(uploader, domain)) {
            ackAssetUpload(server, uploader, session, task, path, "", false, "no_permission");
            return;
        }
        int seq = data.readInt();
        int count = data.readInt();
        long size = data.readLong();
        String digest = data.readString(64);
        String base = data.readString(64);
        String group = AssetBundle.root(path);
        AssetBundle.Header bundle = group.isEmpty() ? null
            : new AssetBundle.Header(data.readUuid(), data.readInt(), data.readInt(), data.readString(64));
        if (bundle != null && (bundle.index() < 0 || bundle.index() >= bundle.count()
            || bundle.count() > AssetBundle.MAX_FILES || !AssetDownloadEntry.validDigest(bundle.base()))) {
            ackAssetUpload(server, uploader, session, task, path, digest, false, "bad_seq");
            return;
        }
        if (!AssetPaths.isPublishable(path) || !AssetDownloadEntry.validDigest(digest)
            || (!base.isEmpty() && !AssetDownloadEntry.validDigest(base)) || data.isReadable()) {
            ackAssetUpload(server, uploader, session, task, path, "", false, "bad_path");
            return;
        }
        if (count < 1 || count > 4096 || seq < 0 || seq >= count) {
            ackAssetUpload(server, uploader, session, task, path, "", false, "bad_seq");
            return;
        }
        long configuredLimit = syncMaxBytes();
        long limit = configuredLimit > 0L ? Math.min(configuredLimit, maxAssetBytes()) : maxAssetBytes();
        if (bytes == null || size < 0L || size > limit || bytes.length > limit) {
            ackAssetUpload(server, uploader, session, task, path, digest, false, "too_large");
            return;
        }
        File root = BBSMod.getAssetsFolder();
        if (root == null) {
            ackAssetUpload(server, uploader, session, task, path, digest, false, "no_assets");
            return;
        }
        String model = ModelPathUtils.extractModelId(path);
        if (model != null && isModelTombstoned(model)) {
            ackAssetUpload(server, uploader, session, task, path, digest, false, "deleted");
            return;
        }
        if (model != null && !AssetLockManager.canEdit(uploader.getUuid(), AssetLockType.MODEL, model)) {
            AssetLockManager.notifyLocked(server, uploader, AssetLockType.MODEL);
            ackAssetUpload(server, uploader, session, task, path, digest, false, "locked");
            return;
        }
        Path target = AssetPaths.resolveSafe(root, path);
        if (target == null || target.getParent() == null) {
            ackAssetUpload(server, uploader, session, task, path, digest, false, "bad_path");
            return;
        }
        UploadKey key = new UploadKey(session, task);
        UploadFile file = new UploadFile(target, count, size, digest, base, bundle);
        UploadPart previous = assetUploadTemps.remove(key);
        Path temp = previous == null ? null : previous.temp;
        try {
            if (Files.exists(AssetHistory.archive(root, "removed", path), LinkOption.NOFOLLOW_LINKS)) {
                ackAssetUpload(server, uploader, session, task, path, digest, false, "deleted");
                return;
            }
            if (seq == 0 && !AssetRevision.read(target).matches(base, digest)) {
                ackAssetUpload(server, uploader, session, task, path, digest, false, "stale_base");
                sendAssetManifest(server, uploader);
                return;
            }
            if (previous == null ? seq != 0 : previous.next != seq || !previous.file.equals(file)) {
                ackAssetUpload(server, uploader, session, task, path, digest, false, "missing_part");
                return;
            }
            TransferLog.ingressBegin();
            long wait = AssetIngressBudget.reserve(bytes.length);
            if (wait > 0L) TimeUnit.NANOSECONDS.sleep(wait);
            if (!TogetherWire.active(uploader, session)) return;
            if (temp == null) {
                Files.createDirectories(target.getParent());
                temp = Files.createTempFile(target.getParent(), ".together-", ".bbsup");
            }
            Files.write(temp, bytes, StandardOpenOption.APPEND, LinkOption.NOFOLLOW_LINKS);
            long received = Files.size(temp);
            if (received > limit || received > size) {
                ackAssetUpload(server, uploader, session, task, path, digest, false, "too_large");
                return;
            }
            if (seq < count - 1) {
                synchronized (TogetherWire.class) {
                    if (!TogetherWire.active(uploader, session)) return;
                    long expires = System.nanoTime() + TimeUnit.MINUTES.toNanos(5);
                    assetUploadTemps.put(key, new UploadPart(file, seq + 1, temp, expires));
                    temp = null;
                }
                return;
            }
            if (received != size) {
                ackAssetUpload(server, uploader, session, task, path, digest, false, "incomplete");
                return;
            }
            String actual = FileHashes.sha256(temp);
            if (!digest.equals(actual)) {
                ackAssetUpload(server, uploader, session, task, path, digest, false, "sha_mismatch");
                return;
            }
            if (bundle != null) {
                AssetBundle.Item item = new AssetBundle.Item(path, target, temp, base, digest, size);
                if (stageBundle(server, uploader, session, task, root, group, bundle, item)) temp = null;
                return;
            }
            AssetRevision revision = AssetRevision.read(target);
            boolean changed = !digest.equals(revision.digest());
            if (!revision.matches(base, digest)) {
                ackAssetUpload(server, uploader, session, task, path, digest, false, "stale_base");
                sendAssetManifest(server, uploader);
                return;
            }
            try (var backup = changed ? AssetHistory.prepare(root, path, target, revision) : null) {
                synchronized (TogetherWire.class) {
                    if (!TogetherWire.active(uploader, session)) return;
                    if (!BbsOpManager.isAllowed(uploader, BbsOpDomain.UPLOAD) || !BbsOpManager.isAllowed(uploader, domain)
                        || (model != null && (isModelTombstoned(model) || !AssetLockManager.canEdit(uploader.getUuid(), AssetLockType.MODEL, model)))) {
                        ackAssetUpload(server, uploader, session, task, path, digest, false, "no_permission");
                        return;
                    }
                    if (!target.equals(AssetPaths.resolveSafe(BBSMod.getAssetsFolder(), path))
                        || (changed && !backup.publish(revision, temp, target))) {
                        ackAssetUpload(server, uploader, session, task, path, digest, false, "stale_base");
                        sendAssetManifest(server, uploader);
                        return;
                    }
                }
            }
            finalizeUpload(server, uploader, session, task, path, size, digest, changed);
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            ackAssetUpload(server, uploader, session, task, path, digest, false, "interrupted");
        }
        catch (IOException e) {
            if (TogetherWire.active(uploader, session)) {
                ackAssetUpload(server, uploader, session, task, path, digest, false, "io_error");
                LOGGER.warn("Could not write asset upload {}", path, e);
            }
        }
        finally {
            AssetBundle.discard(temp);
        }
    }

    private static boolean stageBundle(MinecraftServer server, ServerPlayerEntity uploader, UUID session, UUID task,
                                       File root, String group, AssetBundle.Header header, AssetBundle.Item item) throws IOException {
        AssetBundle.Incoming pending = incomingBundles.remove(session);
        if (header.index() == 0) {
            if (pending != null) pending.close();
            pending = new AssetBundle.Incoming(header, group);
        }
        if (pending == null || !pending.add(header, item)) {
            if (pending != null) pending.close();
            ackAssetUpload(server, uploader, session, task, item.path(), item.digest(), false, "bad_seq");
            return false;
        }
        if (!header.last()) {
            synchronized (TogetherWire.class) {
                if (!TogetherWire.active(uploader, session)) {
                    pending.close();
                    return false;
                }
                incomingBundles.put(session, pending);
            }
            ackAssetUpload(server, uploader, session, task, item.path(), item.digest(), true, "staged");
            return true;
        }
        try (AssetBundle.Incoming complete = pending) {
            // The upload writer also serializes administrative file changes. Resolve
            // ownership here, before acquiring the session guard for the final move.
            Set<String> models = new HashSet<>();
            for (AssetBundle.Item part : complete.items) {
                if (Files.exists(AssetHistory.archive(root, "removed", part.path()), LinkOption.NOFOLLOW_LINKS)) {
                    ackAssetUpload(server, uploader, session, task, item.path(), item.digest(), false, "deleted");
                    sendAssetManifest(server, uploader);
                    return false;
                }
                String model = ModelPathUtils.extractModelId(part.path());
                if (model != null) models.add(model);
            }
            BbsOpDomain domain = BbsOpDomain.assetDomain(item.path());
            if (!header.base().equals(AssetBundle.versionOnDisk(root, group))
                || !AssetBundle.publish(root, complete.items, TogetherWire.class,
                    () -> canPublishBundle(uploader, session, root, domain, models))) {
                ackAssetUpload(server, uploader, session, task, item.path(), item.digest(), false, "stale_base");
                sendAssetManifest(server, uploader);
                return false;
            }
            for (AssetBundle.Item part : complete.items) {
                TransferLog.ingress(uploader.getUuid(), part.path(), part.size(), true);
                recordUploadBehavior(uploader, part.path(), part.size());
            }
            ackAssetUpload(server, uploader, session, task, item.path(), item.digest(), true, "");
            scheduleAssetsChangedPing(server, uploader);
            return true;
        }
    }

    private static boolean canPublishBundle(ServerPlayerEntity player, UUID session, File root,
                                            BbsOpDomain domain, Set<String> models) {
        if (!TogetherWire.active(player, session) || !root.equals(BBSMod.getAssetsFolder())
            || !BbsOpManager.isAllowed(player, BbsOpDomain.UPLOAD)
            || !BbsOpManager.isAllowed(player, domain)) return false;
        for (String model : models) {
            if (isModelTombstoned(model) || !AssetLockManager.canEdit(player.getUuid(), AssetLockType.MODEL, model)) {
                return false;
            }
        }
        return true;
    }

    private static void finalizeUpload(MinecraftServer server, ServerPlayerEntity uploader, UUID session, UUID task,
                                       String path, long size, String digest, boolean changed) {
        TransferLog.ingress(uploader.getUuid(), path, size, changed);
        ackAssetUpload(server, uploader, session, task, path, digest, true, "");
        if (!changed) return;
        recordUploadBehavior(uploader, path, size);
        scheduleAssetsChangedPing(server, uploader);
    }

    public static void broadcastAssetsChanged(MinecraftServer server) {
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
            TogetherServerNetworking.send(player, CLIENT_ASSETS_CHANGED, PacketByteBufs.create());
        }
    }

    private static void scheduleAssetsChangedPing(MinecraftServer server, ServerPlayerEntity uploader) {
        if (!assetChangePingPending.compareAndSet(false, true)) {
            return;
        }
        UUID uploaderId = uploader.getUuid();
        ASSET_CHANGE_SCHEDULER.schedule(() -> {
            assetChangePingPending.set(false);
            try {
                server.execute(() -> {
                    for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
                        if (p.getUuid().equals(uploaderId) || !Boolean.TRUE.equals(playerReceivePush.get(p.getUuid()))) continue;
                        TogetherServerNetworking.send((ServerPlayerEntity)p, (Identifier)CLIENT_ASSETS_CHANGED, (PacketByteBuf)PacketByteBufs.create());
                    }
                });
            }
            catch (Exception exception) {
            }
        }, 2000L, TimeUnit.MILLISECONDS);
    }

    private static boolean enqueueAssetSend(MinecraftServer server, ServerPlayerEntity player, AssetSendTask task) {
        AssetSendQueue queue = assetSendQueues.computeIfAbsent(player, key -> new AssetSendQueue());
        if (!queue.pending.offer(task)) {
            assetPendingDropped.incrementAndGet();
            rejectAssetSend(player, task.session, task.request, "queue_full");
            return false;
        }
        assetTasksSent.incrementAndGet();
        startAssetDrain(server, player, queue);
        return true;
    }

    private static void startAssetDrain(MinecraftServer server, ServerPlayerEntity player, AssetSendQueue queue) {
        if (!queue.draining.compareAndSet(false, true)) return;
        Thread drain = new Thread(() -> {
            try {
                AssetSendTask task;
                while (assetSendQueues.get(player) == queue && (task = queue.pending.poll()) != null) {
                    sendTaskInBatches(server, player, task);
                }
            }
            finally {
                queue.draining.set(false);
                if (assetSendQueues.get(player) == queue && !queue.pending.isEmpty()) startAssetDrain(server, player, queue);
            }
        }, "BBSTogether-AssetDrain-" + player.getUuid());
        drain.setDaemon(true);
        drain.start();
    }

    private static boolean assetSendAllowed(ServerPlayerEntity player, AssetSendTask task) {
        AssetManifest manifest = assetManifests.get(player);
        return TogetherWire.active(player, task.session) && manifest != null && manifest.session.equals(task.session)
            && task.entry.equals(manifest.entries.get(task.path))
            && isAdvertisedAsset(task.path);
    }

    private static void sendTaskInBatches(MinecraftServer server, ServerPlayerEntity player, AssetSendTask task) {
        if (!TogetherWire.active(player, task.session)) return;
        int batchBytes = (int) Math.min(8 * 1024 * 1024L, sendBatchBytes());
        long interval = Math.max(0L, sendIntervalMs());
        long size = task.entry.size();
        long start = TransferLog.begin("egress", player.getUuid(), task.path, size);
        long budgetWait = 0L;
        try {
            File root = BBSMod.getAssetsFolder();
            File file = AssetPaths.resolveExistingFile(root, task.path);
            if (file == null || file.length() != size || !assetSendAllowed(player, task)) throw new AssetVersionChanged();
            MessageDigest versionDigest = MessageDigest.getInstance("SHA-256");
            MessageDigest batchDigest = MessageDigest.getInstance("SHA-256");
            List<byte[]> batches = new ArrayList<>();
            // Verify the approved version before the first byte and verify each batch again as it leaves.
            for (long offset = 0; offset < size; offset += batchBytes) {
                if (!assetSendAllowed(player, task)) throw new AssetVersionChanged();
                byte[] bytes = readSlice(file, offset, (int) Math.min(batchBytes, size - offset));
                if (bytes == null) throw new AssetVersionChanged();
                versionDigest.update(bytes);
                batches.add(batchDigest.digest(bytes));
            }
            if (!task.entry.sha256().equals(java.util.HexFormat.of().formatHex(versionDigest.digest()))) throw new AssetVersionChanged();
            AssetEgressBudget.sync();
            long offset = 0L;
            for (byte[] expected : batches) {
                if (!assetSendAllowed(player, task)) throw new AssetVersionChanged();
                int length = (int) Math.min(batchBytes, size - offset);
                long delay = Math.max(0L, AssetEgressBudget.reserve(length));
                budgetWait += delay;
                if (delay >= 1_000_000L) Thread.sleep(delay / 1_000_000L);
                if (!assetSendAllowed(player, task) || !file.equals(AssetPaths.resolveExistingFile(root, task.path))) throw new AssetVersionChanged();
                byte[] bytes = readSlice(file, offset, length);
                if (bytes == null || !MessageDigest.isEqual(expected, batchDigest.digest(bytes))) throw new AssetVersionChanged();
                sendAssetBatch(server, player, task, offset, bytes);
                offset += length;
                if (offset < size && interval > 0L) Thread.sleep(interval);
            }
            if (size == 0L) sendAssetBatch(server, player, task, 0L, new byte[0]);
            TransferLog.complete("egress", player.getUuid(), task.path, size, start, budgetWait);
        }
        catch (Exception e) {
            TransferLog.failed("egress", player.getUuid(), task.path, size, start, budgetWait, e);
            String reason = e instanceof AssetVersionChanged ? "changed" : "send_failed";
            server.execute(() -> rejectAssetSend(player, task.session, task.request, reason));
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
        }
    }

    private static void sendAssetBatch(MinecraftServer server, ServerPlayerEntity player, AssetSendTask task,
                                       long offset, byte[] bytes) throws Exception {
        var sent = new java.util.concurrent.CompletableFuture<Boolean>();
        server.execute(() -> {
            try {
                if (!assetSendAllowed(player, task) || !server.getPlayerManager().getPlayerList().contains(player)) {
                    sent.complete(false);
                    return;
                }
                int index = 0;
                do {
                    int length = Math.min(AssetDownloadEntry.CHUNK_BYTES, bytes.length - index);
                    PacketByteBuf buf = PacketByteBufs.create();
                    buf.writeUuid(task.request);
                    buf.writeLong(offset + index);
                    buf.writeBytes(bytes, index, length);
                    TogetherServerNetworking.send(player, CLIENT_ASSET_FILE, buf);
                    index += length;
                } while (index < bytes.length);
                if (offset + bytes.length == task.entry.size()) {
                    Map<UUID, AssetSendTask> receipts = awaitingAssetReceipts.computeIfAbsent(player, ignored -> new LinkedHashMap<>());
                    if (receipts.size() >= AssetBundle.MAX_FILES) {
                        receipts.remove(receipts.keySet().iterator().next());
                        TransferLog.unconfirmed(1);
                    }
                    receipts.put(task.request, task);
                }
                assetBytesSent.addAndGet(bytes.length);
                sent.complete(true);
            }
            catch (Exception e) {
                sent.completeExceptionally(e);
            }
        });
        if (!sent.get(30, TimeUnit.SECONDS)) throw new AssetVersionChanged();
    }

    private static byte[] readSlice(File file, long offset, int length) {
        try (FileChannel ch = FileChannel.open(file.toPath(), StandardOpenOption.READ);){
            ByteBuffer buffer = ByteBuffer.allocate(length);
            int zeroReads = 0;
            while (buffer.hasRemaining()) {
                int read = ch.read(buffer, offset + (long)buffer.position());
                if (read < 0) {
                    break;
                }
                if (read == 0) {
                    /* Bounded spin guard: a channel that keeps returning 0 would otherwise hang
                     * the drain thread forever. */
                    if (++zeroReads > 3) {
                        return null;
                    }
                    continue;
                }
                zeroReads = 0;
            }
            if (buffer.hasRemaining()) {
                return null;
            }
            return buffer.array();
        }
        catch (Exception e) {
            return null;
        }
    }

    /**
     * Relays one clip's current branch copy to the editors of that branch, which is how a lock
     * the server removed (a dead automatic lock) disappears on the other clients.
     */
    public static void broadcastClipData(MinecraftServer server, String filmId, String branch, int index, BaseType clipData) {
        if (server == null || filmId == null || clipData == null) {
            return;
        }
        FilmSyncMetadata metadata = new FilmSyncMetadata(filmId, branch, List.of("camera", String.valueOf(index)));
        byte[] data = DataStorageUtils.writeToBytes(clipData);
        for (Map.Entry<UUID, String> entry : playerEditingFilm.entrySet()) {
            if (!entry.getValue().equals(filmId)) continue;
            ServerPlayerEntity other = server.getPlayerManager().getPlayer(entry.getKey());
            if (other == null || !TogetherServerNetwork.playerBranch(filmId, other).equals(branch)) continue;
            TogetherServerNetwork.crusherFor(other).sendGuarded(other, CLIENT_FILM_DATA_SYNC, data, metadata::writeToClient);
        }
    }

    public static void scheduleFilmSave(MinecraftServer server, String filmId, String branch) {
        String key = TogetherServerNetwork.branchKey(filmId, branch);
        AtomicBoolean flag = filmSaveDirty.computeIfAbsent(key, k -> new AtomicBoolean(false));
        flag.set(true);
        /* In-place edit paths (replay, undo) never go through setWorking, so the working copy
         * needs to be flagged here or a shutdown could drop a pending edit. */
        FilmBranchStore.markDirty(filmId, branch);
        long now = System.currentTimeMillis();
        long first = filmSaveFirstDirty.computeIfAbsent(key, k -> now);
        long delay = Math.min(FILM_SAVE_DELAY_MS, Math.max(0L, first + FILM_SAVE_MAX_MS - now));
        ScheduledFuture<?> previous = filmSaveTasks.remove(key);
        if (previous != null) {
            previous.cancel(false);
        }
        filmSaveTasks.put(key, FILM_SAVE_SCHEDULER.schedule(() -> {
            try {
                server.execute(() -> TogetherServerNetwork.saveIfDirty(key));
            }
            catch (Exception exception) {
            }
        }, delay, TimeUnit.MILLISECONDS));
    }

    private static void saveIfDirty(String key) {
        filmSaveTasks.remove(key);
        filmSaveFirstDirty.remove(key);
        AtomicBoolean flag = filmSaveDirty.get(key);
        if (flag == null || !flag.compareAndSet(true, false)) {
            return;
        }
        int tab = key.lastIndexOf(9);
        if (tab < 0) {
            return;
        }
        String filmId = key.substring(0, tab);
        String branch = key.substring(tab + 1);
        try {
            FilmBranchStore.save(filmId, branch);
        }
        catch (Exception e) {
            LOGGER.warn("Could not save film {} on branch {}", filmId, branch, e);
        }
    }

    public static void flushPendingFilmSaves(MinecraftServer server) {
        long started = System.currentTimeMillis();
        int debounced = filmSaveDirty.size();
        int dirty = FilmBranchStore.dirtyCount();
        int cached = FilmBranchStore.workingBranchCount();
        for (ScheduledFuture<?> task : filmSaveTasks.values()) {
            task.cancel(false);
        }
        filmSaveTasks.clear();
        filmSaveFirstDirty.clear();
        for (String key : filmSaveDirty.keySet()) {
            TogetherServerNetwork.saveIfDirty(key);
        }
        filmSaveDirty.clear();
        int written = FilmBranchStore.saveAll();
        LOGGER.info("Flushed film saves in {} ms ({} written, {} dirty, {} debounced, {} cached)",
            System.currentTimeMillis() - started, written, dirty, debounced, cached);
    }

    private static void handleSyncPref(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        boolean receive = buf.readBoolean();
        server.execute(() -> playerReceivePush.put(player.getUuid(), receive));
    }

    private static void handleHello(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        if (!buf.isReadable(20)) return;
        if (buf.readInt() != PROTOCOL_VERSION) {
            server.execute(() -> player.sendMessage(Text.literal("Together Link requires matching protocol " + PROTOCOL_VERSION), false));
            return;
        }
        UUID session = buf.readUuid();
        server.execute(() -> {
            if (server.getPlayerManager().getPlayer(player.getUuid()) != player
                || !TogetherServerNetworking.canSend(player, CLIENT_HELLO) || !TogetherWire.start(player, session)) return;

            PacketByteBuf out = PacketByteBufs.create();
            out.writeInt(PROTOCOL_VERSION);
            out.writeUuid(session);
            out.writeInt(TogetherSettings.getAssetSyncMaxMb());
            TogetherServerNetworking.send(player, CLIENT_HELLO, out);

            sendInitialFilmSync(server, player);
            BehaviorLogManager.onPlayerJoin(player);
            sendPermissions(server, player);
            BbsOpManager.syncToPlayer(player);
            AssetLockManager.syncToPlayer(player);
        });
    }

    private static void handleFilmScreen(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        String filmId = buf.readString();
        server.execute(() -> {
            String goneFilm = null;
            if (filmId.isEmpty()) {
                boolean wasLast = playerInFilmScreen.size() == 1 && playerInFilmScreen.containsKey(player.getUuid());
                goneFilm = playerInFilmScreen.remove(player.getUuid());
                if (wasLast) {
                    BBSMod.getActions().resetDamage(PlayerCompat.serverWorld(player));
                }
            } else {
                String branch;
                String key;
                boolean wasFirst = playerInFilmScreen.isEmpty();
                playerInFilmScreen.put(player.getUuid(), filmId);
                if (wasFirst) {
                    BBSMod.getActions().trackDamage(PlayerCompat.serverWorld(player));
                }
                /* The dashboard announces itself with the literal "open" instead of a film id.
                 * Treating that as a film would create an empty film called "open" and push it
                 * to the player, so the branch state is only synced for real film ids. */
                if (!FILM_SCREEN_OPEN.equals(filmId)
                    && !(key = filmId + "\t" + (branch = TogetherServerNetwork.playerBranch(filmId, player))).equals(lastBranchStateSent.get(player.getUuid()))) {
                    TogetherServerNetwork.sendFilmBranchState(server, player, filmId);
                }
            }
            TogetherServerNetwork.broadcastFilmScreens(server);
            TogetherServerNetwork.broadcastPlayerCommitPositions(server, goneFilm != null ? goneFilm : filmId);
        });
    }

    private static void broadcastFilmScreens(MinecraftServer server) {
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeInt(playerInFilmScreen.size());
            for (Map.Entry<UUID, String> entry : playerInFilmScreen.entrySet()) {
                buf.writeUuid(entry.getKey());
                buf.writeString(entry.getValue());
            }
            TogetherServerNetwork.sendChunked((ServerPlayerEntity)p, CLIENT_FILM_SCREENS, buf);
            buf.release();
        }
    }

    public static boolean isPlayerRecording(ServerPlayerEntity player) {
        return recordingPlayers.containsKey(player.getUuid());
    }

    public static void sendToggleRecording(ServerPlayerEntity player, boolean start) {
        if (start && !BbsOpManager.isAllowed(player, BbsOpDomain.FILM)) {
            return;
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeBoolean(start);
        buf.writeInt(-1);
        TogetherServerNetworking.send((ServerPlayerEntity)player, (Identifier)CLIENT_TOGGLE_RECORDING, (PacketByteBuf)buf);
        if (start) {
            recordingPlayers.put(player.getUuid(), Boolean.TRUE);
        } else {
            recordingPlayers.remove(player.getUuid());
        }
    }

    /** Refuse a film write for a player the film's lock does not allow; says why once. */
    private static boolean denyLockedFilm(MinecraftServer server, ServerPlayerEntity player, String filmId) {
        if (AssetLockManager.canEdit(player.getUuid(), AssetLockType.FILM, filmId)) {
            return false;
        }
        AssetLockManager.notifyLocked(server, player, AssetLockType.FILM);
        return true;
    }

    private static void handleRecordingFinished(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        if (!BbsOpManager.isAllowed(player, BbsOpDomain.FILM) || !BbsOpManager.isAllowed(player, BbsOpDomain.RECORD)) {
            return;
        }
        TogetherServerNetwork.crusherFor(player).receive(buf, (bytes, packetByteBuf) -> {
            String filmId = packetByteBuf.readString();
            String sentBranch = packetByteBuf.isReadable() ? packetByteBuf.readString(80) : "";
            int replayIndex = packetByteBuf.readInt();
            UUID session = TogetherWire.session(player);
            UUID playerId = player.getUuid();
            FILM_IO_EXECUTOR.execute(() -> {
                BaseType replayData;
                try {
                    replayData = DataStorageUtils.readFromBytes((byte[])bytes);
                }
                catch (Exception e) {
                    LOGGER.warn("Malformed recording data for player {} and film {}", playerId, filmId, e);
                    return;
                }
                if (replayData == null || !replayData.isMap()) {
                    return;
                }
                server.execute(() -> {
                    ServerPlayerEntity online = server.getPlayerManager().getPlayer(playerId);
                    if (online != player || !TogetherWire.active(player, session)) return;
                    String branch = TogetherServerNetwork.playerBranch(filmId, online);
                    if (!sentBranch.isEmpty() && !sentBranch.equals(branch)) {
                        return;
                    }
                    if (TogetherServerNetwork.denyLockedFilm(server, online, filmId)) {
                        return;
                    }
                    if (CoopSessionManager.onRecordingFinished(server, online, filmId, replayIndex, replayData.asMap())) {
                        return;
                    }
                    ReplayMerge.mergeRecordingFinished(filmId, replayIndex, replayData, server, branch);
                    recordingPlayers.remove(playerId);
                });
            });
        });
    }

    public static void offerSavedFilm(MinecraftServer server, ServerPlayerEntity recipient, String filmId, String branch, MapType filmData) {
        FilmTransferServer.offer(server, recipient, FilmTransferOffer.Purpose.SAVE, filmId, branch, "", null, filmData,
            () -> branch.equals(playerBranch(filmId, recipient)), () -> recordPlayerFilmBaseline(recipient, filmId, branch, filmData));
    }

    public static void broadcastFilmSaved(MinecraftServer server, String filmId, String branch, MapType filmData) {
        boolean defaultBranch = FilmBranchStore.isDefault(filmId, branch);
        for (ServerPlayerEntity recipient : server.getPlayerManager().getPlayerList()) {
            String editing = playerEditingFilm.get(recipient.getUuid());
            String screen = playerInFilmScreen.get(recipient.getUuid());
            if (filmId.equals(editing) || filmId.equals(screen)) {
                if (branch.equals(playerBranch(filmId, recipient))) {
                    offerSavedFilm(server, recipient, filmId, branch, filmData);
                }
            } else if (defaultBranch) {
                TogetherServerNetworking.send(recipient, CLIENT_FILM_LIST_CHANGED, PacketByteBufs.create());
            }
        }
    }

    private static void handleFilmSaveSync(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        if (!BbsOpManager.isAllowed(player, BbsOpDomain.FILM)) {
            return;
        }
        TogetherServerNetwork.crusherFor(player).receive(buf, (bytes, packetByteBuf) -> {
            if (bytes == null) {
                return;
            }
            String filmId;
            String sentBranch;
            boolean commitOnSave;
            try {
                filmId = packetByteBuf.readString();
                sentBranch = packetByteBuf.readString(FilmCommit.MAX_BRANCH * 2);
                commitOnSave = packetByteBuf.readBoolean();
                if (filmId.isEmpty() || packetByteBuf.isReadable()) return;
            } catch (RuntimeException e) {
                LOGGER.warn("Invalid film save header from {}", player.getUuid(), e);
                return;
            }
            UUID playerId = player.getUuid();
            UUID session = TogetherWire.session(player);
            FILM_IO_EXECUTOR.execute(() -> {
                if (!TogetherWire.active(player, session)) return;
                Film incomingFilm = new Film();
                try {
                    BaseType incoming = DataStorageUtils.readFromBytes(bytes);
                    if (incoming == null || !incoming.isMap()) return;
                    incomingFilm.fromData(incoming);
                } catch (RuntimeException e) {
                    LOGGER.warn("Invalid save for film {} from {}", filmId, playerId, e);
                    return;
                }
                MapType incomingData = incomingFilm.toData().asMap();
                /* Parse on the I/O worker but merge/save on the server thread, in the same
                 * queue as deltas, so a save never merges against a working copy that an
                 * already dispatched edit is about to change. */
                server.execute(() -> {
                    ServerPlayerEntity online = server.getPlayerManager().getPlayer(playerId);
                    if (online != player || !TogetherWire.active(player, session)) return;
                    String branch = playerBranch(filmId, playerId);
                    if (!FilmWriteGuard.canWrite(player, filmId, branch)) return;
                    if (!sentBranch.isEmpty() && !sentBranch.equals(branch)) {
                        LOGGER.warn("[BBSTogether] Drop save from stale branch player=" + playerId + " film=" + filmId + " sent=" + sentBranch + " current=" + branch);
                        return;
                    }
                    String key = TogetherServerNetwork.branchKey(filmId, branch);
                    MapType cached = lastSavedFilmSnapshots.get(key);
                    MapType storedData = FilmBranchStore.workingData(filmId, branch);
                    if (storedData == null) return;
                    MapType before = cached != null ? cached : storedData;
                    if (!ClipLockGuard.canWrite(player, filmId, branch, incomingData)) return;
                    MapType merged = mergeAndSaveFilm(player, filmId, branch, incomingData);
                    if (merged == null) return;
                    lastSavedFilmSnapshots.put(key, merged);
                    List<String> clips = collectChangedClips(before, merged);
                    Film currentFilm = FilmBranchStore.working(filmId, branch);
                    int replayCount = currentFilm == null ? 0 : currentFilm.replays.getList().size();
                    if (replayCount == 0 && !incomingFilm.replays.getList().isEmpty()) {
                        LOGGER.warn("Saved film {} on {} without its incoming replays from {}", filmId, branch, playerId);
                    }
                    if (TogetherServerNetwork.denyLockedFilm(server, online, filmId)) {
                        return;
                    }
                    playerEditingFilm.put(playerId, filmId);
                    AtomicBoolean pending = filmSaveDirty.get(key);
                    if (pending != null) {
                        pending.set(false);
                    }
                    ScheduledFuture<?> pendingTask = filmSaveTasks.remove(key);
                    if (pendingTask != null) {
                        pendingTask.cancel(false);
                    }
                    filmSaveFirstDirty.remove(key);
                    if (!BaseType.equals(before, merged)) {
                        BehaviorLogManager.record(online, BehaviorType.EDIT.id, 1, filmId, clips, Map.of("replays", String.valueOf(replayCount), "branch", branch));
                    }
                    broadcastFilmSaved(server, filmId, branch, merged);
                    TogetherServerNetwork.broadcastFilmSelections(server);
                    TogetherServerNetwork.broadcastReplaySelections(server, filmId);
                    if (commitOnSave) {
                        commitAfterSave(server, online, filmId, branch, merged);
                    }
                });
            });
        });
    }

    /** Record what was just saved as a commit on the player's current branch. */
    private static void commitAfterSave(MinecraftServer server, ServerPlayerEntity player, String filmId, String branch, MapType merged) {
        FilmCommit commit = FilmCommitStore.commit(filmId, merged, player.getUuid().toString(), PlayerCompat.name(player.getGameProfile()), System.currentTimeMillis(), "", branch);
        if (commit == null) {
            return;
        }
        TogetherServerNetwork.broadcastCommitAdded(server, filmId, commit);
        TogetherServerNetwork.broadcastPlayerCommitPositions(server, filmId);
    }

    private static void handleCommitIndex(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        server.execute(() -> TogetherServerNetwork.crusherFor(player).sendGuarded((PlayerEntity)player, CLIENT_COMMIT_INDEX, (BaseType)FilmCommitStore.index(), outBuf -> {}));
    }

    private static void handleCommitsQuery(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        String filmId = buf.readString();
        server.execute(() -> {
            MapType graph = FilmCommitStore.list(filmId);
            if (graph == null) {
                graph = new MapType();
                graph.putString("film", filmId);
                graph.putString("head", "");
                graph.put("commits", (BaseType)new ListType());
                graph.put("branches", (BaseType)new MapType());
            }
            TogetherServerNetwork.sendCommits(player, graph, filmId, TogetherServerNetwork.playerBranch(filmId, player));
            TogetherServerNetwork.sendCommitSelectionsTo(player, filmId);
            TogetherServerNetwork.sendPlayerCommitPositionsTo(server, player, filmId);
        });
    }

    private static void handleCommitDiff(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        String filmId = buf.readString();
        String commitId = buf.readString();
        server.execute(() -> {
            MapType diff = FilmCommitStore.diff(filmId, commitId);
            if (diff == null) {
                return;
            }
            FilmTransferServer.offer(server, player, FilmTransferOffer.Purpose.COMMIT_DIFF, filmId,
                playerBranch(filmId, player), commitId, null, diff, () -> true, () -> {});
        });
    }

    private static void handleCommitHead(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        String filmId = buf.readString();
        server.execute(() -> {
            MapType data;
            FilmCommitStore.Store store = FilmCommitStore.get(filmId);
            String branch = TogetherServerNetwork.playerBranch(filmId, player);
            String head = store == null ? "" : store.branchHead(branch);
            String headValue = head == null ? "" : head;
            data = store == null || headValue.isEmpty() ? new MapType() : FilmCommitStore.snapshot(store, headValue);
            if (data == null) {
                data = new MapType();
            }
            FilmTransferServer.offer(server, player, FilmTransferOffer.Purpose.COMMIT_HEAD, filmId, branch,
                headValue, null, data, () -> branch.equals(playerBranch(filmId, player)), () -> {});
        });
    }

    private static void handleCommitSelection(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        String filmId = buf.readString(512);
        String commitId = buf.readString(64);
        server.execute(() -> {
            UUID uuid = player.getUuid();
            if (commitId.isEmpty() || filmId.isEmpty()) {
                CommitSelection previous = playerCommitSelections.remove(uuid);
                if (previous != null) {
                    TogetherServerNetwork.broadcastCommitSelections(server, previous.filmId);
                }
                return;
            }
            if (FilmCommitStore.branchOfCommit(filmId, commitId) == null) {
                CommitSelection gone = playerCommitSelections.remove(uuid);
                if (gone != null) {
                    TogetherServerNetwork.broadcastCommitSelections(server, gone.filmId);
                }
                return;
            }
            CommitSelection previous = playerCommitSelections.put(uuid, new CommitSelection(filmId, commitId));
            if (previous != null && !previous.filmId.equals(filmId)) {
                TogetherServerNetwork.broadcastCommitSelections(server, previous.filmId);
            }
            TogetherServerNetwork.broadcastCommitSelections(server, filmId);
        });
    }

    private static void broadcastCommitSelections(MinecraftServer server, String filmId) {
        if (filmId == null || filmId.isEmpty()) {
            return;
        }
        for (ServerPlayerEntity recipient : server.getPlayerManager().getPlayerList()) {
            TogetherServerNetwork.sendCommitSelectionsTo(recipient, filmId);
        }
    }

    private static void sendCommitSelectionsTo(ServerPlayerEntity recipient, String filmId) {
        ArrayList<Map.Entry<UUID, CommitSelection>> entries = new ArrayList<Map.Entry<UUID, CommitSelection>>();
        for (Map.Entry<UUID, CommitSelection> entry : playerCommitSelections.entrySet()) {
            if (!filmId.equals(entry.getValue().filmId)) continue;
            entries.add(entry);
        }
        PacketByteBuf outBuf = PacketByteBufs.create();
        outBuf.writeString(filmId);
        outBuf.writeInt(entries.size());
        for (Map.Entry entry : entries) {
            outBuf.writeUuid((UUID)entry.getKey());
            outBuf.writeString(((CommitSelection)entry.getValue()).commitId);
        }
        TogetherServerNetwork.sendChunked((ServerPlayerEntity)recipient, CLIENT_COMMIT_SELECTIONS, outBuf);
        outBuf.release();
    }

    private static void sendAllCommitSelections(MinecraftServer server, ServerPlayerEntity player) {
        HashSet<String> films = new HashSet<String>();
        for (CommitSelection selection : playerCommitSelections.values()) {
            films.add(selection.filmId);
        }
        for (String filmId : films) {
            TogetherServerNetwork.sendCommitSelectionsTo(player, filmId);
        }
    }

    private static void broadcastPlayerCommitPositions(MinecraftServer server, String filmId) {
        if (filmId == null || filmId.isEmpty()) {
            return;
        }
        for (ServerPlayerEntity recipient : server.getPlayerManager().getPlayerList()) {
            TogetherServerNetwork.sendPlayerCommitPositionsTo(server, recipient, filmId);
        }
    }

    private static void sendPlayerCommitPositionsTo(MinecraftServer server, ServerPlayerEntity recipient, String filmId) {
        LinkedHashMap<UUID, String> positions = new LinkedHashMap<UUID, String>();
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            String branch;
            String head;
            UUID uuid = p.getUuid();
            if (!filmId.equals(playerEditingFilm.get(uuid)) && !filmId.equals(playerInFilmScreen.get(uuid)) || (head = FilmCommitStore.branchHead(filmId, branch = TogetherServerNetwork.playerBranch(filmId, p))) == null || head.isEmpty()) continue;
            positions.put(uuid, head);
        }
        PacketByteBuf outBuf = PacketByteBufs.create();
        outBuf.writeString(filmId);
        outBuf.writeInt(positions.size());
        for (Map.Entry entry : positions.entrySet()) {
            outBuf.writeUuid((UUID)entry.getKey());
            outBuf.writeString((String)entry.getValue());
        }
        TogetherServerNetwork.sendChunked((ServerPlayerEntity)recipient, CLIENT_PLAYER_COMMIT_POSITIONS, outBuf);
        outBuf.release();
    }

    private static void sendAllPlayerCommitPositions(MinecraftServer server, ServerPlayerEntity recipient) {
        HashSet<String> films = new HashSet<String>();
        films.addAll(playerEditingFilm.values());
        films.addAll(playerInFilmScreen.values());
        for (String filmId : films) {
            TogetherServerNetwork.sendPlayerCommitPositionsTo(server, recipient, filmId);
        }
    }

    private static void handleCommitRename(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        if (!BbsOpManager.isAllowed(player, BbsOpDomain.FILM)) {
            return;
        }
        String filmId = buf.readString();
        String commitId = buf.readString();
        String message = buf.readString(1024);
        server.execute(() -> {
            if (TogetherServerNetwork.denyLockedFilm(server, player, filmId)) {
                return;
            }
            String author = FilmCommitStore.authorOf(filmId, commitId);
            if (author == null) {
                return;
            }
            if (!author.equals(player.getUuid().toString()) && !BbsOpManager.canManage(player)) {
                return;
            }
            if (!FilmCommitStore.rename(filmId, commitId, message)) {
                return;
            }
            TogetherServerNetwork.broadcastCommitRenamed(server, filmId, commitId, message.trim());
        });
    }

    private static void handleCommitColor(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        if (!BbsOpManager.isAllowed(player, BbsOpDomain.FILM)) {
            return;
        }
        String filmId = buf.readString(512);
        String commitId = buf.readString(64);
        int color = Colors.opaque((int)buf.readInt());
        server.execute(() -> {
            if (TogetherServerNetwork.denyLockedFilm(server, player, filmId)) {
                return;
            }
            if (!FilmCommitStore.setColor(filmId, commitId, color)) {
                return;
            }
            TogetherServerNetwork.broadcastCommitColor(server, filmId, commitId, color);
        });
    }

    private static void handleCommitRevert(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        if (!BbsOpManager.isAllowed(player, BbsOpDomain.FILM)) {
            return;
        }
        String filmId = buf.readString();
        String commitId = buf.readString();
        byte mode = buf.readByte();
        server.execute(() -> {
            if (mode < 0 || mode > 3) {
                return;
            }
            String targetBranch = FilmCommitStore.branchOfCommit(filmId, commitId);
            if (targetBranch == null || targetBranch.isEmpty()) {
                return;
            }
            /* A commit from another branch is not part of this checkout; refusing here keeps a
             * stale/hand-crafted packet from moving the wrong branch. */
            if (!targetBranch.equals(TogetherServerNetwork.playerBranch(filmId, player))) {
                return;
            }
            if (CoopSessionManager.isFilmLockedForEditing(filmId, targetBranch)) {
                return;
            }
            if (TogetherServerNetwork.denyLockedFilm(server, player, filmId)) {
                return;
            }
            MapType snapshot = FilmCommitStore.rollback(filmId, commitId, mode);
            if (snapshot == null) {
                return;
            }
            Film film = new Film();
            film.fromData((BaseType)snapshot);
            MapType reverted = (MapType)film.toData();
            playerEditingFilm.put(player.getUuid(), filmId);
            TogetherServerNetwork.saveBranchNow(filmId, targetBranch, reverted);
            lastSavedFilmSnapshots.put(TogetherServerNetwork.branchKey(filmId, targetBranch), reverted);
            BehaviorLogManager.record(player, BehaviorType.EDIT.id, 1, filmId, new ArrayList<String>(), Map.of("commit", commitId, "rollback", String.valueOf(mode), "branch", targetBranch));
            TogetherServerNetwork.broadcastCommits(server, filmId, FilmCommitStore.list(filmId));
            TogetherServerNetwork.broadcastFilmSaved(server, filmId, targetBranch, reverted);
            TogetherServerNetwork.broadcastFilmSelections(server);
            TogetherServerNetwork.broadcastReplaySelections(server, filmId);
            TogetherServerNetwork.broadcastPlayerCommitPositions(server, filmId);
        });
    }

    /** Squash the current branch from its head down to the picked commit. */
    private static void handleCommitSquash(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        if (!BbsOpManager.isAllowed(player, BbsOpDomain.FILM)) {
            return;
        }
        String filmId = buf.readString();
        String commitId = buf.readString();
        server.execute(() -> {
            String targetBranch = FilmCommitStore.branchOfCommit(filmId, commitId);
            if (targetBranch == null || targetBranch.isEmpty()) {
                return;
            }
            if (!targetBranch.equals(TogetherServerNetwork.playerBranch(filmId, player))) {
                return;
            }
            if (CoopSessionManager.isFilmLockedForEditing(filmId, targetBranch)) {
                return;
            }
            if (TogetherServerNetwork.denyLockedFilm(server, player, filmId)) {
                return;
            }
            FilmCommit squashed = FilmCommitStore.squash(filmId, commitId, player.getUuid().toString(), PlayerCompat.name(player.getGameProfile()), null);
            if (squashed == null) {
                player.sendMessage(Text.translatable("bbs_together.commit.squash.failed").formatted(Formatting.YELLOW), false);
                return;
            }
            playerEditingFilm.put(player.getUuid(), filmId);
            BehaviorLogManager.record(player, BehaviorType.EDIT.id, 1, filmId, new ArrayList<String>(), Map.of("commit", squashed.id, "squashed", commitId, "branch", targetBranch));
            TogetherServerNetwork.broadcastCommits(server, filmId, FilmCommitStore.list(filmId));
            TogetherServerNetwork.broadcastPlayerCommitPositions(server, filmId);
        });
    }

    private static void handleCommitCreate(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        if (!BbsOpManager.isAllowed(player, BbsOpDomain.FILM)) {
            return;
        }
        TogetherServerNetwork.crusherFor(player).receive(buf, (bytes, packetByteBuf) -> {
            String filmId = packetByteBuf.readString();
            String message = packetByteBuf.readString(240);
            String sentBranch = packetByteBuf.isReadable() ? packetByteBuf.readString(80) : "";
            UUID playerId = player.getUuid();
            boolean canManage = BbsOpManager.canManage(player);
            ASSET_IO_EXECUTOR.execute(() -> {
                MapType payload;
                try {
                    payload = TogetherServerNetwork.readFilmPayload(bytes);
                }
                catch (Exception e) {
                    LOGGER.warn("Malformed commit payload for player {} and film {}", playerId, filmId, e);
                    return;
                }
                server.execute(() -> {
                    ServerPlayerEntity online = server.getPlayerManager().getPlayer(playerId);
                    if (online == null) {
                        return;
                    }
                    if (deletedFilmIds.contains(filmId)) {
                        TogetherServerNetwork.rejectCommit(online, 1);
                        return;
                    }
                    String branch = TogetherServerNetwork.playerBranch(filmId, online);
                    if (!sentBranch.isEmpty() && !sentBranch.equals(branch)) {
                        return;
                    }
                    if (CoopSessionManager.isFilmLockedForEditing(filmId, branch)) {
                        return;
                    }
                    if (TogetherServerNetwork.denyLockedFilm(server, online, filmId)) {
                        return;
                    }
                    MapType data = payload != null ? payload : FilmBranchStore.workingData(filmId, branch);
                    if (data == null) {
                        TogetherServerNetwork.rejectCommit(online, 1);
                        return;
                    }
                    FilmCommit commit = FilmCommitStore.commit(filmId, data, playerId.toString(), PlayerCompat.name(online.getGameProfile()), System.currentTimeMillis(), message, branch);
                    if (commit == null) {
                        TogetherServerNetwork.rejectCommit(online, 0);
                        return;
                    }
                    TogetherServerNetwork.saveBranchNow(filmId, branch, data);
                    lastSavedFilmSnapshots.put(TogetherServerNetwork.branchKey(filmId, branch), data);
                    BehaviorLogManager.record(online, BehaviorType.EDIT.id, 1, filmId, new ArrayList<String>(), Map.of("commit", commit.id, "branch", branch));
                    TogetherServerNetwork.broadcastCommitAdded(server, filmId, commit);
                    TogetherServerNetwork.broadcastPlayerCommitPositions(server, filmId);
                });
            });
        });
    }

    public static MapType readFilmPayload(byte[] bytes) {
        if (bytes == null) {
            return null;
        }
        BaseType data = DataStorageUtils.readFromBytes((byte[])bytes);
        return data != null && data.isMap() ? data.asMap() : null;
    }

    private static void branchCheckoutMessage(ServerPlayerEntity player, String branch, String reasonKey, boolean success, Object... reasonArgs) {
        Text message = success
            ? Text.translatable("bbs_together.branch.checkout.ok", Text.literal(branch).formatted(Formatting.WHITE)).formatted(Formatting.GREEN)
            : Text.translatable("bbs_together.branch.checkout.failed", Text.literal(branch).formatted(Formatting.WHITE), Text.translatable(reasonKey, reasonArgs)).formatted(Formatting.YELLOW);
        player.sendMessage(message, success);
        LOGGER.warn("[BBSTogether] Branch checkout " + (success ? "ok" : "failed") + " player=" + PlayerCompat.name(player.getGameProfile()) + " film=" + playerEditingFilm.get(player.getUuid()) + " branch=" + branch + (String)(success ? "" : " reason=" + reasonKey));
    }

    private static void handleBranchCreate(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        if (!BbsOpManager.isAllowed(player, BbsOpDomain.FILM)) {
            return;
        }
        String filmId = buf.readString();
        String name = buf.readString(80);
        String commitId = buf.readString();
        server.execute(() -> {
            if (deletedFilmIds.contains(filmId)) {
                return;
            }
            if (TogetherServerNetwork.denyLockedFilm(server, player, filmId)) {
                return;
            }
            if (!FilmCommitStore.createBranch(filmId, name, commitId)) {
                return;
            }
            TogetherServerNetwork.broadcastCommits(server, filmId, FilmCommitStore.list(filmId));
        });
    }

    private static void handleBranchCheckout(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        UUID session = TogetherWire.session(player);
        String filmId = buf.readString();
        String branch = buf.readString(80);
        UUID request = buf.readUuid();
        server.execute(() -> {
            if (!TogetherWire.active(player, session)) return;
            if (!BbsOpManager.isAllowed(player, BbsOpDomain.FILM)) {
                FilmTransferServer.cancel(player, request, true);
                return;
            }
            LOGGER.warn("[BBSTogether] Branch checkout request player=" + PlayerCompat.name(player.getGameProfile()) + " film=" + filmId + " branch=" + branch);
            if (CoopSessionManager.isPlayerInSession(player.getUuid())) {
                TogetherServerNetwork.branchCheckoutMessage(player, branch, "bbs_together.branch.reason.coop", false);
                FilmTransferServer.cancel(player, request, true);
                return;
            }
            FilmCommitStore.Store store = FilmCommitStore.get(filmId);
            if (store == null || !store.branches.containsKey(branch) && !branch.equals(FilmBranchStore.defaultBranch(filmId))) {
                TogetherServerNetwork.branchCheckoutMessage(player, branch, "bbs_together.branch.reason.missing", false);
                FilmTransferServer.cancel(player, request, true);
                return;
            }
            if (CoopSessionManager.isFilmLockedForEditing(filmId, branch)) {
                TogetherServerNetwork.branchCheckoutMessage(player, branch, "bbs_together.branch.reason.busy", false);
                FilmTransferServer.cancel(player, request, true);
                return;
            }
            if (TogetherServerNetwork.denyLockedFilm(server, player, filmId)) {
                TogetherServerNetwork.branchCheckoutMessage(player, branch, "bbs_together.branch.reason.locked", false);
                FilmTransferServer.cancel(player, request, true);
                return;
            }
            String previous = playerBranch(filmId, player);
            MapType data = FilmBranchStore.workingData(filmId, branch);
            FilmTransferServer.offer(server, player, FilmTransferOffer.Purpose.CHECKOUT, filmId, branch,
                java.util.Objects.toString(store.branchHead(branch), ""), request, data,
                () -> BbsOpManager.isAllowed(player, BbsOpDomain.FILM)
                    && previous.equals(playerBranch(filmId, player))
                    && !CoopSessionManager.isPlayerInSession(player.getUuid())
                    && !CoopSessionManager.isFilmLockedForEditing(filmId, branch)
                    && !denyLockedFilm(server, player, filmId),
                () -> applyBranchCheckout(player, filmId, branch),
                () -> finishBranchCheckout(server, player, filmId, branch));
        });
    }

    private static boolean applyBranchCheckout(ServerPlayerEntity player, String filmId, String branch) {
        if (!FilmBranchStore.setBranch(filmId, player.getUuid(), branch)) {
            branchCheckoutMessage(player, branch, "bbs_together.branch.reason.save_failed", false);
            return false;
        }
        String actual = FilmBranchStore.branchOf(filmId, player.getUuid());
        if (!branch.equals(actual)) {
            branchCheckoutMessage(player, branch, "bbs_together.branch.reason.not_applied", false, actual);
            return false;
        }
        return true;
    }

    private static void finishBranchCheckout(MinecraftServer server, ServerPlayerEntity player, String filmId, String branch) {
        playerEditingFilm.put(player.getUuid(), filmId);
        ClipLockGuard.forgetPlayer(server, player.getUuid());
        branchCheckoutMessage(player, branch, "", true);
        synchronized (playerReplaySelections) {
            playerReplaySelections.remove(player.getUuid());
        }
        playerFormLocks.remove(player.getUuid());
        playerCursors.remove(player.getUuid());
        BehaviorLogManager.record(player, BehaviorType.EDIT.id, 1, filmId, new ArrayList<String>(), Map.of("branch", branch));
        markBranchStateDelivered(player, filmId, branch);
        sendFilmBranchMeta(server, player, filmId, branch);
        broadcastFilmSelections(server);
        broadcastReplaySelections(server, filmId);
        broadcastReplayFormLocks(server, filmId);
        together_broadcastCursorSnapshot(server, filmId);
        broadcastPlayerCommitPositions(server, filmId);
    }

    public static boolean prepareCoopBranchSwitch(MinecraftServer server, ServerPlayerEntity player, String filmId, String targetBranch, MapType incomingData, String sentBranch) {
        if (filmId == null || filmId.isEmpty() || targetBranch == null || targetBranch.isEmpty()) {
            return false;
        }
        String current = TogetherServerNetwork.playerBranch(filmId, player);
        if (incomingData != null && sentBranch != null && !sentBranch.isEmpty() && !sentBranch.equals(current)) {
            LOGGER.warn("[BBSTogether] Ignore coop accept film from stale branch player=" + PlayerCompat.name(player.getGameProfile()) + " film=" + filmId + " sent=" + sentBranch + " current=" + current);
            incomingData = null;
        }
        if (targetBranch.equals(current)) {
            return true;
        }
        if (CoopSessionManager.isFilmLockedForEditing(filmId, current)) {
            LOGGER.warn("[BBSTogether] Coop branch switch refused (locked) player=" + PlayerCompat.name(player.getGameProfile()) + " film=" + filmId + " branch=" + current);
            return false;
        }
        MapType data = incomingData != null ? incomingData : FilmBranchStore.workingData(filmId, current);
        if (data == null) {
            LOGGER.warn("[BBSTogether] Coop branch switch refused (no working data) player=" + PlayerCompat.name(player.getGameProfile()) + " film=" + filmId + " branch=" + current);
            return false;
        }
        FilmCommit commit = FilmCommitStore.commit(filmId, data, player.getUuid().toString(), PlayerCompat.name(player.getGameProfile()), System.currentTimeMillis(), FilmCommit.autoCoop(targetBranch), current);
        if (commit != null || incomingData != null) {
            TogetherServerNetwork.saveBranchNow(filmId, current, data);
            lastSavedFilmSnapshots.put(TogetherServerNetwork.branchKey(filmId, current), data);
        }
        if (commit != null) {
            TogetherServerNetwork.broadcastCommitAdded(server, filmId, commit);
            BehaviorLogManager.record(player, BehaviorType.EDIT.id, 1, filmId, new ArrayList<String>(), Map.of("commit", commit.id, "branch", current, "coop", "accept"));
        }
        if (!FilmBranchStore.setBranch(filmId, player.getUuid(), targetBranch) || !targetBranch.equals(FilmBranchStore.branchOf(filmId, player.getUuid()))) {
            LOGGER.warn("[BBSTogether] Coop branch switch failed player=" + PlayerCompat.name(player.getGameProfile()) + " film=" + filmId + " from=" + current + " to=" + targetBranch);
            return false;
        }
        playerEditingFilm.put(player.getUuid(), filmId);
        synchronized (playerReplaySelections) {
            playerReplaySelections.remove(player.getUuid());
        }
        playerFormLocks.remove(player.getUuid());
        playerCursors.remove(player.getUuid());
        sendFilmBranchMeta(server, player, filmId, targetBranch);
        TogetherServerNetwork.broadcastFilmSelections(server);
        TogetherServerNetwork.broadcastReplaySelections(server, filmId);
        TogetherServerNetwork.broadcastReplayFormLocks(server, filmId);
        TogetherServerNetwork.together_broadcastCursorSnapshot(server, filmId);
        TogetherServerNetwork.broadcastPlayerCommitPositions(server, filmId);
        player.sendMessage(Text.translatable("bbs_together.branch.coop.switched", Text.literal(current).formatted(Formatting.WHITE), Text.literal(targetBranch).formatted(Formatting.WHITE)).formatted(Formatting.GREEN), false);
        LOGGER.warn("[BBSTogether] Coop branch switch player=" + PlayerCompat.name(player.getGameProfile()) + " film=" + filmId + " from=" + current + " to=" + targetBranch + (String)(commit == null ? " (nothing to commit)" : " commit=" + commit.id));
        return true;
    }

    private static void broadcastCommits(MinecraftServer server, String filmId, MapType graph) {
        for (ServerPlayerEntity recipient : server.getPlayerManager().getPlayerList()) {
            TogetherServerNetwork.sendCommits(recipient, graph, filmId, TogetherServerNetwork.playerBranch(filmId, recipient));
        }
    }

    private static void sendCommits(ServerPlayerEntity recipient, MapType graph, String filmId, String branch) {
        if (graph == null) {
            graph = new MapType();
            graph.putString("film", filmId);
            graph.putString("head", "");
            graph.putString("current", branch == null ? "" : branch);
            graph.put("commits", (BaseType)new ListType());
            graph.put("branches", (BaseType)new MapType());
        }
        MapType perPlayer = new MapType();
        perPlayer.combine(graph);
        perPlayer.putString("current", branch == null ? "" : branch);
        String branchHead = FilmCommitStore.branchHead(filmId, branch);
        perPlayer.putString("head", branchHead == null ? "" : branchHead);
        TogetherServerNetwork.crusherFor(recipient).sendGuarded((PlayerEntity)recipient, CLIENT_COMMITS, (BaseType)perPlayer, outBuf -> {
            outBuf.writeString(filmId);
            outBuf.writeString(branch == null ? "" : branch);
        });
    }

    private static void broadcastCommitAdded(MinecraftServer server, String filmId, FilmCommit commit) {
        for (ServerPlayerEntity recipient : server.getPlayerManager().getPlayerList()) {
            TogetherServerNetwork.crusherFor(recipient).sendGuarded((PlayerEntity)recipient, CLIENT_COMMIT_ADDED, (BaseType)commit.toData(), outBuf -> outBuf.writeString(filmId));
        }
    }

    private static void broadcastCommitRenamed(MinecraftServer server, String filmId, String commitId, String message) {
        for (ServerPlayerEntity recipient : server.getPlayerManager().getPlayerList()) {
            PacketByteBuf outBuf = PacketByteBufs.create();
            outBuf.writeString(filmId);
            outBuf.writeString(commitId);
            outBuf.writeString(message);
            TogetherServerNetworking.send((ServerPlayerEntity)recipient, (Identifier)CLIENT_COMMIT_RENAMED, (PacketByteBuf)outBuf);
        }
    }

    private static void broadcastCommitColor(MinecraftServer server, String filmId, String commitId, int color) {
        for (ServerPlayerEntity recipient : server.getPlayerManager().getPlayerList()) {
            PacketByteBuf outBuf = PacketByteBufs.create();
            outBuf.writeString(filmId);
            outBuf.writeString(commitId);
            outBuf.writeInt(color);
            TogetherServerNetworking.send((ServerPlayerEntity)recipient, (Identifier)CLIENT_COMMIT_COLOR, (PacketByteBuf)outBuf);
        }
    }

    private static void rejectCommit(ServerPlayerEntity player, int reason) {
        PacketByteBuf outBuf = PacketByteBufs.create();
        outBuf.writeByte(reason);
        TogetherServerNetworking.send((ServerPlayerEntity)player, (Identifier)CLIENT_COMMIT_REJECTED, (PacketByteBuf)outBuf);
    }

    private static ArrayList<String> collectChangedClips(MapType before, MapType merged) {
        int i;
        ArrayList<String> changed = new ArrayList<String>();
        ListType oldClips = before.getList("camera");
        ListType newClips = merged.getList("camera");
        int shared = Math.min(oldClips.size(), newClips.size());
        for (i = 0; i < shared; ++i) {
            if (BaseType.equals((BaseType)oldClips.getMap(i), (BaseType)newClips.getMap(i))) continue;
            changed.add(TogetherServerNetwork.clipLabel(newClips.getMap(i), i));
        }
        for (i = shared; i < newClips.size(); ++i) {
            changed.add(TogetherServerNetwork.clipLabel(newClips.getMap(i), i));
        }
        for (i = shared; i < oldClips.size(); ++i) {
            changed.add(TogetherServerNetwork.clipLabel(oldClips.getMap(i), i));
        }
        return changed;
    }

    private static String clipLabel(MapType clip, int index) {
        String title = clip.getString("title");
        return title == null || title.isEmpty() ? "#" + index : title;
    }

    private static String assetSubject(String path) {
        String id = ModelPathUtils.extractModelId(path);
        if (ModelPathUtils.isSkinPath(path)) return "skins";
        return id == null ? BbsOpDomain.assetDomain(path).id : id;
    }

    private static void recordUploadBehavior(ServerPlayerEntity player, String relativePath, long bytes) {
        queueUploadBehavior(player, assetSubject(relativePath), bytes);
    }

    private static void queueUploadBehavior(ServerPlayerEntity player, String modelId, long bytes) {
        synchronized (pendingUploadAggregates) {
            Map<String, PendingUpload> byModel = pendingUploadAggregates.computeIfAbsent(player.getUuid(), k -> new HashMap<>());
            PendingUpload pending = byModel.computeIfAbsent(modelId, k -> new PendingUpload());
            ++pending.files;
            pending.bytes += bytes;
            pending.lastTime = System.currentTimeMillis();
        }
    }

    private static void flushUploadAggregates(ServerPlayerEntity player, boolean forceAll) {
        UUID id = player.getUuid();
        long now = System.currentTimeMillis();
        ArrayList<String> flushedModels = new ArrayList<String>();
        ArrayList<PendingUpload> flushedData = new ArrayList<PendingUpload>();
        synchronized (pendingUploadAggregates) {
            Map<String, PendingUpload> models = pendingUploadAggregates.get(id);
            if (models == null) {
                return;
            }
            for (Map.Entry<String, PendingUpload> entry : models.entrySet()) {
                if (!forceAll && now - entry.getValue().lastTime < UPLOAD_AGGREGATE_WINDOW_MS) continue;
                flushedModels.add(entry.getKey());
                flushedData.add(entry.getValue());
            }
            for (String modelId : flushedModels) {
                models.remove(modelId);
            }
            if (models.isEmpty()) {
                pendingUploadAggregates.remove(id);
            }
        }
        for (int i = 0; i < flushedModels.size(); ++i) {
            try {
                PendingUpload pending = flushedData.get(i);
                HashMap<String, String> extra = new HashMap<String, String>();
                extra.put("bytes", String.valueOf(pending.bytes));
                extra.put("files", String.valueOf(pending.files));
                BehaviorLogManager.record(player, BehaviorType.UPLOAD.id, 4, "", Collections.singletonList(flushedModels.get(i)), extra);
            }
            catch (Exception e) {
                LOGGER.warn("Could not record model upload", e);
            }
        }
    }

    private static void sweepUploadAggregates(MinecraftServer server) {
        if (pendingUploadAggregates.isEmpty()) {
            return;
        }
        for (UUID id : new ArrayList<UUID>(pendingUploadAggregates.keySet())) {
            ServerPlayerEntity player = server.getPlayerManager().getPlayer(id);
            if (player != null) {
                TogetherServerNetwork.flushUploadAggregates(player, false);
                continue;
            }
            pendingUploadAggregates.remove(id);
        }
    }

    private static void handleBehaviorReport(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        if (BbsOpManager.get(player.getUuid()) < 1) {
            return;
        }

        long now = System.currentTimeMillis();
        Long previous = behaviorReportAt.put(player.getUuid(), now);

        if (previous != null && now - previous < 250L) {
            return;
        }

        int subType = buf.readInt();
        String target = buf.readString();

        /* This channel is only used for a model-editor save. Anything else would be a
         * forged log entry, and unbounded strings would let a level-1 client bloat the
         * persisted log. */
        if (subType != BehaviorType.SUB_EDIT_MODEL || target.isEmpty() || target.length() > 256) {
            return;
        }

        int itemCount = buf.readInt();
        ArrayList<String> items = new ArrayList<String>();
        for (int i = 0; i < Math.min(itemCount, 64); ++i) {
            String item = buf.readString();

            if (item.length() > 512) {
                return;
            }

            items.add(item);
        }
        ArrayList<String> finalItems = items;
        server.execute(() -> {
            try {
                java.util.Map<String, String> extra = new java.util.HashMap<>();
                extra.put("source", "client");
                BehaviorLogManager.record(player, BehaviorType.EDIT.id, subType, target, finalItems, extra);
            }
            catch (Exception e) {
                LOGGER.warn("Could not record client activity", e);
            }
        });
    }

    private static void handleBehaviorQuery(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        long afterId = buf.readLong();
        long clientVersion = buf.readLong();
        server.execute(() -> {
            try {
                boolean isOp = BehaviorLogManager.isOperator(server, player);
                MapType snapshot = BehaviorLogManager.query(server, player.getUuid(), afterId, clientVersion, isOp);
                TogetherServerNetwork.crusherFor(player).sendGuarded((PlayerEntity)player, CLIENT_BEHAVIOR_LIST, (BaseType)snapshot, null);
            }
            catch (Exception e) {
                LOGGER.warn("Could not send activity log", e);
            }
        });
    }

    private static void handleSetOperator(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        UUID targetId = buf.readUuid();
        boolean op = buf.readBoolean();
        server.execute(() -> {
            try {
                if (!BehaviorLogManager.isOperator(server, player)) {
                    LOGGER.warn("[BBSTogether] " + PlayerCompat.name(player.getGameProfile()) + " tried to " + (op ? "op" : "deop") + " someone without being an op");
                    return;
                }
                boolean done = BehaviorLogManager.setOperator(server, targetId, op);
                LOGGER.warn("[BBSTogether] " + PlayerCompat.name(player.getGameProfile()) + (done ? (op ? " op'ed " : " deop'ed ") : " FAILED to change op status of ") + String.valueOf(targetId));
                TogetherServerNetwork.broadcastPermissions(server);
            }
            catch (Exception e) {
                LOGGER.warn("Could not update operator status", e);
            }
        });
    }

    private static void handleBbsopSet(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        UUID targetId = buf.readUuid();
        int level = Math.max(0, Math.min(2, buf.readInt()));
        server.execute(() -> {
            try {
                /* A vanilla OP may also promote to, or demote from, BBS level 2 from the player
                 * list — that is the only in-game way to appoint the first BBS admin. Levels 0
                 * and 1 stay reserved for BBS level-2 admins, whose UI is the only place that
                 * shows the per-domain grants. */
                if (!BbsOpManager.canManage(player) && !(BehaviorLogManager.isOperator(server, player) && (level == BbsOpPermission.LEVEL_ADMIN || BbsOpManager.get(targetId) >= BbsOpPermission.LEVEL_ADMIN))) {
                    LOGGER.warn("[BBSTogether] " + PlayerCompat.name(player.getGameProfile()) + " tried to set a BBS op level without permission");
                    return;
                }
                boolean changed = BbsOpManager.set(targetId, level);
                ServerPlayerEntity target = server.getPlayerManager().getPlayer(targetId);
                String targetName = target == null ? String.valueOf(targetId) : PlayerCompat.name(target.getGameProfile());
                LOGGER.warn("[BBSTogether] " + PlayerCompat.name(player.getGameProfile()) + (changed ? " set " : " kept ") + targetName + " BBS op level at " + level);
                BbsOpManager.syncToAll(server);
                TogetherServerNetwork.broadcastPermissions(server);
            }
            catch (Exception e) {
                LOGGER.warn("Could not update BBS permission level", e);
            }
        });
    }

    private static void handleBbsopGrant(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        UUID targetId = buf.readUuid();
        String domainId = buf.readString();
        boolean allowed = buf.readBoolean();
        server.execute(() -> {
            try {
                if (!BbsOpManager.canManage(player)) {
                    LOGGER.warn("[BBSTogether] " + PlayerCompat.name(player.getGameProfile()) + " tried to change a BBS domain grant without permission");
                    return;
                }
                BbsOpDomain domain = BbsOpDomain.byId(domainId);
                if (domain == null) {
                    return;
                }
                boolean changed = BbsOpManager.setGrant(targetId, domain, allowed);
                if (changed) {
                    LOGGER.warn("[BBSTogether] " + PlayerCompat.name(player.getGameProfile()) + (allowed ? " allowed " : " denied ") + domain.id + " for " + String.valueOf(targetId));
                    BbsOpManager.syncToAll(server);
                }
            }
            catch (Exception e) {
                LOGGER.warn("Could not update BBS domain permissions", e);
            }
        });
    }

    private static void handleAssetLock(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        String typeId = buf.readString(32);
        String assetId = buf.readString(512);
        int modeOrdinal = buf.readInt();
        int count = Math.min(buf.readInt(), 256);
        LinkedHashMap<UUID, String> members = new LinkedHashMap<>();
        for (int i = 0; i < count; ++i) {
            try {
                UUID id = buf.readUuid();
                String name = buf.readString(64);
                members.put(id, name);
            }
            catch (Exception e) {
                break;
            }
        }
        server.execute(() -> {
            try {
                if (!BbsOpManager.canOperateLocks(player)) {
                    LOGGER.warn("[BBSTogether] " + PlayerCompat.name(player.getGameProfile()) + " tried to change an asset lock without permission");
                    return;
                }
                AssetLockType type = AssetLockType.byId(typeId);
                if (type == null) {
                    return;
                }
                String id = AssetLockManager.normalizeId(type, assetId);
                if (id == null) {
                    return;
                }
                AssetLockMode mode = modeOrdinal < 0 ? null : AssetLockMode.byOrdinal(modeOrdinal);
                if (modeOrdinal >= 0 && mode == null) {
                    return;
                }
                boolean changed = AssetLockManager.set(player, type, id, mode, members);
                if (changed) {
                    LOGGER.warn("[BBSTogether] " + PlayerCompat.name(player.getGameProfile())
                        + (mode == null ? " unlocked " : " locked ") + type.id + " " + id);
                    TogetherServerNetwork.broadcastAssetLocks(server);
                }
            }
            catch (Exception e) {
                LOGGER.warn("Could not update asset lock", e);
            }
        });
    }

    /** Push every lock to one client; called on join and after every change. */
    public static void sendAssetLocks(ServerPlayerEntity player) {
        if (player == null) {
            return;
        }
        ArrayList<AssetLock> locks = new ArrayList<>(AssetLockManager.snapshot());
        PacketByteBuf out = PacketByteBufs.create();
        out.writeInt(locks.size());
        for (AssetLock lock : locks) {
            out.writeString(lock.type.id);
            out.writeString(lock.assetId);
            out.writeString(lock.owner == null ? "" : lock.owner.toString());
            out.writeString(lock.ownerName == null ? "" : lock.ownerName);
            out.writeInt(lock.mode.ordinal());
            TogetherServerNetwork.writeLockMembers(out, lock.whitelist);
            TogetherServerNetwork.writeLockMembers(out, lock.blacklist);
        }
        TogetherServerNetwork.sendChunked(player, CLIENT_ASSET_LOCKS, out);
        out.release();
    }

    private static void writeLockMembers(PacketByteBuf out, Map<UUID, String> members) {
        out.writeInt(members.size());
        for (Map.Entry<UUID, String> entry : members.entrySet()) {
            out.writeUuid(entry.getKey());
            out.writeString(entry.getValue() == null ? "" : entry.getValue());
        }
    }

    private static void broadcastAssetLocks(MinecraftServer server) {
        if (server == null) {
            return;
        }
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            TogetherServerNetwork.sendAssetLocks(p);
        }
    }

    private static void handleRemovePlayerLogs(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        UUID targetId = buf.readUuid();
        server.execute(() -> {
            try {
                if (!BehaviorLogManager.isOperator(server, player)
                    && BbsOpManager.get(player.getUuid()) < 2) {
                    return;
                }
                int removed = BehaviorLogManager.removePlayerLogs(targetId);
                LOGGER.warn("[BBSTogether] " + PlayerCompat.name(player.getGameProfile()) + " removed " + removed + " log entries of " + String.valueOf(targetId));
            }
            catch (Exception e) {
                LOGGER.warn("Could not remove activity log entries", e);
            }
        });
    }

    private static boolean isModelTombstoned(String modelId) {
        return AssetTombstones.isTombstoned(modelId);
    }

    private static void tombstoneModel(String modelId) {
        AssetTombstones.tombstone(modelId, "");
    }

    private static boolean modelFolderHasFiles(File dir) {
        if (dir == null || !dir.isDirectory()) {
            return false;
        }

        try (Stream<Path> walk = Files.walk(dir.toPath())) {
            return walk.anyMatch(Files::isRegularFile);
        }
        catch (Exception e) {
            File[] files = dir.listFiles();
            return files != null && files.length > 0;
        }
    }

    private static void handleModelDeleteRequest(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        String modelId = buf.readString();
        server.execute(() -> {
            try {
                if (modelId.isEmpty() || modelId.contains("..") || modelId.startsWith("/") || modelId.endsWith("/")) {
                    return;
                }
                if (!AssetLockManager.canEdit(player.getUuid(), AssetLockType.MODEL, modelId)) {
                    AssetLockManager.notifyLocked(server, player, AssetLockType.MODEL);
                    return;
                }
                File assetsFolder = BBSMod.getAssetsFolder();
                File modelDir = new File(assetsFolder, "models/" + modelId.replace('/', File.separatorChar));
                if (!TogetherServerNetwork.modelFolderHasFiles(modelDir)) {
                    LOGGER.warn("[BBSTogether] " + PlayerCompat.name(player.getGameProfile()) + " requested deletion of model " + modelId + " which does not exist on the server");
                    return;
                }
                if (BehaviorLogManager.hasPendingRequest(modelId)) {
                    return;
                }
                BehaviorLogManager.recordUnique(player, BehaviorType.OTHER.id, 6, modelId, Collections.singletonList(modelId), Map.of("status", "pending"));
                LOGGER.warn("[BBSTogether] " + PlayerCompat.name(player.getGameProfile()) + " requested server deletion of model " + modelId);
            }
            catch (Exception e) {
                LOGGER.warn("Could not request model deletion", e);
            }
        });
    }

    private static void handleModelDeleteDecision(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        long entryId = buf.readLong();
        boolean approve = buf.readBoolean();
        server.execute(() -> {
            try {
                boolean isManager;
                boolean bl = isManager = BehaviorLogManager.isOperator(server, player) || BbsOpManager.get(player.getUuid()) >= 2;
                if (!isManager) {
                    LOGGER.warn("[BBSTogether] " + PlayerCompat.name(player.getGameProfile()) + " tried to decide a model delete request without being a manager");
                    return;
                }
                BehaviorEntry entry = BehaviorLogManager.find(entryId);
                if (entry == null || entry.type != BehaviorType.OTHER.id || entry.subType != 6 || !"pending".equals(entry.extra.get("status"))) {
                    return;
                }
                if (approve && !deleteServerModel(server, entry.target)) return;
                synchronized (BehaviorLogManager.class) {
                    entry.extra.put("status", approve ? "approved" : "denied");
                    entry.extra.put("by", PlayerCompat.name(player.getGameProfile()));
                    entry.extra.put("byId", player.getUuid().toString());
                    entry.extra.put("decidedAt", String.valueOf(System.currentTimeMillis()));
                    BehaviorLogManager.bump();
                }
                LOGGER.warn("[BBSTogether] " + PlayerCompat.name(player.getGameProfile()) + (approve ? " approved" : " denied") + " the deletion of model " + entry.target);
            }
            catch (Exception e) {
                LOGGER.warn("Could not process model deletion request", e);
            }
        });
    }

    private static Path modelArchive(File assets, String modelId) throws IOException {
        String key = UUID.nameUUIDFromBytes(modelId.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        return AssetHistory.archive(assets, "models", key);
    }

    public static boolean restoreServerModel(String id) {
        if (!AssetTombstones.snapshot().containsKey(id)) return false;
        File root = BBSMod.getAssetsFolder();
        Path target = AssetPaths.resolveSafe(root, "models/" + id);
        if (target == null) return false;
        synchronized (TogetherWire.class) {
            try {
                Path previous = modelArchive(root, id);
                // A tombstone created by an older release can exist without an archive.
                if (Files.exists(previous, LinkOption.NOFOLLOW_LINKS)) {
                    if (!Files.isDirectory(previous, LinkOption.NOFOLLOW_LINKS) || Files.exists(target)) return false;
                    Files.createDirectories(target.getParent());
                    Files.move(previous, target, StandardCopyOption.ATOMIC_MOVE);
                }
                return AssetTombstones.restore(id);
            } catch (IOException error) {
                LOGGER.warn("Could not restore model {}", id, error);
                return false;
            }
        }
    }

    public static int manageAsset(net.minecraft.server.command.ServerCommandSource source, String operation, String path, String digest) {
        MinecraftServer server = source.getServer();
        File assets = BBSMod.getAssetsFolder();
        if (assets == null) {
            source.sendError(Text.translatable("bbs_together.command.asset.failed", path));
            return 0;
        }
        try {
            ASSET_WRITE_EXECUTOR.execute(() -> {
                try {
                    String result = AssetHistory.change(assets, operation, path, digest);
                    server.execute(() -> {
                        source.sendFeedback(() -> Text.literal(path + "  " + result), false);
                        if (!"info".equals(operation)) broadcastAssetsChanged(server);
                    });
                } catch (IOException failure) {
                    LOGGER.warn("Asset operation {} failed on {}", operation, path, failure);
                    server.execute(() -> source.sendError(Text.translatable("bbs_together.command.asset.failed", path)));
                }
            });
        } catch (RejectedExecutionException busy) {
            source.sendError(Text.translatable("bbs_together.sync.upload.busy"));
            return 0;
        }
        return 1;
    }

    private static boolean deleteServerModel(MinecraftServer server, String modelId) {
        if (modelId == null || modelId.isBlank()) return false;
        File assets = BBSMod.getAssetsFolder();
        Path model = AssetPaths.resolveSafe(assets, "models/" + modelId);
        if (model == null || !Files.isDirectory(model, LinkOption.NOFOLLOW_LINKS)) return false;
        try {
            // Move the entire tree out of the published root in one operation. A failed
            // move leaves the model and its pending request available for a retry.
            Path destination = modelArchive(assets, modelId);
            if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) return false;
            Files.createDirectories(destination.getParent());
            synchronized (TogetherWire.class) {
                Files.move(model, destination, StandardCopyOption.ATOMIC_MOVE);
                TogetherServerNetwork.tombstoneModel(modelId);
            }
            LOGGER.info("Archived removed model {} at {}", modelId, destination);
        } catch (IOException e) {
            LOGGER.warn("Failed to archive model {}", modelId, e);
            return false;
        }
        AssetLockManager.removeForAsset(AssetLockType.MODEL, modelId);
        for (ServerPlayerEntity other : server.getPlayerManager().getPlayerList()) {
            PacketByteBuf out = PacketByteBufs.create();
            out.writeString(modelId);
            TogetherServerNetworking.send((ServerPlayerEntity)other, (Identifier)CLIENT_MODEL_DELETED, (PacketByteBuf)out);
            TogetherServerNetworking.send((ServerPlayerEntity)other, (Identifier)CLIENT_ASSETS_CHANGED, (PacketByteBuf)PacketByteBufs.create());
        }
        return true;
    }

    public static void sendPermissions(MinecraftServer server, ServerPlayerEntity player) {
        boolean isOp = BehaviorLogManager.isOperator(server, player);
        boolean isManager = isOp || BbsOpManager.get(player.getUuid()) >= 2;
        PacketByteBuf out = PacketByteBufs.create();
        out.writeBoolean(isOp);
        out.writeBoolean(isManager);
        TogetherServerNetworking.send((ServerPlayerEntity)player, (Identifier)CLIENT_PERMISSIONS, (PacketByteBuf)out);
    }

    public static void broadcastPermissions(MinecraftServer server) {
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            TogetherServerNetwork.sendPermissions(server, p);
        }
    }

    public static boolean isFilmDeleted(String filmId) {
        return filmId != null && deletedFilmIds.contains(filmId);
    }

    /**
     * Drop every piece of per-player/per-branch runtime state that points at a deleted film.
     * Callers are responsible for deleting the BBS film, its locks and its commit/branch
     * folders; this method only handles the in-memory maps and the client notification.
     */
    public static void applyFilmDeleteRuntime(MinecraftServer server, String filmId) {
        if (filmId == null || filmId.isEmpty()) {
            return;
        }

        deletedFilmIds.add(filmId);
        synchronized (lastSavedFilmSnapshots) {
            lastSavedFilmSnapshots.keySet().removeIf(key -> key.startsWith(filmId + "\t"));
        }
        synchronized (playerFilmBaselines) {
            playerFilmBaselines.keySet().removeIf(key -> key.contains("\t" + filmId + "\t"));
        }
        filmSaveDirty.keySet().removeIf(key -> key.startsWith(filmId + "\t"));
        filmSaveFirstDirty.keySet().removeIf(key -> key.startsWith(filmId + "\t"));

        java.util.ArrayList<String> deleteTaskKeys = new java.util.ArrayList<>();

        for (String key : filmSaveTasks.keySet()) {
            if (key.startsWith(filmId + "\t")) {
                deleteTaskKeys.add(key);
            }
        }

        for (String key : deleteTaskKeys) {
            ScheduledFuture<?> task = filmSaveTasks.remove(key);

            if (task != null) {
                task.cancel(false);
            }
        }

        playerCommitSelections.entrySet().removeIf(entry -> filmId.equals(entry.getValue().filmId));
        playerEditingFilm.entrySet().removeIf(entry -> filmId.equals(entry.getValue()));
        playerInFilmScreen.entrySet().removeIf(entry -> filmId.equals(entry.getValue()));
        playerCursors.entrySet().removeIf(entry -> filmId.equals(entry.getValue().filmId));
        playerFormLocks.entrySet().removeIf(entry -> filmId.equals(entry.getValue().filmId));

        for (ServerPlayerEntity other : server.getPlayerManager().getPlayerList()) {
            PacketByteBuf out = PacketByteBufs.create();
            out.writeString(filmId);
            TogetherServerNetworking.send(other, CLIENT_FILM_DELETED, out);
        }
    }

    /**
     * Move all runtime state and open clients from one film id to another. The BBS film,
     * locks and commit/branch folders must already have been renamed by the caller.
     */
    public static void applyFilmRenameRuntime(MinecraftServer server, String oldId, String newId, UUID actor) {
        if (oldId == null || newId == null || oldId.isEmpty() || newId.isEmpty() || oldId.equals(newId)) {
            return;
        }

        for (Map.Entry<UUID, CommitSelection> entry : playerCommitSelections.entrySet()) {
            if (oldId.equals(entry.getValue().filmId)) {
                playerCommitSelections.put(entry.getKey(), new CommitSelection(newId, entry.getValue().commitId));
            }
        }

        broadcastCommitSelections(server, oldId);
        broadcastCommitSelections(server, newId);

        renameBranchKeys(lastSavedFilmSnapshots, oldId, newId);
        renamePlayerFilmBaselines(oldId, newId);
        renameBranchKeys(filmSaveDirty, oldId, newId);
        renameBranchKeys(filmSaveFirstDirty, oldId, newId);

        java.util.ArrayList<String> oldTaskKeys = new java.util.ArrayList<>();

        for (String key : filmSaveTasks.keySet()) {
            if (key.startsWith(oldId + "\t")) {
                oldTaskKeys.add(key);
            }
        }

        for (String key : oldTaskKeys) {
            ScheduledFuture<?> task = filmSaveTasks.remove(key);

            if (task != null) {
                task.cancel(false);
            }
        }

        for (Map.Entry<String, AtomicBoolean> entry : filmSaveDirty.entrySet()) {
            if (!entry.getKey().startsWith(newId + "\t") || !entry.getValue().get()) {
                continue;
            }

            int tab = entry.getKey().lastIndexOf('\t');

            if (tab >= 0) {
                scheduleFilmSave(server, newId, entry.getKey().substring(tab + 1));
            }
        }

        for (Map.Entry<UUID, String> entry : playerEditingFilm.entrySet()) {
            if (oldId.equals(entry.getValue())) {
                playerEditingFilm.put(entry.getKey(), newId);
            }
        }

        for (Map.Entry<UUID, String> entry : playerInFilmScreen.entrySet()) {
            if (oldId.equals(entry.getValue())) {
                playerInFilmScreen.put(entry.getKey(), newId);
            }
        }

        broadcastPlayerCommitPositions(server, oldId);
        broadcastPlayerCommitPositions(server, newId);

        for (CursorData cursorData : playerCursors.values()) {
            if (oldId.equals(cursorData.filmId)) {
                cursorData.filmId = newId;
            }
        }

        for (Map.Entry<UUID, FormLockData> entry : playerFormLocks.entrySet()) {
            FormLockData lock = entry.getValue();

            if (oldId.equals(lock.filmId)) {
                playerFormLocks.put(entry.getKey(), new FormLockData(newId, lock.replayIndex));
            }
        }

        for (ServerPlayerEntity other : server.getPlayerManager().getPlayerList()) {
            if (actor == null || !other.getUuid().equals(actor)) {
                PacketByteBuf renameOut = PacketByteBufs.create();
                renameOut.writeString(oldId);
                renameOut.writeString(newId);
                TogetherServerNetworking.send(other, CLIENT_FILM_RENAMED, renameOut);
            }

            TogetherServerNetworking.send(other, CLIENT_FILM_LIST_CHANGED, PacketByteBufs.create());
        }
    }

    private static <T> void renameBranchKeys(Map<String, T> map, String oldId, String newId) {
        synchronized (map) {
            String prefix = oldId + "\t";
            ArrayList<String> keys = new ArrayList<String>();
            for (String key : map.keySet()) {
                if (!key.startsWith(prefix)) continue;
                keys.add(key);
            }
            for (String key : keys) {
                T value = map.remove(key);
                if (value == null) continue;
                map.put(newId + key.substring(oldId.length()), value);
            }
        }
    }

    private static void renamePlayerFilmBaselines(String oldId, String newId) {
        synchronized (playerFilmBaselines) {
            ArrayList<String> keys = new ArrayList<String>(playerFilmBaselines.keySet());
            String match = "\t" + oldId + "\t";
            String replacement = "\t" + newId + "\t";
            for (String key : keys) {
                int first = key.indexOf('\t');
                if (first < 0 || !key.startsWith(match, first)) continue;
                Film film = playerFilmBaselines.remove(key);
                if (film == null) continue;
                playerFilmBaselines.put(key.substring(0, first) + replacement + key.substring(first + match.length()), film);
            }
        }
    }

    private static void handleFilmListChanged(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        server.execute(() -> broadcastFilmListChanged(server, player));
    }

    public static void broadcastFilmListChanged(MinecraftServer server, ServerPlayerEntity sender) {
        for (ServerPlayerEntity other : server.getPlayerManager().getPlayerList()) {
            if (!other.getUuid().equals(sender.getUuid())) {
                TogetherServerNetworking.send(other, CLIENT_FILM_LIST_CHANGED, PacketByteBufs.create());
            }
        }
    }

    /**
     * Resolves the value a sync path points at, at whatever depth it lives. Keyframe edits carry
     * five segments, so a channel-only lookup would feed a single keyframe into the channel.
     */
    private static BaseValue resolveSyncTarget(Film film, List<String> path) {
        if (film == null || path == null || path.isEmpty()) {
            return null;
        }
        BaseValue generic = TogetherServerNetwork.resolveServerValue(film, path);
        if (generic != null) {
            return generic;
        }
        /* Clips has no string lookup, so camera paths only resolve through the index. */
        if ("camera".equals(path.get(0)) && path.size() >= 2) {
            try {
                int clipIndex = Integer.parseInt(path.get(1));
                List clips = film.camera.get();
                if (clipIndex < 0 || clipIndex >= clips.size()) {
                    return null;
                }
                Clip clip = (Clip)clips.get(clipIndex);
                if (path.size() == 2) {
                    return clip;
                }
                BaseValue channel = clip.get(path.get(2));
                if (path.size() == 3) {
                    return channel;
                }
                return TogetherServerNetwork.keyframeAt(channel, path.get(3));
            }
            catch (Exception e) {
                return null;
            }
        }
        if (!"replays".equals(path.get(0)) || path.size() < 4) {
            return null;
        }
        try {
            int replayIdx = Integer.parseInt(path.get(1));
            List replays = film.replays.getList();
            if (replayIdx < 0 || replayIdx >= replays.size()) {
                return null;
            }
            Replay replay = (Replay)replays.get(replayIdx);
            String group = path.get(2);
            String chanId = path.get(3);
            BaseValue channel;
            if ("keyframes".equals(group)) {
                channel = PovData.resolve(replay.keyframes, chanId);
            }
            else if ("properties".equals(group)) {
                TrackId trackId = TrackId.parse(chanId);
                channel = trackId == null ? null : replay.properties.get(trackId);
            }
            else {
                return null;
            }
            if (path.size() == 4) {
                return channel;
            }
            return TogetherServerNetwork.keyframeAt(channel, path.get(4));
        }
        catch (Exception e) {
            return null;
        }
    }

    /** Resolves a positional keyframe below a channel, for sync paths that point past it. */
    private static BaseValue keyframeAt(BaseValue channel, String index) {
        if (!(channel instanceof ValueList)) {
            return null;
        }
        try {
            int keyIndex = Integer.parseInt(index);
            List keys = ((ValueList)channel).getAllTyped();
            return keyIndex < 0 || keyIndex >= keys.size() ? null : (BaseValue)keys.get(keyIndex);
        }
        catch (Exception e) {
            return null;
        }
    }

    private static void handleFilmDataSync(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        if (!BbsOpManager.isAllowed(player, BbsOpDomain.FILM)) {
            return;
        }
        TogetherServerNetwork.crusherFor(player).receive(buf, (bytes, packetByteBuf) -> {
            if (bytes == null || bytes.length == 0) {
                return;
            }
            FilmSyncMetadata metadata;
            try {
                metadata = FilmSyncMetadata.readFromClient(packetByteBuf);
            }
            catch (RuntimeException e) {
                LOGGER.warn("[BBSTogether] Dropping invalid film edit metadata from {}: {}", player.getUuid(), e.getMessage());
                return;
            }
            UUID session = TogetherWire.session(player);
            FILM_IO_EXECUTOR.execute(() -> {
                if (!TogetherWire.active(player, session)) return;
                BaseType payload;
                try {
                    payload = DataStorageUtils.readFromBytes(bytes);
                }
                catch (Exception e) {
                    LOGGER.warn("[BBSTogether] Malformed film delta film=" + metadata.filmId() + ": " + e);
                    return;
                }
                if (payload != null) {
                    server.execute(() -> {
                        if (TogetherWire.active(player, session)) {
                            applyFilmDataSync(server, player.getUuid(), bytes, metadata.filmId(), metadata.path(), metadata.branch(), payload);
                        }
                    });
                }
            });
        });
    }

    private static void applyFilmDataSync(MinecraftServer server, UUID playerId, byte[] bytes, String filmId, List<String> path, String sentBranch, BaseType payload) {
        ServerPlayerEntity player = server.getPlayerManager().getPlayer(playerId);
        if (player == null) {
            return;
        }
        if (deletedFilmIds.contains(filmId)) {
            return;
        }
        String branch = TogetherServerNetwork.playerBranch(filmId, player);
        if (!sentBranch.isEmpty() && !sentBranch.equals(branch)) {
            LOGGER.warn("[BBSTogether] Drop delta from stale branch player=" + PlayerCompat.name(player.getGameProfile()) + " film=" + filmId + " sent=" + sentBranch + " current=" + branch);
            return;
        }
        if (CoopSessionManager.isFilmLockedForEditing(filmId, branch)) {
            return;
        }
        if (TogetherServerNetwork.denyLockedFilm(server, player, filmId)) {
            return;
        }
        BaseType originalPayload = payload;
        payload = ClipLockGuard.prepareAutomaticLock(server, player, filmId, branch, path, payload);
        boolean echoAutomaticLock = payload != originalPayload;
        if (echoAutomaticLock) {
            bytes = DataStorageUtils.writeToBytes(payload);
        }
        if (!ClipLockGuard.canSyncCamera(player, filmId, branch, path, payload)) return;
        if (!KeyframeLockGuard.canSync(player, filmId, branch, path, payload)) {
            rejectKeyframeSync(player, filmId, branch, path);
            return;
        }

        boolean tracked = FilmSyncMetadata.tracked(path);
        if (tracked) {
            Film film = FilmBranchStore.working(filmId, branch);
            if (film == null) return;
            BaseValue target = resolveSyncTarget(film, path);
            try {
                if (target == null || !canReplaceTimeline(player, film, path, payload)) {
                    rejectKeyframeSync(player, filmId, branch, path);
                    return;
                }
                lastSavedFilmSnapshots.computeIfAbsent(branchKey(filmId, branch), k -> film.toData().asMap());
                applyEdit(target, payload);
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to apply edit to film {} on {} at {}", filmId, branch, path, e);
                return;
            }
            scheduleFilmSave(server, filmId, branch);
        }
        playerEditingFilm.put(playerId, filmId);
        FilmSyncMetadata metadata = new FilmSyncMetadata(filmId, branch, path);
        broadcastFilmEdit(server, player, metadata, bytes, tracked ? payload : null, echoAutomaticLock);
    }

    private static boolean canReplaceTimeline(ServerPlayerEntity player, Film film, List<String> path, BaseType payload) {
        return !FilmSyncMetadata.cameraTrack(path)
            || ClipLockGuard.canReplaceCamera(film.camera, payload, player.getUuid(), BbsOpManager.canManage(player));
    }

    /** Keep each editor's save baseline in step with accepted edits, including undo and redo. */
    private static void broadcastFilmEdit(MinecraftServer server, ServerPlayerEntity author, FilmSyncMetadata edit,
                                          byte[] bytes, BaseType applied, boolean echoAuthor) {
        if (applied != null) {
            applyPlayerFilmBaselineDelta(author, edit.filmId(), edit.branch(), edit.path(), applied);
        }
        for (Map.Entry<UUID, String> entry : playerEditingFilm.entrySet()) {
            if (!edit.filmId().equals(entry.getValue())) continue;
            boolean sender = entry.getKey().equals(author.getUuid());
            if (sender && !echoAuthor) continue;
            ServerPlayerEntity other = server.getPlayerManager().getPlayer(entry.getKey());
            if (other == null || !edit.branch().equals(playerBranch(edit.filmId(), other))) continue;
            crusherFor(other).sendGuarded(other, CLIENT_FILM_DATA_SYNC, bytes, edit::writeToClient);
            if (!sender && applied != null) {
                applyPlayerFilmBaselineDelta(other, edit.filmId(), edit.branch(), edit.path(), applied);
            }
        }
    }

    /** Clips extends ValueGroup but serializes as a list, including the empty timeline. */
    static void applyEdit(BaseValue target, BaseType payload) {
        if (payload == null) throw new IllegalArgumentException("Missing film edit payload");
        if (target instanceof Clips clips) {
            if (!payload.isList()) throw new IllegalArgumentException("Expected clip list");
            clips.fromData(payload);
        } else if (target instanceof ValueGroup owner) {
            if (!payload.isMap()) throw new IllegalArgumentException("Expected value group");
            applyOwnerPayload(owner, payload);
        } else {
            target.fromData(payload);
        }
    }

    private static void rejectKeyframeSync(ServerPlayerEntity player, String filmId, String branch, List<String> path) {
        Film film = FilmBranchStore.working(filmId, branch);
        if (film == null) {
            return;
        }
        int channelDepth = path.get(0).equals("replays") ? 4 : path.get(0).equals("camera") ? 3 : path.size();
        List<String> responsePath = path.size() > channelDepth ? new ArrayList<String>(path.subList(0, channelDepth)) : path;
        BaseValue target = TogetherServerNetwork.resolveSyncTarget(film, responsePath);
        if (target == null && responsePath.size() > 2) {
            responsePath = new ArrayList<String>(responsePath.subList(0, responsePath.size() - 1));
            target = TogetherServerNetwork.resolveSyncTarget(film, responsePath);
        }
        if (target == null) {
            return;
        }
        byte[] data = DataStorageUtils.writeToBytes(target.toData());
        FilmSyncMetadata metadata = new FilmSyncMetadata(filmId, branch, responsePath);
        TogetherServerNetwork.crusherFor(player).sendGuarded(player, CLIENT_FILM_DATA_SYNC, data, metadata::writeToClient);
    }

    /**
     * Applies a replay/clip payload without letting its foreign map replace the one the branch
     * already holds. {@code ValueGroup.fromData} drops the whole foreign map first and only puts
     * back the keys of the payload, so a client that sent a stale or partial owner snapshot could
     * erase keyframe locks other editors added in the meantime. Child values are written as usual;
     * foreign keys are merged one by one.
     */
    private static void applyOwnerPayload(ValueGroup owner, BaseType payload) {
        MapType children = new MapType();
        MapType foreign = new MapType();
        if (owner instanceof ValueGroupForeign accessor && accessor.bbs_together$getForeign() != null) {
            accessor.bbs_together$getForeign().forEach(children::put);
        }
        PovData.registerMissing(owner, payload.asMap());
        for (String key : payload.asMap().keys()) {
            BaseType value = payload.asMap().get(key);
            if (owner.get(key) != null) {
                children.put(key, value);
            } else {
                foreign.put(key, value);
            }
        }
        owner.fromData(children);

        if (!foreign.isEmpty()) {
            KeyframeLockData.putForeign(owner, foreign);
        }
    }

    private static void handleUndoSync(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        if (!BbsOpManager.isAllowed(player, BbsOpDomain.FILM)) return;
        crusherFor(player).receive(buf, (bytes, tail) -> {
            if (bytes == null || bytes.length == 0) return;
            UUID session = TogetherWire.session(player);
            // An edit and its undo can arrive in the same tick. Decode them on the same queue.
            FILM_IO_EXECUTOR.execute(() -> {
                if (!TogetherWire.active(player, session)) return;
                PacketByteBuf data = new PacketByteBuf(Unpooled.wrappedBuffer(bytes));
                try {
                    String filmId = data.readString();
                    int count = data.readInt();
                    if (filmId.isEmpty() || count <= 0 || count > FilmSyncMetadata.MAX_UNDO_CHANGES) return;
                    List<UndoChange> changes = new ArrayList<>(count);
                    for (int i = 0; i < count; i++) {
                        List<String> path = FilmSyncMetadata.relativePath(filmId, FilmSyncMetadata.readPath(data));
                        byte[] change = FilmSyncMetadata.readUndoValue(data);
                        byte[] expected = FilmSyncMetadata.readUndoValue(data);
                        BaseType payload = DataStorageUtils.readFromBytes(change);
                        if (payload == null) return;
                        changes.add(new UndoChange(path, change, expected, payload));
                    }
                    String branch = data.isReadable() ? data.readString(FilmCommit.MAX_BRANCH * 2) : "";
                    if (data.isReadable()) return;
                    server.execute(() -> {
                        if (TogetherWire.active(player, session)) {
                            applyUndoSync(server, player, filmId, branch, changes);
                        }
                    });
                } catch (RuntimeException e) {
                    LOGGER.warn("Invalid undo from {}", player.getUuid(), e);
                } finally {
                    data.release();
                }
            });
        });
    }

    private static void applyUndoSync(MinecraftServer server, ServerPlayerEntity player, String filmId,
                                      String sentBranch, List<UndoChange> changes) {
        if (deletedFilmIds.contains(filmId)) return;
        String branch = playerBranch(filmId, player);
        if (!sentBranch.isEmpty() && !sentBranch.equals(branch)) return;
        if (!FilmWriteGuard.canWrite(player, filmId, branch)) {
            if (!AssetLockManager.canEdit(player.getUuid(), AssetLockType.FILM, filmId)) {
                AssetLockManager.notifyLocked(server, player, AssetLockType.FILM);
            }
            return;
        }

        Film film = FilmBranchStore.working(filmId, branch);
        if (film == null) return;
        playerEditingFilm.put(player.getUuid(), filmId);

        // Check every affected value before applying any part of a compound undo.
        for (UndoChange change : changes) {
            if (!FilmSyncMetadata.tracked(change.path)) continue;
            BaseValue current = resolveSyncTarget(film, change.path);
            if (current == null) continue;
            try {
                if (!canReplaceTimeline(player, film, change.path, change.payload)
                    || !ClipLockGuard.canSyncCamera(player, filmId, branch, change.path, change.payload)) {
                    rejectUndo(player, film, changes);
                    return;
                }
                String reason = KeyframeLockGuard.undoReason(player, filmId, branch, film, change.path, change.payload);
                if (reason != null || !change.matches(current.toData())) {
                    rejectUndo(player, film, changes);
                    if (reason != null) player.sendMessage(Text.translatable(reason).formatted(Formatting.YELLOW), false);
                    return;
                }
            } catch (RuntimeException e) {
                LOGGER.warn("Cannot validate undo on film {} at {}", filmId, change.path, e);
                rejectUndo(player, film, changes);
                return;
            }
        }

        boolean dirty = false;
        for (UndoChange change : changes) {
            BaseValue target = FilmSyncMetadata.tracked(change.path) ? resolveSyncTarget(film, change.path) : null;
            if (target != null) {
                lastSavedFilmSnapshots.computeIfAbsent(branchKey(filmId, branch), k -> film.toData().asMap());
                target.fromData(change.payload);
                dirty = true;
            }
            FilmSyncMetadata edit = new FilmSyncMetadata(filmId, branch, change.path);
            broadcastFilmEdit(server, player, edit, change.data, target == null ? null : change.payload, false);
        }
        if (dirty) scheduleFilmSave(server, filmId, branch);
    }

    private static void rejectUndo(ServerPlayerEntity player, Film film, List<UndoChange> changes) {
        PacketByteBuf out = PacketByteBufs.create();
        try {
            out.writeString(film.getId());
            int countIndex = out.writerIndex();
            out.writeInt(0);
            int count = 0;
            for (UndoChange change : changes) {
                if (!FilmSyncMetadata.tracked(change.path)) continue;
                BaseValue current = resolveSyncTarget(film, change.path);
                if (current == null) continue;
                FilmSyncMetadata.writePath(out, change.path);
                FilmSyncMetadata.writeUndoValue(out, current.toData());
                count++;
            }
            out.setInt(countIndex, count);
            byte[] payload = new byte[out.readableBytes()];
            out.readBytes(payload);
            crusherFor(player).sendGuarded(player, CLIENT_UNDO_REJECTED, payload, null);
        } finally {
            out.release();
        }
        player.sendMessage(Text.translatable("bbs_together.commit.undo.rejected").formatted(Formatting.YELLOW), false);
    }

    private static BaseValue resolveServerValue(Film film, List<String> path) {
        try {
            BaseValue current = film;
            for (String segment : path) {
                if (!(current instanceof BaseValueGroup)) {
                    return null;
                }
                current = current instanceof ValueGroup owner ? PovData.resolve(owner, segment)
                    : ((BaseValueGroup) current).get(segment);
                if (current == null) return null;
            }
            return current;
        }
        catch (Exception e) {
            return null;
        }
    }

    private static void together_broadcastCursorSnapshot(MinecraftServer server, String filmId) {
        for (ServerPlayerEntity recipient : server.getPlayerManager().getPlayerList()) {
            UUID playerId = recipient.getUuid();
            String recipientFilm = playerEditingFilm.get(playerId);
            if (recipientFilm == null) {
                CursorData ownCursor = playerCursors.get(playerId);
                String string = recipientFilm = ownCursor == null ? null : ownCursor.filmId;
            }
            if (!filmId.equals(recipientFilm)) continue;
            ArrayList<Map.Entry<UUID, CursorData>> entries = new ArrayList<Map.Entry<UUID, CursorData>>();
            for (Map.Entry<UUID, CursorData> entry : playerCursors.entrySet()) {
                if (entry.getKey().equals(playerId) || !filmId.equals(entry.getValue().filmId) || !TogetherServerNetwork.sameBranch(filmId, playerId, entry.getKey())) continue;
                entries.add(entry);
            }
            PacketByteBuf out = PacketByteBufs.create();
            out.writeBoolean(true);
            out.writeInt(entries.size());
            for (Map.Entry entry : entries) {
                CursorData cursor = (CursorData)entry.getValue();
                List<Integer> selected = cursor.selectedIndices == null ? List.<Integer>of() : cursor.selectedIndices;
                out.writeUuid((UUID)entry.getKey());
                out.writeInt(cursor.editorType);
                out.writeFloat(cursor.tick);
                out.writeFloat(cursor.row);
                out.writeInt(selected.size());
                for (Integer n : selected) {
                    out.writeInt(n == null ? -1 : n);
                }
                out.writeInt(cursor.playheadTick);
            }
            TogetherServerNetwork.sendChunked((ServerPlayerEntity)recipient, CLIENT_CURSOR_POSITIONS, out);
            out.release();
        }
        TogetherServerNetwork.broadcastClipEditors(server, filmId);
    }

    private static class FormLockData {
        final String filmId;
        final int replayIndex;

        FormLockData(String filmId, int replayIndex) {
            this.filmId = filmId;
            this.replayIndex = replayIndex;
        }
    }

    private static class CursorData {
        String filmId;
        int editorType;
        float tick;
        float row;
        List<Integer> selectedIndices;
        int playheadTick;

        CursorData(String filmId, int editorType, float tick, float row, List<Integer> selected, int playheadTick) {
            this.filmId = filmId;
            this.editorType = editorType;
            this.tick = tick;
            this.row = row;
            this.selectedIndices = selected;
            this.playheadTick = playheadTick;
        }
    }

    /** One player's open keyframe-editor clip, the avatar source for the timeline. */
    private static class ClipEditorFocus {
        final UUID playerId;
        final String filmId;
        final int clipIndex;

        ClipEditorFocus(UUID playerId, String filmId, int clipIndex) {
            this.playerId = playerId;
            this.filmId = filmId;
            this.clipIndex = clipIndex;
        }
    }

    private static class CommitSelection {
        final String filmId;
        final String commitId;

        CommitSelection(String filmId, String commitId) {
            this.filmId = filmId;
            this.commitId = commitId;
        }
    }

    private record AssetManifest(UUID session, Map<String, AssetDownloadEntry> entries) {}

    private record AssetDownloadRequest(UUID id, String path, String digest) {}

    private record AssetSendTask(UUID session, UUID request, String path, AssetDownloadEntry entry) {}

    private static final class AssetSendQueue {
        final LinkedBlockingQueue<AssetSendTask> pending = new LinkedBlockingQueue<>(ASSET_QUEUE_MAX);
        final AtomicBoolean draining = new AtomicBoolean();
    }

    private static final class AssetVersionChanged extends IOException {
        private AssetVersionChanged() {
            super("Asset differs from the approved manifest");
        }
    }

    private static class PendingUpload {
        int files;
        long bytes;
        long lastTime;

        private PendingUpload() {
        }
    }

    private record UndoChange(List<String> path, byte[] data, byte[] expected, BaseType payload) {
        boolean matches(BaseType current) {
            if (Arrays.equals(DataStorageUtils.writeToBytes(current), expected)) return true;
            if (FilmSyncMetadata.cameraTrack(path)) {
                return BaseType.equals(current, DataStorageUtils.readFromBytes(expected));
            }
            return path.size() == 2 && "camera".equals(path.get(0))
                && ClipLockGuard.sameClipContent(current, DataStorageUtils.readFromBytes(expected));
        }
    }

    /*
     * Replay structure sync
     *
     * Adding, removing or duplicating a replay changes the list length, which no per-replay
     * delta can express, so the whole replay list travels once and every client that has the
     * film open rebuilds it in place. The metadata tells each side how to remap the replay
     * index it had selected; without it a client would keep pointing at an unrelated replay.
     */

    private static void registerReplayStructureChannels() {
        TogetherServerNetworking.register(ReplayStructureRecovery.getServerReplayStructureChannel(),
            (server, player, handler, buf, sender) -> {
                UUID session = TogetherWire.session(player);
                if (session == null) {
                    return;
                }

                receiveCrusher(player, buf, (bytes, tail) -> {
                    if (bytes == null) {
                        return;
                    }

                    PacketByteBuf payload = PacketByteBufs.create();
                    try {
                        payload.writeBytes((byte[]) bytes);
                        ReplayStructureRecovery.Payload change = ReplayStructureRecovery.readPayload(payload);
                        server.execute(() -> {
                            if (TogetherWire.active(player, session)) applyReplayStructure(server, player, change);
                        });
                    }
                    catch (RuntimeException exception) {
                        LOGGER.warn("[BBSTogether] Invalid replay structure from " + player.getUuid(), exception);
                    }
                    finally {
                        payload.release();
                    }
                });
            });

        TogetherServerNetworking.register(ReplayStructureRecovery.getClientReplayStructureChannel(),
            (server, player, handler, buf, sender) -> {
                UUID session = TogetherWire.session(player);
                ReplayStructureRecovery.Structure report;
                try {
                    report = ReplayStructureRecovery.readMetadata(buf);
                }
                catch (RuntimeException exception) {
                    LOGGER.warn("[BBSTogether] Invalid replay selection report from " + player.getUuid(), exception);
                    return;
                }

                server.execute(() -> {
                    if (!TogetherWire.active(player, session)) return;
                    TogetherServerNetwork.remapReplaySelections(player.getUuid(), report, -1);
                    TogetherServerNetwork.broadcastReplaySelections(server, report.filmId());
                });
            });
    }

    private static void applyReplayStructure(MinecraftServer server, ServerPlayerEntity sender, ReplayStructureRecovery.Payload change) {
        ReplayStructureRecovery.Structure structure = change.structure();
        String filmId = structure.filmId();

        if (server.getPlayerManager().getPlayer(sender.getUuid()) != sender || !BBSMod.getFilms().getKeys().contains(filmId)) {
            return;
        }

        String branch = playerBranch(filmId, sender);
        if (!branch.equals(change.branch()) || !FilmWriteGuard.canWrite(sender, filmId, branch)) {
            sendBranchFilmTo(server, sender, filmId, branch);
            return;
        }

        Film film = FilmBranchStore.working(filmId, branch);
        List<Replay> current = film.replays.getList();

        if (!ReplayStructureRecovery.matchesPreviousList(current, change.previousIds())) {
            sendBranchFilmTo(server, sender, filmId, branch);
            return;
        }

        BaseType data;
        try {
            data = DataStorageUtils.readFromBytes(change.replays());
        }
        catch (RuntimeException exception) {
            LOGGER.warn("[BBSTogether] Invalid replay list for " + filmId, exception);
            return;
        }

        if (!ReplayStructureRecovery.isUsablePayload(change, data)) {
            return;
        }

        for (int i = 0; i < structure.oldSize(); i++) {
            if (structure.oldToNew()[i] < 0 && KeyframeLockData.hasAny(current.get(i))) {
                sendBranchFilmTo(server, sender, filmId, branch);
                return;
            }
        }

        try {
            lastSavedFilmSnapshots.computeIfAbsent(branchKey(filmId, branch), key -> film.toData().asMap());
            ReplayStructureRecovery.applyMappedReplayStructure(film, structure, data);
        }
        catch (RuntimeException exception) {
            LOGGER.warn("[BBSTogether] Failed to apply replay structure for " + filmId, exception);
            sendBranchFilmTo(server, sender, filmId, branch);
            return;
        }

        if (!BbsOpManager.canManage(sender)) {
            Set<String> previousIds = new HashSet<>(change.previousIds());
            for (Replay replay : film.replays.getList()) {
                if (!previousIds.contains(replay.getId())) {
                    KeyframeLockGuard.stripLocks(replay);
                }
            }
        }

        scheduleFilmSave(server, filmId, branch);
        remapReplaySelections(sender.getUuid(), structure, structure.oldSize());
        broadcastReplayStructure(server, sender, branch, change, film);
        broadcastReplaySelections(server, filmId);
    }

    /** Send the authoritative list to the other editors on this branch. */
    private static void broadcastReplayStructure(MinecraftServer server, ServerPlayerEntity sender, String branch, ReplayStructureRecovery.Payload change, Film film) {
        PacketByteBuf buf = PacketByteBufs.create();
        try {
            buf.writeUuid(sender.getUuid());
            ReplayStructureRecovery.writePayload(buf, branch, change.structure(), change.previousIds(), film.replays.toData());

            for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
                if (player != sender && TogetherWire.session(player) != null
                    && change.structure().filmId().equals(playerEditingFilm.get(player.getUuid()))
                    && sameBranch(change.structure().filmId(), player, sender)) {
                    sendChunked(player, CLIENT_REPLAY_STRUCTURE, buf);
                }
            }
        }
        finally {
            buf.release();
        }
    }

    /**
     * Repoints every player's selected replay at the same replay they had before the change.
     * Players who are not looking at this film are left alone; their selection is remapped
     * when they open it again.
     */
    private static void remapReplaySelections(UUID sender, ReplayStructureRecovery.Structure structure, int localSize) {
        synchronized (playerReplaySelections) {
            for (Map.Entry<UUID, Integer> entry : new ArrayList<>(playerReplaySelections.entrySet())) {
                UUID playerId = entry.getKey();

                if (!structure.filmId().equals(playerEditingFilm.get(playerId))
                    || !sameBranch(structure.filmId(), sender, playerId)) {
                    continue;
                }

                int remapped = playerId.equals(sender)
                    ? ReplayStructureRecovery.clampIndex(structure.selectedIndex(), structure.newSize())
                    : (localSize == structure.oldSize()
                        ? ReplayStructureRecovery.remapIndex(entry.getValue(), structure.oldToNew(), structure.newSize())
                        : ReplayStructureRecovery.clampIndex(entry.getValue(), structure.newSize()));

                playerReplaySelections.remove(playerId);

                if (remapped >= 0) {
                    playerReplaySelections.put(playerId, remapped);
                }
            }

            if (!playerReplaySelections.containsKey(sender) && structure.selectedIndex() >= 0) {
                playerReplaySelections.put(sender, ReplayStructureRecovery.clampIndex(structure.selectedIndex(), structure.newSize()));
            }
        }
    }

}
