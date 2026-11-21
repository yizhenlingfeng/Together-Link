package mchorse.bbs_together.network;

import mchorse.bbs_together.compat.PlayerCompat;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.FileVisitor;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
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
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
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
import mchorse.bbs_mod.forms.FormUtils;
import mchorse.bbs_mod.network.IBufferReceiver;
import mchorse.bbs_mod.settings.values.base.BaseValue;
import mchorse.bbs_mod.settings.values.base.BaseValueGroup;

import mchorse.bbs_mod.settings.values.core.ValueGroup;
import mchorse.bbs_mod.settings.values.core.ValueList;
import mchorse.bbs_mod.utils.colors.Colors;
import mchorse.bbs_mod.utils.keyframes.KeyframeChannel;

import mchorse.bbs_mod.utils.clips.Clip;
import mchorse.bbs_together.ReplayMerge;
import mchorse.bbs_together.ReplayStructureRecovery;
import mchorse.bbs_together.FilmSnapshotServer;
import mchorse.bbs_together.TogetherSettings;
import mchorse.bbs_together.bbsop.BbsOpDomain;
import mchorse.bbs_together.bbsop.BbsOpManager;
import mchorse.bbs_together.behaviors.BehaviorEntry;
import mchorse.bbs_together.behaviors.BehaviorLogManager;
import mchorse.bbs_together.behaviors.BehaviorType;
import mchorse.bbs_together.commits.FilmBranchStore;
import mchorse.bbs_together.commits.FilmCommit;
import mchorse.bbs_together.commits.FilmCommitStore;
import mchorse.bbs_together.locks.AssetLock;
import mchorse.bbs_together.locks.AssetLockManager;
import mchorse.bbs_together.locks.AssetLockMode;
import mchorse.bbs_together.locks.AssetLockType;
import mchorse.bbs_together.locks.AssetTombstones;
import mchorse.bbs_together.locks.ClipLockGuard;
import mchorse.bbs_together.locks.KeyframeLockData;
import mchorse.bbs_together.locks.KeyframeLockGuard;
import mchorse.bbs_together.network.AssetEgressBudget;
import mchorse.bbs_together.network.CoopSessionManager;
import mchorse.bbs_together.utils.AssetPaths;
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
    public static final Identifier SERVER_ASSET_REPORT = Identifier.of("bbs_together", "s_asset_report");
    public static final Identifier SERVER_ASSET_REPORT_DELTA = Identifier.of("bbs_together", "s_asset_report_delta");
    public static final Identifier SERVER_FILM_INVENTORY = Identifier.of("bbs_together", "s_film_inventory");
    public static final Identifier CLIENT_PLAYER_COLORS = Identifier.of("bbs_together", "c_player_colors");
    public static final Identifier CLIENT_CURSOR_POSITIONS = Identifier.of("bbs_together", "c_cursor_positions");
    public static final Identifier CLIENT_FILM_SELECTIONS = Identifier.of("bbs_together", "c_film_selections");
    public static final Identifier CLIENT_REPLAY_STRUCTURE = Identifier.of("bbs_together", "c_replay_structure_fix1615");
    public static final Identifier CLIENT_REPLAY_SELECTIONS = Identifier.of("bbs_together", "c_replay_selections");
    public static final Identifier CLIENT_REPLAY_FORM_LOCKS = Identifier.of("bbs_together", "c_replay_form_locks");
    public static final Identifier CLIENT_REPLAY_SWAP = Identifier.of("bbs_together", "c_replay_swap");
    public static final Identifier CLIENT_TOGGLE_RECORDING = Identifier.of("bbs_together", "c_toggle_recording");
    public static final Identifier CLIENT_ASSET_MANIFEST = Identifier.of("bbs_together", "c_asset_manifest");
    public static final Identifier CLIENT_ASSET_HINT = Identifier.of("bbs_together", "c_asset_hint");
    public static final Identifier CLIENT_ASSET_FILE = Identifier.of("bbs_together", "c_asset_file");
    public static final Identifier CLIENT_ASSET_UPLOAD_ACK = Identifier.of("bbs_together", "c_asset_upload_ack");
    public static final Identifier CLIENT_ASSET_INVENTORY_ACK = Identifier.of("bbs_together", "c_asset_inventory_ack");
    public static final Identifier CLIENT_ASSET_REJECTED = Identifier.of("bbs_together", "c_asset_rejected");
    public static final Identifier CLIENT_FILM_SCREENS = Identifier.of("bbs_together", "c_film_screens");
    public static final Identifier CLIENT_MERGE_REPLAYS = Identifier.of("bbs_together", "c_merge_replays");
    public static final Identifier CLIENT_FILM_BRANCH_STATE = Identifier.of("bbs_together", "c_film_branch_state");
    /** Tiny packet that only names the branch, used when the full branch data was already sent. */
    public static final Identifier CLIENT_FILM_BRANCH = Identifier.of("bbs_together", "c_film_branch");
    public static final Identifier CLIENT_FILM_SAVED_SYNC = Identifier.of("bbs_together", "c_film_saved_sync");
    public static final Identifier SERVER_UNDO_SYNC = Identifier.of("bbs_together", "s_undo_sync");
    public static final Identifier CLIENT_UNDO_REJECTED = Identifier.of("bbs_together", "c_undo_rejected");
    public static final Identifier CLIENT_FILM_DATA_SYNC = Identifier.of("bbs_together", "c_film_data_sync");
    public static final Identifier CLIENT_FILM_LIST_CHANGED = Identifier.of("bbs_together", "c_film_list_changed");
    public static final Identifier CLIENT_ASSETS_CHANGED = Identifier.of("bbs_together", "c_assets_changed");
    public static final Identifier SERVER_FILM_LIST_CHANGED = Identifier.of("bbs_together", "s_film_list_changed");
    public static final Identifier CLIENT_FILM_DELETED = Identifier.of("bbs_together", "c_film_deleted");
    public static final Identifier SERVER_FILM_DELETED = Identifier.of("bbs_together", "s_film_deleted");
    public static final Identifier CLIENT_FILM_RENAMED = Identifier.of("bbs_together", "c_film_renamed");
    public static final Identifier SERVER_FILM_RENAMED = Identifier.of("bbs_together", "s_film_renamed");
    public static final Identifier SERVER_PLAYER_COLOR = Identifier.of("bbs_together", "s_player_color");
    public static final Identifier SERVER_CURSOR_POSITION = Identifier.of("bbs_together", "s_cursor_position");
    public static final Identifier SERVER_KEYFRAME_EDIT_FOCUS = Identifier.of("bbs_together", "s_keyframe_edit_focus");
    public static final Identifier SERVER_FILM_SELECTION = Identifier.of("bbs_together", "s_film_selection");
    public static final Identifier SERVER_REPLAY_SELECTION = Identifier.of("bbs_together", "s_replay_selection");
    public static final Identifier SERVER_REPLAY_FORM_LOCK = Identifier.of("bbs_together", "s_replay_form_lock");
    public static final Identifier SERVER_REPLAY_SWAP = Identifier.of("bbs_together", "s_replay_swap");
    public static final Identifier SERVER_ASSET_REQUEST = Identifier.of("bbs_together", "s_asset_request");
    public static final Identifier SERVER_ASSET_UPLOAD = Identifier.of("bbs_together", "s_asset_upload");
    public static final Identifier SERVER_HELLO = Identifier.of("bbs_together", "s_hello");
    public static final Identifier CLIENT_HELLO = Identifier.of("bbs_together", "c_hello");
    public static final Identifier CLIENT_SERVER_LIMITS = Identifier.of("bbs_together", "c_server_limits");
    /** Bumped to 4 for upload ACKs, 5 for inventory/send-reject receipts and 6 for automatic
     *  clip edit locks. Clients gate their receipt handling on this value. */
    public static final int PROTOCOL_VERSION = 6;
    /** Oldest client protocol this server talks to. Below this the client predates basic
     *  sync and the connection would only produce confusing partial behaviour; a warning is
     *  logged at hello rather than a kick. */
    public static final int MIN_SUPPORTED_PROTOCOL = 3;

    public static final Identifier SERVER_ASSET_RESYNC = Identifier.of("bbs_together", "s_asset_resync");
    public static final Identifier SERVER_FILM_SCREEN = Identifier.of("bbs_together", "s_film_screen");
    public static final Identifier SERVER_RECORDING_FINISHED = Identifier.of("bbs_together", "s_recording_finished");
    public static final Identifier SERVER_MASTER_DONE = Identifier.of("bbs_together", "s_master_done");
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
    public static final Identifier CLIENT_COMMIT_DIFF = Identifier.of("bbs_together", "c_commit_diff");
    public static final Identifier CLIENT_COMMIT_RENAMED = Identifier.of("bbs_together", "c_commit_renamed");
    public static final Identifier CLIENT_COMMIT_COLOR = Identifier.of("bbs_together", "c_commit_color");
    public static final Identifier CLIENT_COMMIT_SELECTIONS = Identifier.of("bbs_together", "c_commit_selections");
    public static final Identifier CLIENT_PLAYER_COMMIT_POSITIONS = Identifier.of("bbs_together", "c_player_commit_positions");
    public static final Identifier CLIENT_COMMIT_REJECTED = Identifier.of("bbs_together", "c_commit_rejected");
    public static final Identifier CLIENT_COMMIT_HEAD = Identifier.of("bbs_together", "c_commit_head");
    private static final ConcurrentHashMap<UUID, CompressedServerPacketCrusher> playerCrushers = new ConcurrentHashMap();
    private static final LinkedHashMap<UUID, Integer> playerReplaySelections = new LinkedHashMap();
    private static final ConcurrentHashMap<UUID, String> playerEditingFilm = new ConcurrentHashMap();
    private static final ConcurrentHashMap<UUID, String> lastBranchStateSent = new ConcurrentHashMap();
    private static final ConcurrentHashMap<UUID, Long> lastBranchStateAt = new ConcurrentHashMap();
    private static final ConcurrentHashMap<UUID, String> playerInFilmScreen = new ConcurrentHashMap();
    private static final ConcurrentHashMap<UUID, Integer> playerColors = new ConcurrentHashMap();
    private static final Set<String> deletedFilmIds = Collections.synchronizedSet(new HashSet());
    /** Upper bounds for the two server caches; without them they grow for the whole uptime.
     *  Film snapshots hold a full serialized film per film+branch, so keep the bound small. */
    private static final int FILM_SNAPSHOT_CACHE_MAX = 32;
    private static final int ASSET_HASH_CACHE_MAX = 20000;
    /** Access-order LRU: a snapshot that is asked for stays, the least recently used is evicted. */
    private static final Map<String, MapType> lastSavedFilmSnapshots = Collections.synchronizedMap(
        new LinkedHashMap<String, MapType>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, MapType> eldest) {
                return size() > FILM_SNAPSHOT_CACHE_MAX;
            }
        });
    private static final ConcurrentHashMap<UUID, CursorData> playerCursors = new ConcurrentHashMap();
    private static final ConcurrentHashMap<UUID, CommitSelection> playerCommitSelections = new ConcurrentHashMap();
    private static final ConcurrentHashMap<UUID, FormLockData> playerFormLocks = new ConcurrentHashMap();
    private static final ConcurrentHashMap<UUID, Object> pendingStopPlayers = new ConcurrentHashMap();
    private static final ConcurrentHashMap<Integer, MapType> pendingReplayData = new ConcurrentHashMap();
    private static volatile String pendingFilmId = null;
    private static volatile UUID masterPlayerUUID = null;
    private static final ConcurrentHashMap<UUID, LinkedBlockingQueue<AssetSendTask>> assetSendQueues = new ConcurrentHashMap();
    private static final ConcurrentHashMap<UUID, Boolean> recordingPlayers = new ConcurrentHashMap();
    private static final ConcurrentHashMap<UUID, AtomicBoolean> assetDrainActive = new ConcurrentHashMap();
    private static final ConcurrentHashMap<UUID, Boolean> playerReceivePush = new ConcurrentHashMap();
    private static final ConcurrentHashMap<UUID, Map<String, String>> playerOwnedAssets = new ConcurrentHashMap();
    /** Protocol version each player announced in its hello, used to gate new receipts. */
    private static final ConcurrentHashMap<UUID, Integer> playerProtocols = new ConcurrentHashMap();
    private static final ConcurrentHashMap<String, Object> filmMergeLocks = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, AtomicBoolean> filmSaveDirty = new ConcurrentHashMap();
    private static final ConcurrentHashMap<String, ScheduledFuture<?>> filmSaveTasks = new ConcurrentHashMap();
    private static final ConcurrentHashMap<String, Long> filmSaveFirstDirty = new ConcurrentHashMap();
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

    /** Access-order LRU so hashed paths of deleted assets do not pin memory forever. */
    private static final Map<String, HashCacheEntry> assetHashCache = Collections.synchronizedMap(
        new LinkedHashMap<String, HashCacheEntry>(1024, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, HashCacheEntry> eldest) {
                return size() > ASSET_HASH_CACHE_MAX;
            }
        });
    private static final AtomicLong assetBytesSent = new AtomicLong();
    private static final AtomicLong assetTasksSent = new AtomicLong();
    private static final AtomicLong assetRequestsSeen = new AtomicLong();
    private static final AtomicLong assetPendingDropped = new AtomicLong();
    private static final ConcurrentHashMap<String, String> pendingAssetHints = new ConcurrentHashMap();
    private static final AtomicBoolean assetHintPending = new AtomicBoolean(false);
    private static final ScheduledExecutorService ASSET_CHANGE_SCHEDULER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "BBSTogether-AssetChangePing");
        t.setDaemon(true);
        return t;
    });
    /** Shared I/O pool for manifest/inventory/request work: a bounded pool, never one thread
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
        new ThreadPoolExecutor.DiscardPolicy()
    );
    /** Film parse/merge/save work runs here so the server thread only swaps references and
     *  broadcasts. Single-threaded: two saves of the same film+branch must not interleave
     *  (filmMergeLocks is the per-key refinement, this pool keeps disk writes ordered). */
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
    private static final ConcurrentHashMap<UUID, Long> uploadRejectNoticeAt = new ConcurrentHashMap();
    private static final ConcurrentHashMap<UUID, Long> manifestQueryAt = new ConcurrentHashMap();
    private static final ConcurrentHashMap<UUID, Long> behaviorReportAt = new ConcurrentHashMap();
    private static final int ASSET_QUEUE_MAX = 4096;
    public static final int COMMIT_REJECTED_NO_CHANGE = 0;
    public static final int COMMIT_REJECTED_NO_FILM = 1;
    private static final Map<UUID, Map<String, PendingUpload>> pendingUploadAggregates = new ConcurrentHashMap<UUID, Map<String, PendingUpload>>();
    private static final long UPLOAD_AGGREGATE_WINDOW_MS = 3000L;

    public static long maxAssetBytes() {
        return 0x80000000L;
    }

    public static long syncMaxBytes() {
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

    public static void sendFilmBranchState(MinecraftServer server, ServerPlayerEntity player, String filmId) {
        if (filmId == null || filmId.isEmpty()) {
            return;
        }
        String branch = FilmBranchStore.branchOf(filmId, player.getUuid());
        MapType data = FilmBranchStore.workingData(filmId, branch);

        TogetherServerNetwork.sendFilmBranchStateTo(server, player, filmId, branch, data);
        TogetherServerNetwork.markBranchStateDelivered(player, filmId, branch);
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
    public static void markBranchStateDelivered(ServerPlayerEntity player, String filmId, String branch) {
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
        TogetherServerNetwork.crusherFor(player).sendGuarded((PlayerEntity)player, CLIENT_FILM_BRANCH_STATE, (BaseType)data, outBuf -> {
            outBuf.writeString(filmId);
            outBuf.writeString(branch == null ? "" : branch);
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
        TogetherServerNetwork.markBranchStateDelivered(player, filmId, branch);
    }

    private static String sha1OfPathCached(Path path, File file) throws IOException {
        long mtime = Files.getLastModifiedTime(path, new LinkOption[0]).toMillis();
        long size = file.length();
        HashCacheEntry e = assetHashCache.get(path.toString());
        if (e != null && e.mtime == mtime && e.size == size) {
            return e.sha1;
        }
        String sha1 = TogetherServerNetwork.sha1OfPath(path);
        assetHashCache.put(path.toString(), new HashCacheEntry(mtime, size, sha1));
        return sha1;
    }

    private static void cacheAssetHash(Path path, long mtime, long size, String sha1) {
        if (sha1 == null || sha1.isEmpty()) {
            return;
        }
        assetHashCache.put(path.toString(), new HashCacheEntry(mtime, size, sha1));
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
        TogetherServerNetworking.register((Identifier)SERVER_PLAYER_COLOR, (server, player, handler, buf, resp) -> TogetherServerNetwork.handlePlayerColor(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_CURSOR_POSITION, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleCursorPosition(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_KEYFRAME_EDIT_FOCUS, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleKeyframeEditFocus(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_FILM_SELECTION, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleFilmSelection(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_REPLAY_SELECTION, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleReplaySelection(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_REPLAY_FORM_LOCK, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleReplayFormLock(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_REPLAY_SWAP, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleReplaySwap(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_ASSET_REQUEST, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleAssetRequest(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_ASSET_UPLOAD, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleAssetUpload(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_HELLO, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleHello(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_ASSET_RESYNC, (server, player, handler, buf, resp) -> {
            long now = System.currentTimeMillis();
            Long previous = manifestQueryAt.put(player.getUuid(), now);

            if (previous != null && now - previous < 1000L) {
                return;
            }

            long clientVersion = buf.readableBytes() >= 8 ? buf.readLong() : 0L;
            TogetherServerNetwork.sendAssetManifest(server, player, clientVersion);
        });
        TogetherServerNetworking.register((Identifier)SERVER_SYNC_PREF, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleSyncPref(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_ASSET_REPORT, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleAssetReport(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_ASSET_REPORT_DELTA, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleAssetReportDelta(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_FILM_INVENTORY, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleFilmInventory(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_FILM_SCREEN, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleFilmScreen(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_RECORDING_FINISHED, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleRecordingFinished(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_MASTER_DONE, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleMasterRecordingDone(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_FILM_DATA_SYNC, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleFilmDataSync(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_UNDO_SYNC, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleUndoSync(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_FILM_SAVE_SYNC, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleFilmSaveSync(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_FILM_LIST_CHANGED, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleFilmListChanged(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_FILM_DELETED, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleFilmDeleted(server, player, buf));
        TogetherServerNetworking.register((Identifier)SERVER_FILM_RENAMED, (server, player, handler, buf, resp) -> TogetherServerNetwork.handleFilmRenamed(server, player, buf));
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
            TogetherServerNetwork.sweepUploadAggregates(server);
            CoopSessionManager.sweep(server);
        });
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public static void reset() {
        ASSET_IO_EXECUTOR.getQueue().clear();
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
        FilmCommitStore.unload();
        FilmBranchStore.unload();
        LinkedHashMap<UUID, Integer> linkedHashMap = playerReplaySelections;
        LinkedHashMap<UUID, Integer> linkedHashMap2 = linkedHashMap;
        synchronized (linkedHashMap2) {
            playerReplaySelections.clear();
        }
        recordingPlayers.clear();
        pendingStopPlayers.clear();
        pendingReplayData.clear();
        pendingFilmId = null;
        masterPlayerUUID = null;
        playerReceivePush.clear();
        playerOwnedAssets.clear();
        for (ScheduledFuture<?> task : filmSaveTasks.values()) {
            task.cancel(false);
        }
        filmSaveTasks.clear();
        filmSaveFirstDirty.clear();
        filmSaveDirty.clear();
        assetChangePingPending.set(false);
        for (LinkedBlockingQueue linkedBlockingQueue : assetSendQueues.values()) {
            linkedBlockingQueue.clear();
        }
        assetSendQueues.clear();
        assetDrainActive.clear();
        pendingAssetHints.clear();
        assetHintPending.set(false);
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
                LinkedBlockingQueue<AssetSendTask> q = assetSendQueues.get(p.getUuid());
                if (q == null || (n = q.size()) <= 0) continue;
                anyQueue = true;
                queued += n;
                Text state = Text.translatable(assetDrainActive.containsKey(p.getUuid()) ? "bbs_together.diag.player.sending" : "bbs_together.diag.player.idle");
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

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public static void clearPlayerState(ServerPlayerEntity player, MinecraftServer server) {
        try {
            LinkedHashMap<UUID, Integer> linkedHashMap;
            TogetherServerNetwork.flushUploadAggregates(player, true);
            UUID uuid = player.getUuid();
            CoopSessionManager.onDisconnect(uuid, server);
            ClipLockGuard.forgetPlayer(server, uuid);
            LinkedHashMap<UUID, Integer> linkedHashMap2 = linkedHashMap = playerReplaySelections;
            synchronized (linkedHashMap2) {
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
            behaviorReportAt.remove(uuid);
            String goneScreenFilm = playerInFilmScreen.remove(uuid);
            playerReceivePush.remove(uuid);
            playerOwnedAssets.remove(uuid);
            playerProtocols.remove(uuid);
            lastBranchStateSent.remove(uuid);
            lastBranchStateAt.remove(uuid);
            LinkedBlockingQueue<AssetSendTask> pendingAssets = assetSendQueues.remove(uuid);
            if (pendingAssets != null) {
                pendingAssets.clear();
            }
            assetDrainActive.remove(uuid);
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
                if (formLock != null) {
                    TogetherServerNetwork.broadcastReplayFormLocks(server, formLock.filmId);
                }
            }
        }
        catch (Exception e) {
            LOGGER.warn("e", e);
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
                    ClipLockGuard.forgetPlayer(server, leaver);
                    TogetherServerNetwork.broadcastFilmSelections(server);
                    TogetherServerNetwork.together_broadcastCursorSnapshot(server, clearFilmId);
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
                lastBranchStateSent.remove(player.getUuid());
                lastBranchStateAt.remove(player.getUuid());
                CommitSelection gone = playerCommitSelections.remove(player.getUuid());
                if (gone != null) {
                    TogetherServerNetwork.broadcastCommitSelections(server, gone.filmId);
                }
                if (goneFilm != null) {
                    TogetherServerNetwork.broadcastPlayerCommitPositions(server, goneFilm);
                }
            } else {
                playerEditingFilm.put(player.getUuid(), filmId);
                /* The manager load that just opened this film may already have delivered the
                 * branch content; only refresh the branch label and commit graph then. */
                TogetherServerNetwork.syncFilmBranchState(server, player, filmId);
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

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public static void broadcastReplaySelections(MinecraftServer server, String filmId) {
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeBoolean(false);
            buf.writeString(filmId);
            AbstractMap abstractMap = playerReplaySelections;
            ArrayList<Map.Entry<UUID, Integer>> replayEntries = new ArrayList<Map.Entry<UUID, Integer>>();
            AbstractMap abstractMap2 = abstractMap;
            synchronized (abstractMap2) {
                for (Map.Entry<UUID, Integer> entry : playerReplaySelections.entrySet()) {
                    if (!filmId.isEmpty() && !TogetherServerNetwork.sameBranch(filmId, p.getUuid(), entry.getKey())) continue;
                    replayEntries.add(entry);
                }
            }
            buf.writeInt(replayEntries.size());
            for (Map.Entry entry : replayEntries) {
                buf.writeUuid((UUID)entry.getKey());
                buf.writeInt(((Integer)entry.getValue()).intValue());
            }
            abstractMap2 = abstractMap = playerColors;
            synchronized (abstractMap2) {
                buf.writeInt(playerColors.size());
                for (Map.Entry<UUID, Integer> entry : playerColors.entrySet()) {
                    buf.writeUuid(entry.getKey());
                    buf.writeInt(entry.getValue().intValue());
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

    public static void broadcastReplayFormLocks(MinecraftServer server, String filmId) {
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

    private static void handleReplaySwap(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        String filmId = buf.readString();
        int from = buf.readInt();
        int to = buf.readInt();
        server.execute(() -> {
            for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
                if (p == player || !TogetherServerNetwork.sameBranch(filmId, player, p)) continue;
                PacketByteBuf outBuf = PacketByteBufs.create();
                outBuf.writeString(filmId);
                outBuf.writeInt(from);
                outBuf.writeInt(to);
                TogetherServerNetworking.send((ServerPlayerEntity)p, (Identifier)CLIENT_REPLAY_SWAP, (PacketByteBuf)outBuf);
            }
        });
    }

    public static void sendAssetManifest(MinecraftServer server, ServerPlayerEntity player) {
        TogetherServerNetwork.sendAssetManifest(server, player, 0L);
    }

    public static void sendAssetManifest(MinecraftServer server, ServerPlayerEntity player, long clientVersion) {
        File assetsFolder = BBSMod.getAssetsFolder();
        if (assetsFolder == null) {
            return;
        }
        if (!assetsFolder.exists()) {
            assetsFolder.mkdirs();
        }
        File assetsRoot = assetsFolder;
        final Path assetsPath = assetsFolder.toPath();
        ASSET_IO_EXECUTOR.execute(() -> {
            try {
                final MapType manifest = new MapType();
                final StringBuilder fingerprint = new StringBuilder();
                long syncMaxBytes = TogetherServerNetwork.syncMaxBytes();
                if (assetsRoot.exists()) {
                    Files.walkFileTree(assetsPath, (FileVisitor<? super Path>)new SimpleFileVisitor<Path>(){
                        @Override
                        public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                            if (!attrs.isRegularFile()) {
                                return FileVisitResult.CONTINUE;
                            }
                            String relativePath = assetsPath.relativize(file).toString().replace(File.separator, "/");
                            if (AssetPaths.isTransferTemp(relativePath)) {
                                return FileVisitResult.CONTINUE;
                            }
                            String modelId = ModelPathUtils.extractModelId(relativePath);

                            if (modelId != null && AssetTombstones.isTombstoned(modelId)) {
                                return FileVisitResult.CONTINUE;
                            }
                            String sha1 = TogetherServerNetwork.sha1OfPathCached(file, file.toFile());
                            String entry = sha1 + ":" + file.toFile().length() + ":" + attrs.lastModifiedTime().toMillis();
                            manifest.putString(relativePath, entry);
                            fingerprint.append(relativePath).append('=').append(entry).append('\n');
                            return FileVisitResult.CONTINUE;
                        }
                    });
                }
                long version = TogetherServerNetwork.fingerprintVersion(fingerprint.toString());
                boolean unchanged = clientVersion != 0L && clientVersion == version;
                server.execute(() -> {
                    MapType payload = unchanged ? new MapType() : manifest;
                    TogetherServerNetwork.crusherFor(player).sendGuarded((PlayerEntity)player, CLIENT_ASSET_MANIFEST, (BaseType)payload, outBuf -> {
                        outBuf.writeBoolean(unchanged);
                        outBuf.writeLong(version);
                    });
                });
            }
            catch (Exception e) {
                LOGGER.warn("e", e);
            }
        });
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
            LOGGER.warn("e", e);
        }
    }

    private static void handleAssetRequest(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        int count = Math.min(buf.readInt(), 4096);
        ArrayList<String> paths = new ArrayList<String>();
        for (int i = 0; i < count; ++i) {
            paths.add(buf.readString());
        }
        assetRequestsSeen.addAndGet(paths.size());
        ASSET_IO_EXECUTOR.execute(() -> {
            File assetsFolder = BBSMod.getAssetsFolder();
            ArrayList<String> sent = new ArrayList<>();

            for (String relativePath : paths) {
                long syncMax;
                File file;
                if (!AssetPaths.isPublishable(relativePath) || (file = AssetPaths.resolveExistingFile(assetsFolder, relativePath)) == null || file.length() > TogetherServerNetwork.maxAssetBytes() || file.length() == 0L || (syncMax = TogetherServerNetwork.syncMaxBytes()) > 0L && file.length() > syncMax) continue;
                String sha1 = "";
                try {
                    sha1 = TogetherServerNetwork.sha1OfPathCached(file.toPath(), file);
                }
                catch (Exception exception) {
                    // empty catch block
                }
                sent.add(relativePath);
                TogetherServerNetwork.enqueueAssetSend(server, player, new AssetSendTask(relativePath, file, file.length(), sha1, false));
            }

            TogetherServerNetwork.recordDownloadBehavior(player, sent);
        });
    }

    /** Maps an asset path to the content domain that must also allow the write. */
    private static BbsOpDomain assetContentDomain(String relativePath) {
        if (relativePath == null) {
            return null;
        }
        if (relativePath.startsWith("models/")) {
            return BbsOpDomain.MODEL_EDITOR;
        }
        if (relativePath.startsWith("textures/")) {
            return BbsOpDomain.TEXTURES;
        }
        if (relativePath.startsWith("audio/")) {
            return BbsOpDomain.AUDIO;
        }
        if (relativePath.startsWith("particles/")) {
            return BbsOpDomain.PARTICLES;
        }

        return null;
    }

    private static void noticeUploadRejected(MinecraftServer server, ServerPlayerEntity player) {        long now = System.currentTimeMillis();
        /* Account-level rejection: no path is known yet, so ack with an empty path. Clients
         * waiting on any upload ack fail fast instead of timing out after 60 s. */
        TogetherServerNetwork.ackAssetUpload(server, player, "", "", false, "no_permission");
        Long last = uploadRejectNoticeAt.get(player.getUuid());
        if (last != null && now - last < 30000L) {
            return;
        }
        uploadRejectNoticeAt.put(player.getUuid(), now);
        server.execute(() -> player.sendMessage(Text.translatable("bbs_together.sync.upload.rejected"), false));
    }

    /** The protocol version a player announced, or 0 if it has not said hello yet. */
    private static int clientProtocol(ServerPlayerEntity player) {
        Integer version = playerProtocols.get(player.getUuid());
        return version == null ? 0 : version;
    }

    /** True when the player's client understands the phase-1 receipts (protocol 5+). */
    private static boolean supportsSyncReceipts(ServerPlayerEntity player) {
        return TogetherServerNetwork.clientProtocol(player) >= 5;
    }

    /** Tell an uploader the terminal fate of one uploaded file. Sent after the bytes are on
     *  disk (ok) or after a rejection that will never succeed on retry (not ok). Best-effort:
     *  a dropped receipt only costs the client a timeout, never a corrupted file. */
    private static void ackAssetUpload(MinecraftServer server, ServerPlayerEntity uploader, String relativePath, String sha1, boolean ok, String code) {
        if (uploader == null) {
            return;
        }
        String path = relativePath == null ? "" : relativePath;
        String hash = sha1 == null ? "" : sha1;
        String reason = code == null ? "" : code;
        server.execute(() -> {
            if (server.getPlayerManager().getPlayer(uploader.getUuid()) == null) {
                return;
            }
            try {
                TogetherServerNetwork.crusherFor(uploader).sendGuarded((PlayerEntity)uploader, CLIENT_ASSET_UPLOAD_ACK, new byte[0], out -> {
                    out.writeString(path, 512);
                    out.writeString(hash, 64);
                    out.writeBoolean(ok);
                    out.writeString(reason, 64);
                });
            }
            catch (Exception e) {
                LOGGER.warn("e", e);
            }
        });
    }

    /** Acknowledge an inventory/report packet so the client knows the server ingested it and
     *  can advance its "already reported" state. kind 0 = asset report, 1 = film inventory. */
    private static void ackInventoryReport(MinecraftServer server, ServerPlayerEntity player, long reportId, int kind, int entries) {
        if (reportId == 0L || player == null || !TogetherServerNetwork.supportsSyncReceipts(player)) {
            return;
        }
        server.execute(() -> {
            if (server.getPlayerManager().getPlayer(player.getUuid()) == null) {
                return;
            }
            try {
                TogetherServerNetwork.crusherFor(player).sendGuarded((PlayerEntity)player, CLIENT_ASSET_INVENTORY_ACK, new byte[0], out -> {
                    out.writeLong(reportId);
                    out.writeByte(kind);
                    out.writeInt(entries);
                });
            }
            catch (Exception e) {
                LOGGER.warn("e", e);
            }
        });
    }

    /** Tell a client that one requested asset push was dropped (e.g. queue full) so it can back
     *  off instead of assuming the file is on its way. */
    private static void rejectAssetSend(MinecraftServer server, ServerPlayerEntity player, String relativePath, String reason) {
        if (player == null || !TogetherServerNetwork.supportsSyncReceipts(player)) {
            return;
        }
        String path = relativePath == null ? "" : relativePath;
        String code = reason == null ? "" : reason;
        server.execute(() -> {
            if (server.getPlayerManager().getPlayer(player.getUuid()) == null) {
                return;
            }
            try {
                TogetherServerNetwork.crusherFor(player).sendGuarded((PlayerEntity)player, CLIENT_ASSET_REJECTED, new byte[0], out -> {
                    out.writeString(path, 512);
                    out.writeString(code, 32);
                });
            }
            catch (Exception e) {
                LOGGER.warn("e", e);
            }
        });
    }

    private static void handleAssetUpload(MinecraftServer server, ServerPlayerEntity uploader, PacketByteBuf buf) {
        if (!BbsOpManager.isAllowed(uploader, BbsOpDomain.UPLOAD)) {
            TogetherServerNetwork.noticeUploadRejected(server, uploader);
            return;
        }
        TogetherServerNetwork.crusherFor(uploader).receive(buf, (bytes, sourceBuf) -> {
            int headerSize = sourceBuf.readableBytes();

            if (headerSize < 0 || headerSize > 1024 * 1024) {
                return;
            }

            byte[] header = new byte[headerSize];
            sourceBuf.readBytes(header);
            ASSET_WRITE_EXECUTOR.execute(() -> {
            PacketByteBuf packetByteBuf = PacketByteBufs.create();
            packetByteBuf.writeBytes(header);
            block19: {
                int seqTotal;
                String relativePath = packetByteBuf.readString();
                BbsOpDomain contentDomain = assetContentDomain(relativePath);

                if (contentDomain != null && !BbsOpManager.isAllowed(uploader, contentDomain)) {
                    TogetherServerNetwork.ackAssetUpload(server, uploader, relativePath, "", false, "no_permission");
                    return;
                }
                int seq = packetByteBuf.readableBytes() >= 4 ? packetByteBuf.readInt() : 0;
                int n = seqTotal = packetByteBuf.readableBytes() >= 4 ? packetByteBuf.readInt() : 1;
                long totalSize = packetByteBuf.readableBytes() >= 8 ? packetByteBuf.readLong() : (bytes == null ? 0L : (long)bytes.length);
                String sha1 = packetByteBuf.readableBytes() > 0 ? packetByteBuf.readString() : "";
                long uploadMtime = packetByteBuf.readableBytes() >= 8 ? packetByteBuf.readLong() : 0L;
                /* CAS token from new clients: the server mtime the content was based on.
                 * Old clients omit it (0) and keep the legacy behaviour. */
                long baseMtime = packetByteBuf.readableBytes() >= 8 ? packetByteBuf.readLong() : 0L;
                long receivedAt = System.currentTimeMillis();
                if (uploadMtime <= 0L || uploadMtime > receivedAt + 60000L) {
                    uploadMtime = receivedAt;
                }
                if (relativePath.contains("..") || relativePath.startsWith("/")) {
                    TogetherServerNetwork.ackAssetUpload(server, uploader, relativePath, "", false, "bad_path");
                    return;
                }
                if (seqTotal < 1 || seqTotal > 4096 || seq < 0 || seq >= seqTotal) {
                    TogetherServerNetwork.ackAssetUpload(server, uploader, relativePath, "", false, "bad_seq");
                    return;
                }
                if (bytes == null || totalSize > TogetherServerNetwork.maxAssetBytes()) {
                    TogetherServerNetwork.ackAssetUpload(server, uploader, relativePath, sha1, false, "too_large");
                    return;
                }
                long uploadSyncMax = TogetherServerNetwork.syncMaxBytes();
                if (uploadSyncMax > 0L && totalSize > uploadSyncMax) {
                    TogetherServerNetwork.ackAssetUpload(server, uploader, relativePath, sha1, false, "too_large");
                    return;
                }
                File assetsFolder = BBSMod.getAssetsFolder();
                if (assetsFolder == null) {
                    TogetherServerNetwork.ackAssetUpload(server, uploader, relativePath, sha1, false, "no_assets");
                    return;
                }
                String uploadModelId = ModelPathUtils.extractModelId(relativePath);
                if (uploadModelId != null && TogetherServerNetwork.isModelTombstoned(uploadModelId)) {
                    LOGGER.warn("[BBSTogether] Ignored upload of recently deleted model " + uploadModelId + " from " + PlayerCompat.name(uploader.getGameProfile()));
                    TogetherServerNetwork.ackAssetUpload(server, uploader, relativePath, sha1, false, "deleted");
                    return;
                }
                if (uploadModelId != null && !AssetLockManager.canEdit(uploader.getUuid(), AssetLockType.MODEL, uploadModelId)) {
                    AssetLockManager.notifyLocked(server, uploader, AssetLockType.MODEL);
                    TogetherServerNetwork.ackAssetUpload(server, uploader, relativePath, sha1, false, "locked");
                    return;
                }
                Path target = AssetPaths.resolveSafe(assetsFolder, relativePath);
                if (target == null || target.getParent() == null) {
                    TogetherServerNetwork.ackAssetUpload(server, uploader, relativePath, sha1, false, "bad_path");
                    return;
                }
                if (!TogetherServerNetwork.uploadBaseMatches(target, baseMtime)) {
                    LOGGER.warn("[BBS Assets] Upload rejected (stale base): " + relativePath);
                    TogetherServerNetwork.ackAssetUpload(server, uploader, relativePath, sha1, false, "stale_base");
                    TogetherServerNetwork.sendAssetManifest(server, uploader);
                    return;
                }
                try {
                    boolean changed;
                    String existingSha1;
                    TransferLog.ingressBegin();
                    long ingressWait = AssetIngressBudget.reserve(bytes.length);
                    if (ingressWait > 0L) {
                        try {
                            TimeUnit.NANOSECONDS.sleep(ingressWait);
                        }
                        catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            TogetherServerNetwork.ackAssetUpload(server, uploader, relativePath, sha1, false, "interrupted");
                            return;
                        }
                    }
                    Files.createDirectories(target.getParent(), new FileAttribute[0]);
                    long stampMtime = uploadMtime > 0L ? uploadMtime : System.currentTimeMillis();
                    if (seqTotal > 1) {
                        Path tmp = target.resolveSibling(target.getFileName().toString() + "." + uploader.getUuid() + ".bbsup");
                        if (seq == 0) {
                            Files.write(tmp, bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
                        } else {
                            if (!Files.isRegularFile(tmp)) {
                                TogetherServerNetwork.ackAssetUpload(server, uploader, relativePath, sha1, false, "missing_part");
                                return;
                            }
                            Files.write(tmp, bytes, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                        }
                        long received = Files.size(tmp);
                        if ((totalSize > 0 && received > totalSize) || (uploadSyncMax > 0 && received > uploadSyncMax)) {
                            Files.deleteIfExists(tmp);
                            TogetherServerNetwork.ackAssetUpload(server, uploader, relativePath, sha1, false, "too_large");
                            return;
                        }
                        if (seq < seqTotal - 1) {
                            return;
                        }
                        if (totalSize > 0 && received != totalSize) {
                            Files.deleteIfExists(tmp);
                            TogetherServerNetwork.ackAssetUpload(server, uploader, relativePath, sha1, false, "incomplete");
                            return;
                        }
                        String actual = TogetherServerNetwork.sha1OfPath(tmp);
                        if (!sha1.isEmpty() && !actual.equalsIgnoreCase(sha1)) {
                            Files.deleteIfExists(tmp);
                            LOGGER.warn("[BBS Assets] Upload rejected (sha1 mismatch): " + relativePath);
                            TogetherServerNetwork.ackAssetUpload(server, uploader, relativePath, sha1, false, "sha_mismatch");
                            return;
                        }
                        if (!TogetherServerNetwork.uploadBaseMatches(target, baseMtime)) {
                            Files.deleteIfExists(tmp);
                            LOGGER.warn("[BBS Assets] Upload rejected (stale base at final slice): " + relativePath);
                            TogetherServerNetwork.ackAssetUpload(server, uploader, relativePath, sha1, false, "stale_base");
                            TogetherServerNetwork.sendAssetManifest(server, uploader);
                            return;
                        }
                        TogetherServerNetwork.moveAtomically(tmp, target);
                        try {
                            Files.setLastModifiedTime(target, FileTime.fromMillis(stampMtime));
                        }
                        catch (Exception stamp) {
                            // empty catch block
                        }
                        TogetherServerNetwork.finalizeUpload(server, uploader, relativePath, target, totalSize, actual, true);
                        break block19;
                    }
                    String actual = TogetherServerNetwork.sha1OfBytes(bytes);
                    if (!sha1.isEmpty() && !actual.equalsIgnoreCase(sha1)) {
                        LOGGER.warn("[BBS Assets] Upload rejected (sha1 mismatch): " + relativePath);
                        TogetherServerNetwork.ackAssetUpload(server, uploader, relativePath, sha1, false, "sha_mismatch");
                        return;
                    }
                    String string = existingSha1 = Files.exists(target, new LinkOption[0]) ? TogetherServerNetwork.sha1OfPathCached(target, target.toFile()) : null;
                    changed = existingSha1 == null || !existingSha1.equalsIgnoreCase(actual);
                    if (changed) {
                        if (!TogetherServerNetwork.uploadBaseMatches(target, baseMtime)) {
                            LOGGER.warn("[BBS Assets] Upload rejected (stale base): " + relativePath);
                            TogetherServerNetwork.ackAssetUpload(server, uploader, relativePath, sha1, false, "stale_base");
                            TogetherServerNetwork.sendAssetManifest(server, uploader);
                            return;
                        }
                        Path tmp = target.resolveSibling(target.getFileName().toString() + "." + uploader.getUuid() + ".bbsuptmp");
                        Files.write(tmp, bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
                        TogetherServerNetwork.moveAtomically(tmp, target);
                        try {
                            Files.setLastModifiedTime(target, FileTime.fromMillis(stampMtime));
                        }
                        catch (Exception exception) {
                            // empty catch block
                        }
                        TogetherServerNetwork.finalizeUpload(server, uploader, relativePath, target, totalSize, actual, true);
                        break block19;
                    }
                    TogetherServerNetwork.finalizeUpload(server, uploader, relativePath, target, totalSize, actual, false);
                }
                catch (Exception e) {
                    TogetherServerNetwork.ackAssetUpload(server, uploader, relativePath, sha1, false, "io_error");
                    LOGGER.warn("e", e);
                }
            }
            });
        });
    }

    private static void finalizeUpload(MinecraftServer server, ServerPlayerEntity uploader, String relativePath, Path target, long size, String sha1, boolean changed) {
        try {
            TogetherServerNetwork.cacheAssetHash(target, Files.getLastModifiedTime(target, new LinkOption[0]).toMillis(), target.toFile().length(), sha1);
        }
        catch (Exception exception) {
            // empty catch block
        }
        TransferLog.ingress(uploader.getUuid(), relativePath, size, changed);
        /* The bytes are on disk either way; an unchanged re-upload is still a success from the
         * client's point of view (idempotent retry after a lost ack). */
        TogetherServerNetwork.ackAssetUpload(server, uploader, relativePath, sha1, true, "");
        if (changed) {
            TogetherServerNetwork.recordUploadBehavior(uploader, relativePath, size);
        }
        if (!changed) {
            return;
        }
        TogetherServerNetwork.scheduleAssetsChangedPing(server, uploader);
        TogetherServerNetwork.queueAssetHint(server, uploader, relativePath, sha1, size);
    }

    public static void broadcastAssetsChanged(MinecraftServer server) {
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
            TogetherServerNetworking.send(player, CLIENT_ASSETS_CHANGED, PacketByteBufs.create());
        }
    }

    private static void queueAssetHint(MinecraftServer server, ServerPlayerEntity uploader, String relativePath, String sha1, long size) {
        if (sha1 == null || sha1.isEmpty() || relativePath == null) {
            return;
        }
        pendingAssetHints.put(relativePath, sha1 + ":" + size);
        if (!assetHintPending.compareAndSet(false, true)) {
            return;
        }
        UUID uploaderId = uploader.getUuid();
        ASSET_CHANGE_SCHEDULER.schedule(() -> {
            assetHintPending.set(false);
            HashMap<String, String> hints = new HashMap<String, String>(pendingAssetHints);
            pendingAssetHints.clear();
            if (hints.isEmpty()) {
                return;
            }
            try {
                server.execute(() -> {
                    File assetsFolder = BBSMod.getAssetsFolder();
                    for (ServerPlayerEntity other : server.getPlayerManager().getPlayerList()) {
                        Boolean pref;
                        if (other.getUuid().equals(uploaderId) || (pref = playerReceivePush.get(other.getUuid())) != null && !pref.booleanValue()) continue;
                        boolean hintCapable = TogetherServerNetworking.canSend((ServerPlayerEntity)other, (Identifier)CLIENT_ASSET_HINT);
                        Map<String, String> owned = playerOwnedAssets.get(other.getUuid());
                        MapType payload = new MapType();
                        for (Map.Entry e : hints.entrySet()) {
                            String entry = (String)e.getValue();
                            String hintSha1 = entry.substring(0, entry.indexOf(58));
                            if (owned != null && hintSha1.equalsIgnoreCase(owned.get(e.getKey()))) continue;
                            if (hintCapable) {
                                payload.putString((String)e.getKey(), entry);
                                continue;
                            }
                            File legacy = new File(assetsFolder, ((String)e.getKey()).replace("/", File.separator));
                            if (!legacy.isFile() || legacy.length() <= 0L) continue;
                            TogetherServerNetwork.enqueueAssetSend(server, other, new AssetSendTask((String)e.getKey(), legacy, legacy.length(), hintSha1, true));
                        }
                        if (!hintCapable || payload.keys().isEmpty()) continue;
                        TogetherServerNetwork.crusherFor(other).sendGuarded((PlayerEntity)other, CLIENT_ASSET_HINT, (BaseType)payload, null);
                    }
                });
            }
            catch (Exception exception) {
                // empty catch block
            }
        }, 2000L, TimeUnit.MILLISECONDS);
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
                        if (p.getUuid().equals(uploaderId)) continue;
                        TogetherServerNetworking.send((ServerPlayerEntity)p, (Identifier)CLIENT_ASSETS_CHANGED, (PacketByteBuf)PacketByteBufs.create());
                    }
                });
            }
            catch (Exception exception) {
                // empty catch block
            }
        }, 2000L, TimeUnit.MILLISECONDS);
    }

    private static void enqueueAssetSend(MinecraftServer server, ServerPlayerEntity player, AssetSendTask task) {
        UUID uuid = player.getUuid();
        LinkedBlockingQueue queue = assetSendQueues.computeIfAbsent(uuid, k -> new LinkedBlockingQueue());
        if (queue.size() >= 4096) {
            assetPendingDropped.incrementAndGet();
            TogetherServerNetwork.rejectAssetSend(server, player, task.relativePath, "queue_full");
            return;
        }
        queue.add(task);
        assetTasksSent.incrementAndGet();
        AtomicBoolean draining = assetDrainActive.computeIfAbsent(uuid, k -> new AtomicBoolean(false));
        if (draining.compareAndSet(false, true)) {
            Thread drainThread = new Thread(() -> {
                try {
                    while (true) {
                        LinkedBlockingQueue<AssetSendTask> q;
                        AssetSendTask t;
                        AssetSendTask assetSendTask = t = (q = assetSendQueues.get(uuid)) == null ? null : q.poll();
                        if (t == null) {
                            assetDrainActive.remove(uuid);
                            q = assetSendQueues.get(uuid);
                            if (q != null) {
                                if (q.isEmpty()) {
                                } else if (assetDrainActive.computeIfAbsent(uuid, k -> new AtomicBoolean(false)).compareAndSet(false, true)) continue;
                            }
                            break;
                        }
                        TogetherServerNetwork.sendTaskInBatches(server, player, t);
                    }
                }
                finally {
                    assetDrainActive.remove(uuid);
                }
            }, "BBSTogether-AssetDrain-" + String.valueOf(uuid));
            drainThread.setDaemon(true);
            drainThread.start();
        }
    }

    private static void sendTaskInBatches(MinecraftServer server, ServerPlayerEntity player, AssetSendTask task) {
        long interval = Math.max(0L, TogetherServerNetwork.sendIntervalMs());
        long batchBytes = Math.max(30720L, TogetherServerNetwork.sendBatchBytes());
        long size = task.size;
        if (size <= 0L) {
            return;
        }
        AssetEgressBudget.sync();
        int totalSlices = (int)Math.max(1L, (size + batchBytes - 1L) / batchBytes);
        int fTotal = totalSlices;
        long transferStartNs = TransferLog.begin("egress", player.getUuid(), task.relativePath, size);
        long transferBudgetWaitNs = 0L;
        /* Count what actually reached a socket: TransferLog.complete only runs for slices that
         * were written, so dead transfers stay visible to the ops tooling. */
        AtomicInteger finishedSlices = new AtomicInteger(0);
        AtomicInteger sentSlices = new AtomicInteger(0);
        AtomicBoolean settled = new AtomicBoolean(false);
        AtomicLong budgetWaitTotal = new AtomicLong(0L);
        try {
            for (int seq = 0; seq < totalSlices; ++seq) {
                int fSeq = seq;
                long budgetWaitNs = AssetEgressBudget.reserve((int)Math.min(batchBytes, size - (long)seq * batchBytes));
                transferBudgetWaitNs += Math.max(0L, budgetWaitNs);
                budgetWaitTotal.addAndGet(Math.max(0L, budgetWaitNs));
                if (budgetWaitNs > 0L) {
                    Thread.sleep(budgetWaitNs / 1000000L);
                }
                /* Read the slice on this (drain) thread: a 1 MiB file read on the server thread
                 * stalls every player for the duration of the read. */
                byte[] slice = TogetherServerNetwork.readSlice(task.file, (long)fSeq * batchBytes, (int)Math.min(batchBytes, size - (long)fSeq * batchBytes));
                long modified = task.file.lastModified();
                server.execute(() -> {
                    boolean sent = false;
                    try {
                        if (server.getPlayerManager().getPlayerList().contains(player) && slice != null) {
                            TogetherServerNetwork.crusherFor(player).sendGuarded((PlayerEntity)player, CLIENT_ASSET_FILE, slice, outBuf -> {
                                outBuf.writeString(task.relativePath);
                                outBuf.writeBoolean(task.isPush);
                                outBuf.writeInt(fSeq);
                                outBuf.writeInt(fTotal);
                                outBuf.writeLong(task.size);
                                outBuf.writeString(task.sha1 == null ? "" : task.sha1);
                                outBuf.writeLong(modified);
                            });
                            assetBytesSent.addAndGet(slice.length);
                            sent = true;
                        }
                    }
                    catch (Exception e) {
                        LOGGER.warn("e", e);
                    }
                    finally {
                        if (sent) {
                            sentSlices.incrementAndGet();
                        }
                        if (finishedSlices.incrementAndGet() >= fTotal && settled.compareAndSet(false, true)) {
                            if (sentSlices.get() >= fTotal) {
                                TransferLog.complete("egress", player.getUuid(), task.relativePath, size, transferStartNs, budgetWaitTotal.get());
                            }
                            else {
                                TransferLog.failed("egress", player.getUuid(), task.relativePath, size, transferStartNs, budgetWaitTotal.get(), new RuntimeException("sent " + sentSlices.get() + "/" + fTotal + " slices"));
                                TogetherServerNetwork.rejectAssetSend(server, player, task.relativePath, "send_failed");
                            }
                        }
                    }
                });
                if (seq >= totalSlices - 1 || interval <= 0L) continue;
                Thread.sleep(interval);
            }
        }
        catch (InterruptedException e) {
            if (settled.compareAndSet(false, true)) {
                TransferLog.failed("egress", player.getUuid(), task.relativePath, size, transferStartNs, transferBudgetWaitNs, e);
            }
            Thread.currentThread().interrupt();
        }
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
        List<String> path = new ArrayList<String>();
        path.add("camera");
        path.add(String.valueOf(index));
        byte[] data = DataStorageUtils.writeToBytes(clipData);
        for (Map.Entry<UUID, String> entry : playerEditingFilm.entrySet()) {
            if (!entry.getValue().equals(filmId)) continue;
            ServerPlayerEntity other = server.getPlayerManager().getPlayer(entry.getKey());
            if (other == null || !TogetherServerNetwork.playerBranch(filmId, other).equals(branch)) continue;
            TogetherServerNetwork.crusherFor(other).sendGuarded((PlayerEntity) other, CLIENT_FILM_DATA_SYNC, data, outBuf -> {
                outBuf.writeString(filmId);
                outBuf.writeString(branch);
                outBuf.writeInt(path.size());
                for (String s : path) {
                    outBuf.writeString(s);
                }
            });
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
                // empty catch block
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
            LOGGER.warn("e", e);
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
        LOGGER.warn("[BBSTogether] Flushed film saves: " + written + " written, " + dirty + " dirty, " + debounced + " debounced, " + cached + " cached, " + (System.currentTimeMillis() - started) + " ms");
    }

    private static void handleSyncPref(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        boolean receive = buf.readBoolean();
        server.execute(() -> playerReceivePush.put(player.getUuid(), receive));
    }

    private static void handleHello(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        int protocol = buf.isReadable(4) ? buf.readInt() : 0;
        playerProtocols.put(player.getUuid(), protocol);
        /* Both ends now know each other's protocol. A client older than 2.1 speaks protocol 0-2
         * and has no receipts at all; a client newer than this server depends on features this
         * server cannot provide. Either way the connection still runs in the common subset, but
         * we say so once so an admin can spot a mismatched deployment instead of chasing
         * silently missing sync. We do NOT disconnect: mod clients are lenient about unknown
         * channels, and a hard kick on every join is a worse failure than degraded receipts. */
        if (protocol > PROTOCOL_VERSION) {
            LOGGER.warn("[BBSTogether] Player " + player.getName().getString()
                + " speaks protocol " + protocol + ", newer than this server's " + PROTOCOL_VERSION
                + "; running in the common subset (some sync features may be unavailable).");
        }
        else if (protocol < MIN_SUPPORTED_PROTOCOL) {
            LOGGER.warn("[BBSTogether] Player " + player.getName().getString()
                + " speaks protocol " + protocol + ", older than the supported " + MIN_SUPPORTED_PROTOCOL
                + "; sync receipts are disabled for this player.");
        }
        PacketByteBuf limits = PacketByteBufs.create();
        limits.writeInt(TogetherSettings.getAssetSyncMaxMb());
        limits.writeInt(TogetherSettings.getCoopInviteSeconds());
        /* Limits first: the hello packet can immediately trigger the manifest query on the
         * client, and that query should already see the server's size ceiling. */
        TogetherServerNetworking.send(player, CLIENT_SERVER_LIMITS, limits);

        PacketByteBuf out = PacketByteBufs.create();
        out.writeInt(PROTOCOL_VERSION);
        out.writeInt(protocol);
        TogetherServerNetworking.send(player, CLIENT_HELLO, out);
    }

    private static void handleAssetReport(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        UUID playerId = player.getUuid();
        TogetherServerNetwork.crusherFor(player).receive(buf, (bytes, packetByteBuf) -> {
            long reportId = packetByteBuf != null && packetByteBuf.isReadable(8) ? packetByteBuf.readLong() : 0L;
            if (bytes == null) {
                return;
            }
            /* Deserializing on the netty thread blocks every player's networking for the
             * duration of the parse; hand it to the asset-io pool. */
            ASSET_IO_EXECUTOR.execute(() -> {
                HashMap<String, String> owned = null;
                try {
                    BaseType data = DataStorageUtils.readFromBytes((byte[])bytes);
                    if (!data.isMap()) {
                        return;
                    }
                    MapType report = data.asMap();
                    owned = new HashMap<String, String>();
                    for (String key : report.keys()) {
                        owned.put(key, report.getString(key));
                    }
                }
                catch (Exception e) {
                    LOGGER.warn("[BBSTogether] Malformed asset report player=" + playerId);
                    LOGGER.warn("e", e);
                    return;
                }
                HashMap<String, String> snapshot = owned;
                ServerPlayerEntity online = server.getPlayerManager().getPlayer(playerId);
                if (online == null) {
                    return;
                }
                server.execute(() -> playerOwnedAssets.put(playerId, snapshot));
                TogetherServerNetwork.ackInventoryReport(server, online, reportId, 0, snapshot.size());
            });
        });
    }

    private static void handleAssetReportDelta(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        UUID playerId = player.getUuid();
        TogetherServerNetwork.crusherFor(player).receive(buf, (bytes, packetByteBuf) -> {
            long reportId = packetByteBuf != null && packetByteBuf.isReadable(8) ? packetByteBuf.readLong() : 0L;
            if (bytes == null) {
                return;
            }
            ASSET_IO_EXECUTOR.execute(() -> {
                HashMap<String, String> updates;
                ArrayList<String> removals;
                try {
                    BaseType data = DataStorageUtils.readFromBytes((byte[])bytes);
                    if (!data.isMap()) {
                        return;
                    }
                    MapType report = data.asMap();
                    updates = new HashMap<String, String>();
                    removals = new ArrayList<String>();
                    for (String key : report.keys()) {
                        String sha1 = report.getString(key);
                        if (sha1 == null || sha1.isEmpty()) {
                            removals.add(key);
                            continue;
                        }
                        updates.put(key, sha1);
                    }
                }
                catch (Exception e) {
                    LOGGER.warn("[BBSTogether] Malformed asset delta player=" + playerId);
                    LOGGER.warn("e", e);
                    return;
                }
                HashMap<String, String> u = updates;
                ArrayList<String> r = removals;
                ServerPlayerEntity online = server.getPlayerManager().getPlayer(playerId);
                if (online == null) {
                    return;
                }
                server.execute(() -> {
                    Map owned = playerOwnedAssets.computeIfAbsent(playerId, k -> new HashMap());
                    owned.putAll(u);
                    for (String key : r) {
                        owned.remove(key);
                    }
                });
                TogetherServerNetwork.ackInventoryReport(server, online, reportId, 0, u.size());
            });
        });
    }

    private static void handleFilmInventory(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        UUID playerId = player.getUuid();
        TogetherServerNetwork.crusherFor(player).receive(buf, (bytes, packetByteBuf) -> {
            long reportId = packetByteBuf != null && packetByteBuf.isReadable(8) ? packetByteBuf.readLong() : 0L;
            if (bytes == null) {
                return;
            }
            ASSET_IO_EXECUTOR.execute(() -> {
                ArrayList<Object[]> pending = new ArrayList<Object[]>();
                MapType inventory;
                int filmCount;
                try {
                    BaseType data = DataStorageUtils.readFromBytes((byte[])bytes);
                    if (!data.isMap()) {
                        return;
                    }
                    inventory = data.asMap();
                    Collection keys = BBSMod.getFilms().getKeys();
                    filmCount = keys.size();
                    /* Do the whole scan (branch check, file stat, sha1, workingData) here on the
                     * asset-io thread and collect what needs pushing; one server task per film
                     * flooded the server thread when the library was large. */
                    for (String filmId : new ArrayList<String>(keys)) {
                        try {
                            String branch = FilmBranchStore.branchOf(filmId, playerId);
                            if (!FilmBranchStore.isDefault(filmId, branch)) {
                                continue;
                            }
                            File file = BBSMod.getFilms().getFile(filmId);
                            if (file == null || !file.isFile()) {
                                continue;
                            }
                            String serverSha1 = TogetherServerNetwork.sha1OfPathCached(file.toPath(), file);
                            String clientSha1 = inventory.has(filmId) ? inventory.getString(filmId) : "";
                            if (!clientSha1.isEmpty() && clientSha1.equalsIgnoreCase(serverSha1)) {
                                continue;
                            }
                            MapType filmData = FilmBranchStore.workingData(filmId, branch);
                            if (filmData == null) {
                                continue;
                            }
                            pending.add(new Object[]{filmId, branch, filmData});
                        }
                        catch (Exception e) {
                            LOGGER.warn("[BBSTogether] Film inventory skipped film=" + filmId);
                        }
                    }
                }
                catch (Exception e) {
                    LOGGER.warn("[BBSTogether] Malformed film inventory player=" + playerId);
                    LOGGER.warn("e", e);
                    return;
                }
                ServerPlayerEntity online = server.getPlayerManager().getPlayer(playerId);
                if (online == null) {
                    return;
                }
                server.execute(() -> {
                    for (Object[] row : pending) {
                        TogetherServerNetwork.broadcastFilmSavedToAll(server, online, (String)row[0], (String)row[1], (MapType)row[2]);
                    }
                });
                TogetherServerNetwork.ackInventoryReport(server, online, reportId, 1, filmCount);
            });
        });
    }

    private static String sha1OfBytes(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            digest.update(bytes);
            byte[] hash = digest.digest();
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                int v = b & 0xFF;
                if (v < 16) {
                    sb.append('0');
                }
                sb.append(Integer.toHexString(v));
            }
            return sb.toString();
        }
        catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-1 not available", e);
        }
    }

    private static void moveAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        }
        catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * Compare-and-swap on the server-side mtime. The server stamps uploaded files with the
     * client's edit time, so this value acts as a per-file version token without a new
     * persistent revision file. A zero token means an old client and keeps legacy semantics.
     */
    private static boolean uploadBaseMatches(Path target, long baseMtime) {
        if (baseMtime <= 0L) {
            return true;
        }

        try {
            if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                return false;
            }

            return Files.getLastModifiedTime(target).toMillis() == baseMtime;
        }
        catch (Exception e) {
            return false;
        }
    }

    private static String sha1OfPath(Path path) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            try (InputStream in = Files.newInputStream(path, new OpenOption[0]);){
                int read;
                byte[] buffer = new byte[8192];
                while ((read = in.read(buffer)) != -1) {
                    digest.update(buffer, 0, read);
                }
            }
            byte[] bytes = digest.digest();
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                int v = b & 0xFF;
                if (v < 16) {
                    sb.append('0');
                }
                sb.append(Integer.toHexString(v));
            }
            return sb.toString();
        }
        catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-1 not available", e);
        }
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

    public static void beginRecordingSession(Collection<ServerPlayerEntity> players) {
        pendingStopPlayers.clear();
        pendingReplayData.clear();
        pendingFilmId = null;
        masterPlayerUUID = null;
        for (ServerPlayerEntity p : players) {
            pendingStopPlayers.put(p.getUuid(), Boolean.TRUE);
        }
        if (!players.isEmpty()) {
            masterPlayerUUID = players.iterator().next().getUuid();
        }
    }

    /** Refuse a film write for a player the film's lock does not allow; says why once. */
    public static boolean denyLockedFilm(MinecraftServer server, ServerPlayerEntity player, String filmId) {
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
            UUID playerId = player.getUuid();
            FILM_IO_EXECUTOR.execute(() -> {
                BaseType replayData;
                try {
                    replayData = DataStorageUtils.readFromBytes((byte[])bytes);
                }
                catch (Exception e) {
                    LOGGER.warn("[BBSTogether] Malformed replay finished player=" + playerId + " film=" + filmId);
                    LOGGER.warn("e", e);
                    return;
                }
                if (!replayData.isMap()) {
                    return;
                }
                server.execute(() -> {
                    ServerPlayerEntity online = server.getPlayerManager().getPlayer(playerId);
                    if (online == null) {
                        return;
                    }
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
                    pendingStopPlayers.remove(playerId);
                    if (pendingStopPlayers.isEmpty()) {
                        pendingReplayData.clear();
                        pendingFilmId = null;
                        masterPlayerUUID = null;
                    }
                });
            });
        });
    }

    private static void handleMasterRecordingDone(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        if (!BbsOpManager.isAllowed(player, BbsOpDomain.FILM)) {
            return;
        }
        TogetherServerNetwork.crusherFor(player).receive(buf, (bytes, packetByteBuf) -> {
            String filmId = packetByteBuf.readString();
            String sentBranch = packetByteBuf.isReadable() ? packetByteBuf.readString(80) : "";
            UUID playerId = player.getUuid();
            boolean canManage = BbsOpManager.canManage(player);
            FILM_IO_EXECUTOR.execute(() -> {
                BaseType incoming;
                try {
                    incoming = DataStorageUtils.readFromBytes((byte[])bytes);
                }
                catch (Exception e) {
                    LOGGER.warn("[BBSTogether] Malformed master recording player=" + playerId + " film=" + filmId);
                    LOGGER.warn("e", e);
                    return;
                }
                if (!incoming.isMap()) {
                    return;
                }
                String branch = TogetherServerNetwork.playerBranch(filmId, playerId);
                if (!sentBranch.isEmpty() && !sentBranch.equals(branch)) {
                    return;
                }
                String key = TogetherServerNetwork.branchKey(filmId, branch);
                MapType merged;
                synchronized (filmMergeLocks.computeIfAbsent(key, k -> new Object())) {
                    Film stored = FilmBranchStore.working(filmId, branch);
                    Film incomingFilm = new Film();
                    incomingFilm.fromData((BaseType)incoming.asMap());
                    TogetherServerNetwork.mergeFilms(stored, incomingFilm, playerId, canManage);
                    merged = (MapType)stored.toData();
                    TogetherServerNetwork.saveBranchNow(filmId, branch, merged);
                    lastSavedFilmSnapshots.put(key, merged);
                }
                MapType finalMerged = merged;
                server.execute(() -> {
                    ServerPlayerEntity online = server.getPlayerManager().getPlayer(playerId);
                    if (online == null) {
                        return;
                    }
                    if (TogetherServerNetwork.denyLockedFilm(server, online, filmId)) {
                        return;
                    }
                    TogetherServerNetwork.broadcastFilmSaved(server, filmId, branch, finalMerged);
                });
            });
        });
    }

    public static void broadcastFilmSavedToAll(MinecraftServer server, ServerPlayerEntity recipient, String filmId, String branch, MapType filmData) {
        TogetherServerNetwork.crusherFor(recipient).sendGuarded((PlayerEntity)recipient, CLIENT_FILM_SAVED_SYNC, (BaseType)filmData, outBuf -> {
            outBuf.writeString(filmId);
            outBuf.writeString("[Server]");
            outBuf.writeString(branch == null ? "" : branch);
        });
    }

    public static void broadcastFilmSaved(MinecraftServer server, String filmId, String branch, MapType filmData) {
        boolean defaultBranch = FilmBranchStore.isDefault(filmId, branch);
        ArrayList<ServerPlayerEntity> others = new ArrayList<ServerPlayerEntity>();
        for (ServerPlayerEntity recipient : server.getPlayerManager().getPlayerList()) {
            boolean interested;
            String editing = playerEditingFilm.get(recipient.getUuid());
            String screen = playerInFilmScreen.get(recipient.getUuid());
            boolean bl = interested = filmId.equals(editing) || filmId.equals(screen);
            if (interested && TogetherServerNetwork.playerBranch(filmId, recipient).equals(branch)) {
                TogetherServerNetwork.broadcastFilmSavedToAll(server, recipient, filmId, branch, filmData);
                continue;
            }
            if (interested) continue;
            others.add(recipient);
        }
        if (defaultBranch) {
            for (ServerPlayerEntity recipient : others) {
                TogetherServerNetworking.send((ServerPlayerEntity)recipient, (Identifier)CLIENT_FILM_LIST_CHANGED, (PacketByteBuf)PacketByteBufs.create());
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
            String filmId = packetByteBuf.readString();
            String sentBranch = packetByteBuf.isReadable() ? packetByteBuf.readString(80) : "";
            /* True when the save button asked for a commit on the player's current branch head;
             * duplication and recorded keyframe syncs keep it false, older clients omit it. */
            UUID playerId = player.getUuid();
            boolean canManage = BbsOpManager.canManage(player);
            boolean commitOnSave = packetByteBuf.isReadable() && packetByteBuf.readBoolean();
            /* Parse, merge and persist on the film-io thread: a whole-film deserialize plus a
             * disk write on the server thread froze every player for the save duration. */
            FILM_IO_EXECUTOR.execute(() -> {
                BaseType incoming;
                try {
                    incoming = DataStorageUtils.readFromBytes((byte[])bytes);
                }
                catch (Exception e) {
                    LOGGER.warn("[BBSTogether] Malformed film save player=" + playerId + " film=" + filmId);
                    LOGGER.warn("e", e);
                    return;
                }
                if (!incoming.isMap()) {
                    return;
                }
                if (deletedFilmIds.contains(filmId)) {
                    return;
                }
                String branch = TogetherServerNetwork.playerBranch(filmId, playerId);
                if (!sentBranch.isEmpty() && !sentBranch.equals(branch)) {
                    LOGGER.warn("[BBSTogether] Drop save from stale branch player=" + playerId + " film=" + filmId + " sent=" + sentBranch + " current=" + branch);
                    return;
                }
                if (CoopSessionManager.isFilmLockedForEditing(filmId, branch)) {
                    return;
                }
                String key = TogetherServerNetwork.branchKey(filmId, branch);
                MapType merged;
                ArrayList<String> changedClips;
                MapType before;
                int incomingReplays;
                /* Serialize per film+branch so two concurrent saves cannot interleave their
                 * read-merge-write and lose one side. */
                synchronized (filmMergeLocks.computeIfAbsent(key, k -> new Object())) {
                    Film stored = FilmBranchStore.working(filmId, branch);
                    Film incomingFilm = new Film();
                    incomingFilm.fromData((BaseType)incoming.asMap());
                    incomingReplays = incomingFilm.replays.getList().size();
                    MapType cached = lastSavedFilmSnapshots.get(key);
                    before = cached != null ? cached : (MapType)stored.toData();
                    TogetherServerNetwork.mergeFilms(stored, incomingFilm, playerId, canManage);
                    merged = (MapType)stored.toData();
                    changedClips = TogetherServerNetwork.collectChangedClips(before, merged);
                    TogetherServerNetwork.saveBranchNow(filmId, branch, merged);
                    lastSavedFilmSnapshots.put(key, merged);
                }
                ArrayList<String> clips = changedClips;
                MapType finalMerged = merged;
                MapType finalBefore = before;
                int finalIncoming = incomingReplays;
                /* Publish only after the bytes are on disk: a viewer must never see a state the
                 * server has not stored. */
                server.execute(() -> {
                    ServerPlayerEntity online = server.getPlayerManager().getPlayer(playerId);
                    if (online == null) {
                        return;
                    }
                    if (TogetherServerNetwork.denyLockedFilm(server, online, filmId)) {
                        return;
                    }
                    if (TogetherServerNetwork.mergedFilmReplays(finalMerged) == 0) {
                        LOGGER.warn("[BBSTogether] Saved film=" + filmId + " branch=" + branch + " with no replays (incoming=" + finalIncoming + ") player=" + playerId);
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
                    if (!BaseType.equals((BaseType)finalBefore, (BaseType)finalMerged)) {
                        BehaviorLogManager.record(online, BehaviorType.EDIT.id, 1, filmId, clips, Map.of("replays", String.valueOf(TogetherServerNetwork.mergedFilmReplays(finalMerged)), "branch", branch));
                    }
                    TogetherServerNetwork.broadcastFilmSaved(server, filmId, branch, finalMerged);
                    TogetherServerNetwork.broadcastFilmSelections(server);
                    TogetherServerNetwork.broadcastReplaySelections(server, filmId);
                    if (commitOnSave) {
                        TogetherServerNetwork.commitAfterSave(server, online, filmId, branch, finalMerged);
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
            TogetherServerNetwork.crusherFor(player).sendGuarded((PlayerEntity)player, CLIENT_COMMIT_DIFF, (BaseType)diff, outBuf -> {
                outBuf.writeString(filmId);
                outBuf.writeString(commitId);
            });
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
            MapType mapType = data = store == null || headValue.isEmpty() ? new MapType() : FilmCommitStore.snapshot(store, headValue);
            if (data == null) {
                data = new MapType();
            }
            TogetherServerNetwork.crusherFor(player).sendGuarded((PlayerEntity)player, CLIENT_COMMIT_HEAD, (BaseType)data, outBuf -> {
                outBuf.writeString(filmId);
                outBuf.writeString(headValue);
            });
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
                    LOGGER.warn("[BBSTogether] Malformed commit payload player=" + playerId + " film=" + filmId);
                    LOGGER.warn("e", e);
                    return;
                }
                server.execute(() -> {
                    ServerPlayerEntity online = server.getPlayerManager().getPlayer(playerId);
                    if (online == null) {
                        return;
                    }
                    MapType data;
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
                    MapType mapType = data = payload != null ? payload : FilmBranchStore.workingData(filmId, branch);
                    if (data == null) {
                        TogetherServerNetwork.rejectCommit(online, 1);
                        return;
                    }
                    if (TogetherServerNetwork.mergedFilmReplays(data) == 0) {
                        LOGGER.warn("[BBSTogether] Committing film=" + filmId + " branch=" + branch + " with no replays (from " + (payload != null ? "client payload" : "server working copy") + ") player=" + playerId);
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
        if (!BbsOpManager.isAllowed(player, BbsOpDomain.FILM)) {
            return;
        }
        String filmId = buf.readString();
        String branch = buf.readString(80);
        server.execute(() -> {
            LOGGER.warn("[BBSTogether] Branch checkout request player=" + PlayerCompat.name(player.getGameProfile()) + " film=" + filmId + " branch=" + branch);
            if (CoopSessionManager.isPlayerInSession(player.getUuid())) {
                TogetherServerNetwork.branchCheckoutMessage(player, branch, "bbs_together.branch.reason.coop", false);
                return;
            }
            FilmCommitStore.Store store = FilmCommitStore.get(filmId);
            if (store == null || !store.branches.containsKey(branch) && !branch.equals(FilmBranchStore.defaultBranch(filmId))) {
                TogetherServerNetwork.branchCheckoutMessage(player, branch, "bbs_together.branch.reason.missing", false);
                return;
            }
            if (CoopSessionManager.isFilmLockedForEditing(filmId, branch)) {
                TogetherServerNetwork.branchCheckoutMessage(player, branch, "bbs_together.branch.reason.busy", false);
                return;
            }
            if (TogetherServerNetwork.denyLockedFilm(server, player, filmId)) {
                TogetherServerNetwork.branchCheckoutMessage(player, branch, "bbs_together.branch.reason.locked", false);
                return;
            }
            if (!FilmBranchStore.setBranch(filmId, player.getUuid(), branch)) {
                TogetherServerNetwork.branchCheckoutMessage(player, branch, "bbs_together.branch.reason.save_failed", false);
                return;
            }
            String actual = FilmBranchStore.branchOf(filmId, player.getUuid());
            if (!branch.equals(actual)) {
                TogetherServerNetwork.branchCheckoutMessage(player, branch, "bbs_together.branch.reason.not_applied", false, actual);
                return;
            }
            playerEditingFilm.put(player.getUuid(), filmId);
            ClipLockGuard.forgetPlayer(server, player.getUuid());
            TogetherServerNetwork.branchCheckoutMessage(player, branch, "", true);
            LinkedHashMap<UUID, Integer> linkedHashMap = playerReplaySelections;
            synchronized (linkedHashMap) {
                playerReplaySelections.remove(player.getUuid());
            }
            playerFormLocks.remove(player.getUuid());
            playerCursors.remove(player.getUuid());
            BehaviorLogManager.record(player, BehaviorType.EDIT.id, 1, filmId, new ArrayList<String>(), Map.of("branch", branch));
            TogetherServerNetwork.sendFilmBranchState(server, player, filmId);
            TogetherServerNetwork.broadcastFilmSelections(server);
            TogetherServerNetwork.broadcastReplaySelections(server, filmId);
            TogetherServerNetwork.broadcastReplayFormLocks(server, filmId);
            TogetherServerNetwork.together_broadcastCursorSnapshot(server, filmId);
            TogetherServerNetwork.broadcastPlayerCommitPositions(server, filmId);
        });
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    public static boolean prepareCoopBranchSwitch(MinecraftServer server, ServerPlayerEntity player, String filmId, String targetBranch, MapType incomingData, String sentBranch) {
        MapType data;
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
        MapType mapType = data = incomingData != null ? incomingData : FilmBranchStore.workingData(filmId, current);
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
        LinkedHashMap<UUID, Integer> linkedHashMap = playerReplaySelections;
        synchronized (linkedHashMap) {
            playerReplaySelections.remove(player.getUuid());
        }
        playerFormLocks.remove(player.getUuid());
        playerCursors.remove(player.getUuid());
        TogetherServerNetwork.sendFilmBranchState(server, player, filmId);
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

    private static int mergedFilmReplays(MapType filmData) {
        try {
            return filmData.getList("replays").size();
        }
        catch (Exception e) {
            return 0;
        }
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

    private static void recordDownloadBehavior(ServerPlayerEntity player, List<String> paths) {
        try {
            ArrayList<String> modelIds = new ArrayList<String>();
            long totalBytes = 0L;
            File assetsFolder = BBSMod.getAssetsFolder();
            for (String path : paths) {
                if (ModelPathUtils.isSkinPath(path)) continue;
                String modelId = ModelPathUtils.extractModelId(path);
                if (modelId != null && !ModelPathUtils.isSkinPath("/" + modelId) && !modelIds.contains(modelId)) {
                    modelIds.add(modelId);
                }
                if (assetsFolder == null) continue;
                try {
                    File asset = new File(assetsFolder, path.replace("/", File.separator));
                    if (!asset.isFile()) continue;
                    totalBytes += asset.length();
                }
                catch (Exception exception) {}
            }
            if (modelIds.isEmpty()) {
                return;
            }
            BehaviorLogManager.record(player, BehaviorType.DOWNLOAD.id, 3, (String)modelIds.get(0), modelIds, Map.of("bytes", String.valueOf(totalBytes)));
        }
        catch (Exception e) {
            LOGGER.warn("e", e);
        }
    }

    private static void recordUploadBehavior(ServerPlayerEntity player, String relativePath, long bytes) {
        try {
            if (ModelPathUtils.isSkinPath(relativePath)) {
                return;
            }
            String lower = relativePath.toLowerCase();
            if (lower.endsWith(".zip") || lower.endsWith(".rar") || lower.endsWith(".7z")) {
                return;
            }
            String modelId = ModelPathUtils.extractModelId(relativePath);
            if (modelId == null || modelId.isEmpty()) {
                return;
            }
            TogetherServerNetwork.queueUploadBehavior(player, modelId, bytes);
        }
        catch (Exception e) {
            LOGGER.warn("e", e);
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private static void queueUploadBehavior(ServerPlayerEntity player, String modelId, long bytes) {
        Map<UUID, Map<String, PendingUpload>> map = pendingUploadAggregates;
        synchronized (map) {
            Map<String, PendingUpload> byModel = pendingUploadAggregates.computeIfAbsent(player.getUuid(), k -> new HashMap<>());
            PendingUpload pending = byModel.computeIfAbsent(modelId, k -> new PendingUpload());
            ++pending.files;
            pending.bytes += bytes;
            pending.lastTime = System.currentTimeMillis();
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private static void flushUploadAggregates(ServerPlayerEntity player, boolean forceAll) {
        UUID id = player.getUuid();
        long now = System.currentTimeMillis();
        ArrayList<String> flushedModels = new ArrayList<String>();
        ArrayList<PendingUpload> flushedData = new ArrayList<PendingUpload>();
        Map<UUID, Map<String, PendingUpload>> map = pendingUploadAggregates;
        synchronized (map) {
            Map<String, PendingUpload> models = pendingUploadAggregates.get(id);
            if (models == null) {
                return;
            }
            for (Map.Entry<String, PendingUpload> entry : models.entrySet()) {
                if (!forceAll && now - entry.getValue().lastTime < 3000L) continue;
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
                PendingUpload pending = (PendingUpload)flushedData.get(i);
                HashMap<String, String> extra = new HashMap<String, String>();
                extra.put("bytes", String.valueOf(pending.bytes));
                extra.put("files", String.valueOf(pending.files));
                BehaviorLogManager.record(player, BehaviorType.UPLOAD.id, 4, "", Collections.singletonList((String)flushedModels.get(i)), extra);
                continue;
            }
            catch (Exception e) {
                LOGGER.warn("e", e);
            }
        }
    }

    public static void sweepUploadAggregates(MinecraftServer server) {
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
                LOGGER.warn("e", e);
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
                LOGGER.warn("e", e);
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
                LOGGER.warn("e", e);
            }
        });
    }

    private static void handleBbsopSet(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        UUID targetId = buf.readUuid();
        int level = Math.max(0, Math.min(2, buf.readInt()));
        server.execute(() -> {
            try {
                if (!BbsOpManager.canManage(player)) {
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
                LOGGER.warn("e", e);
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
                LOGGER.warn("e", e);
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
                LOGGER.warn("e", e);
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

    public static void broadcastAssetLocks(MinecraftServer server) {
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
                LOGGER.warn("e", e);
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
                LOGGER.warn("e", e);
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
                synchronized (BehaviorLogManager.class) {
                    entry.extra.put("status", approve ? "approved" : "denied");
                    entry.extra.put("by", PlayerCompat.name(player.getGameProfile()));
                    entry.extra.put("byId", player.getUuid().toString());
                    entry.extra.put("decidedAt", String.valueOf(System.currentTimeMillis()));
                    BehaviorLogManager.bump();
                }
                if (approve) {
                    TogetherServerNetwork.deleteServerModel(server, entry.target);
                }
                LOGGER.warn("[BBSTogether] " + PlayerCompat.name(player.getGameProfile()) + (approve ? " approved" : " denied") + " the deletion of model " + entry.target);
            }
            catch (Exception e) {
                LOGGER.warn("e", e);
            }
        });
    }

    private static void deleteServerModel(MinecraftServer server, String modelId) {
        if (modelId == null || modelId.isEmpty() || modelId.contains("..")) {
            return;
        }
        java.nio.file.Path safeModel = AssetPaths.resolveSafe(BBSMod.getAssetsFolder(), "models/" + modelId);

        if (safeModel == null) {
            return;
        }
        File modelDir = safeModel.toFile();
        boolean removed = TogetherServerNetwork.deleteModelFolder(modelDir);
        if (!removed) {
            LOGGER.warn("[BBSTogether] Model " + modelId + " was already gone from the server assets");
        }
        TogetherServerNetwork.tombstoneModel(modelId);
        AssetLockManager.removeForAsset(AssetLockType.MODEL, modelId);
        for (ServerPlayerEntity other : server.getPlayerManager().getPlayerList()) {
            PacketByteBuf out = PacketByteBufs.create();
            out.writeString(modelId);
            TogetherServerNetworking.send((ServerPlayerEntity)other, (Identifier)CLIENT_MODEL_DELETED, (PacketByteBuf)out);
            TogetherServerNetworking.send((ServerPlayerEntity)other, (Identifier)CLIENT_ASSETS_CHANGED, (PacketByteBuf)PacketByteBufs.create());
        }
    }

    private static boolean deleteModelFolder(File dir) {
        if (dir == null || !dir.exists()) {
            return false;
        }
        try {
            Files.walkFileTree(dir.toPath(), (FileVisitor<? super Path>)new SimpleFileVisitor<Path>(){
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.deleteIfExists(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path d, IOException exc) throws IOException {
                    Files.deleteIfExists(d);
                    return FileVisitResult.CONTINUE;
                }
            });
            return !dir.exists();
        }
        catch (Exception e) {
            LOGGER.warn("e", e);
            return false;
        }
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

    /** Mark a film id as deleted so late saves/uploads cannot recreate it. */
    public static void markFilmDeleted(String filmId) {
        if (filmId != null && !filmId.isEmpty()) {
            deletedFilmIds.add(filmId);
        }
    }

    private static void handleFilmDeleted(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        if (!BbsOpManager.isAllowed(player, BbsOpDomain.FILM)) {
            return;
        }
        String filmId = buf.readString();
        server.execute(() -> {
            if (!FilmWriteGuard.canWrite(player, filmId)) {
                if (!AssetLockManager.canEdit(player.getUuid(), AssetLockType.FILM, filmId)) {
                    AssetLockManager.notifyLocked(server, player, AssetLockType.FILM);
                }

                return;
            }
            AssetLockManager.removeForAsset(AssetLockType.FILM, filmId);
            try {
                BBSMod.getFilms().delete(filmId);
            }
            catch (Exception exception) {
                // empty catch block
            }
            FilmCommitStore.deleteFilm(filmId);
            FilmBranchStore.forgetFilm(filmId);
            TogetherServerNetwork.applyFilmDeleteRuntime(server, filmId);
        });
    }

    private static void handleFilmRenamed(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        if (!BbsOpManager.isAllowed(player, BbsOpDomain.FILM)) {
            return;
        }
        String oldId = buf.readString();
        String newId = buf.readString();
        server.execute(() -> {
            if (!FilmWriteGuard.canWrite(player, oldId) || !FilmWriteGuard.canWrite(player, newId)) {
                if (!AssetLockManager.canEdit(player.getUuid(), AssetLockType.FILM, oldId)
                    || !AssetLockManager.canEdit(player.getUuid(), AssetLockType.FILM, newId)) {
                    AssetLockManager.notifyLocked(server, player, AssetLockType.FILM);
                }

                return;
            }
            try {
                BBSMod.getFilms().rename(oldId, newId);
            }
            catch (Exception exception) {
                // empty catch block
            }
            AssetLockManager.rename(AssetLockType.FILM, oldId, newId);
            FilmCommitStore.renameFilm(oldId, newId);
            FilmBranchStore.renameFilm(oldId, newId);
            TogetherServerNetwork.applyFilmRenameRuntime(server, oldId, newId, player.getUuid());
        });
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

    private static void handleFilmListChanged(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf) {
        server.execute(() -> {
            for (ServerPlayerEntity other : server.getPlayerManager().getPlayerList()) {
                if (other.getUuid().equals(player.getUuid())) continue;
                TogetherServerNetworking.send((ServerPlayerEntity)other, (Identifier)CLIENT_FILM_LIST_CHANGED, (PacketByteBuf)PacketByteBufs.create());
            }
        });
    }

    private static void mergeFilms(Film stored, Film incoming, UUID playerId, boolean canManageLocks) {
        List storedReplays = stored.replays.getList();
        List incomingReplays = incoming.replays.getList();
        for (int i = 0; i < incomingReplays.size(); ++i) {
            KeyframeChannel storedCh;
            Replay incomingReplay = (Replay)incomingReplays.get(i);
            if (i >= storedReplays.size()) {
                /* A full save must not carry lock records into a replay the saver just created. */
                if (!canManageLocks) {
                    KeyframeLockGuard.stripLocks(incomingReplay);
                }
                stored.replays.add(incomingReplay);
                continue;
            }
            Replay storedReplay = (Replay)storedReplays.get(i);
            for (KeyframeChannel keyframeChannel : incomingReplay.keyframes.getChannels()) {
                BaseValue storedVal = storedReplay.keyframes.get(keyframeChannel.getId());
                if (!(storedVal instanceof KeyframeChannel)) continue;
                storedCh = (KeyframeChannel)storedVal;
                if (KeyframeLockData.locksChannel(storedReplay, storedCh.getId())) continue;
                if (keyframeChannel.getKeyframes().size() <= storedCh.getKeyframes().size()) continue;
                storedCh.fromData(keyframeChannel.toData());
            }
            for (Map.Entry entry : incomingReplay.properties.tracks.entrySet()) {
                KeyframeChannel inCh = (KeyframeChannel)entry.getValue();
                storedCh = storedReplay.properties.get((TrackId)entry.getKey());
                if (storedCh == null) {
                    storedReplay.properties.put((TrackId)entry.getKey(), inCh);
                    continue;
                }
                if (KeyframeLockData.locksChannel(storedReplay, storedCh.getId())) continue;
                if (inCh.getKeyframes().size() <= storedCh.getKeyframes().size()) continue;
                storedCh.fromData(inCh.toData());
            }
            if (incomingReplay.form.get() == null) continue;
            storedReplay.form.set(FormUtils.copy(incomingReplay.form.get()));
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
                channel = replay.keyframes.get(chanId);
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
            if (bytes == null) {
                return;
            }
            String filmId = packetByteBuf.readString();
            int pathSize = packetByteBuf.readInt();
            ArrayList<String> path = new ArrayList<String>();
            for (int i = 0; i < pathSize; ++i) {
                path.add(packetByteBuf.readString());
            }
            String sentBranch = packetByteBuf.isReadable() ? packetByteBuf.readString(80) : "";
            UUID playerId = player.getUuid();
            /* Real-time edit deltas arrive far more often than saves; parsing them on the netty
             * thread would stall networking for every edit keystroke. */
            ASSET_IO_EXECUTOR.execute(() -> {
                BaseType payload;
                try {
                    payload = DataStorageUtils.readFromBytes((byte[])bytes);
                }
                catch (Exception e) {
                    LOGGER.warn("[BBSTogether] Malformed film delta film=" + filmId + ": " + e);
                    return;
                }
                server.execute(() -> TogetherServerNetwork.applyFilmDataSync(server, playerId, (byte[])bytes, filmId, path, sentBranch, payload));
            });
        });
    }

    private static void applyFilmDataSync(MinecraftServer server, UUID playerId, byte[] bytes, String filmId, ArrayList<String> path, String sentBranch, BaseType payload) {
        ServerPlayerEntity player = server.getPlayerManager().getPlayer(playerId);
        if (player == null) {
            return;
        }
        Film film;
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
        /* A clip lock is enforced on the clip the server already holds: a path into a
         * locked camera clip is refused before it can reach the other editors. */
        if (!ClipLockGuard.canSyncCamera(player, filmId, branch, path, payload)) {
            return;
        }
        /* Keyframe locks are compared against the branch copy the server holds, so an
         * edit inside a locked range never reaches the other editors. */
        if (!KeyframeLockGuard.canSync(player, filmId, branch, path, payload)) {
            TogetherServerNetwork.rejectKeyframeSync(player, filmId, branch, path);
            return;
        }
        playerEditingFilm.put(playerId, filmId);
        for (Map.Entry<UUID, String> entry : playerEditingFilm.entrySet()) {
            ServerPlayerEntity other;
            if (!entry.getValue().equals(filmId) || (entry.getKey().equals(playerId) && !echoAutomaticLock) || (other = server.getPlayerManager().getPlayer(entry.getKey())) == null || !TogetherServerNetwork.playerBranch(filmId, other).equals(branch)) continue;
            TogetherServerNetwork.crusherFor(other).sendGuarded((PlayerEntity)other, CLIENT_FILM_DATA_SYNC, bytes, outBuf -> {
                outBuf.writeString(filmId);
                outBuf.writeString(branch);
                outBuf.writeInt(path.size());
                for (String s : path) {
                    outBuf.writeString(s);
                }
            });
        }
        if (payload != null && TogetherServerNetwork.isServerTracked(path) && (film = FilmBranchStore.working(filmId, branch)) != null) {
            lastSavedFilmSnapshots.computeIfAbsent(TogetherServerNetwork.branchKey(filmId, branch), k -> (MapType)film.toData());
            BaseValue target = TogetherServerNetwork.resolveSyncTarget(film, path);

            if (target != null) {
                try {
                    if (target instanceof ValueGroup owner) {
                        applyOwnerPayload(owner, payload);
                    } else {
                        target.fromData(payload);
                    }
                }
                catch (Exception e) {
                    LOGGER.warn("e", e);
                }
            }
            TogetherServerNetwork.scheduleFilmSave(server, filmId, branch);
        } else {
            /* A camera index the server's branch copy does not have means this player is editing
             * a film that drifted away from the server's copy, so nothing they send can be stored.
             * Handing them the branch copy heals that instead of dropping every edit silently. */
            if (path != null && !path.isEmpty() && "camera".equals(path.get(0))) {
                TogetherServerNetwork.syncFilmBranchState(server, player, filmId);
            }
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
        List<String> packetPath = new ArrayList<String>(responsePath);
        TogetherServerNetwork.crusherFor(player).sendGuarded((PlayerEntity)player, CLIENT_FILM_DATA_SYNC, data, outBuf -> {
            outBuf.writeString(filmId);
            outBuf.writeString(branch);
            outBuf.writeInt(packetPath.size());
            for (String segment : packetPath) {
                outBuf.writeString(segment);
            }
        });
    }

    /**
     * Applies a replay/clip payload without letting its foreign map replace the one the branch
     * already holds. {@code ValueGroup.fromData} drops the whole foreign map first and only puts
     * back the keys of the payload, so a client that sent a stale or partial owner snapshot could
     * erase keyframe locks other editors added in the meantime. Child values are written as usual;
     * foreign keys are merged one by one.
     */
    private static void applyOwnerPayload(ValueGroup owner, BaseType payload) {
        if (!payload.isMap()) {
            return;
        }
        MapType children = new MapType();
        MapType foreign = new MapType();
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
        if (!BbsOpManager.isAllowed(player, BbsOpDomain.FILM)) {
            return;
        }
        TogetherServerNetwork.crusherFor(player).receive(buf, (bytes, packetByteBuf) -> {
            /* The undo delta rides in the chunked payload (not the consumer tail) so it can be
             * arbitrarily large without overflowing a single chunk. */
            if (bytes == null) {
                return;
            }
            PacketByteBuf data = PacketByteBufs.create();
            data.writeBytes(bytes);
            String filmId = data.readString();
            int count = data.readInt();
            ArrayList<UndoChange> changes = new ArrayList<UndoChange>();
            for (int i = 0; i < count && i < 64; ++i) {
                int pathSize = data.readInt();
                ArrayList<String> path = new ArrayList<String>();
                for (int j = 0; j < pathSize; ++j) {
                    path.add(data.readString());
                }
                int dataLen = data.readInt();
                byte[] change = new byte[dataLen];
                data.readBytes(change);
                int expectedLen = data.readInt();
                byte[] expected = new byte[expectedLen];
                data.readBytes(expected);
                changes.add(new UndoChange(path, change, expected));
            }
            String sentBranch = data.isReadable() ? data.readString(80) : "";
            data.release();
            server.execute(() -> {
                String branch = TogetherServerNetwork.playerBranch(filmId, player);
                if (!sentBranch.isEmpty() && !sentBranch.equals(branch)) {
                    return;
                }
                if (!FilmWriteGuard.canWrite(player, filmId, branch)) {
                    if (!AssetLockManager.canEdit(player.getUuid(), AssetLockType.FILM, filmId)) {
                        AssetLockManager.notifyLocked(server, player, AssetLockType.FILM);
                    }

                    return;
                }
                TogetherServerNetwork.applyUndoSync(server, player, filmId, changes);
            });
        });
    }

    /**
     * Whether the server mirrors a sync path in its branch working copy. Replays and camera
     * clips are both authoritative there: the clip lock of a camera clip has to survive on
     * the server, or the guard would have nothing to compare a late edit against.
     */
    private static boolean isServerTracked(List<String> path) {
        if (path == null || path.size() < 2) {
            return false;
        }
        String root = path.get(0);
        return "replays".equals(root) || "camera".equals(root);
    }

    private static void applyUndoSync(MinecraftServer server, ServerPlayerEntity player, String filmId, ArrayList<UndoChange> changes) {
        if (deletedFilmIds.contains(filmId)) {
            return;
        }
        String branch = TogetherServerNetwork.playerBranch(filmId, player);
        playerEditingFilm.put(player.getUuid(), filmId);
        Film film = FilmBranchStore.working(filmId, branch);
        /* Validate every mirrored path, keyframe-level ones included, so a rollback that would
         * wipe another player's newer edit is refused instead of being relayed. */
        if (film != null) {
            for (UndoChange c : changes) {
                BaseValue current;
                if (!TogetherServerNetwork.isServerTracked(c.path) || (current = TogetherServerNetwork.resolveSyncTarget(film, c.path)) == null) continue;
                /* A rollback restoring state from before a lock was made would silently undo
                 * the locked content, so it is refused with an explanation rather than guessed at. */
                String undoLock;

                try {
                    BaseType undoData = DataStorageUtils.readFromBytes(c.data);
                    if (!ClipLockGuard.canSyncCamera(player, filmId, branch, c.path, undoData)) {
                        TogetherServerNetwork.rejectUndo(server, player, film, changes);
                        return;
                    }
                    undoLock = KeyframeLockGuard.undoReason(player, filmId, branch, film, c.path, undoData);
                }
                catch (Exception e) {
                    undoLock = KeyframeLockGuard.REASON_LOCKED;
                }

                if (undoLock != null) {
                    TogetherServerNetwork.rejectUndo(server, player, film, changes);
                    player.sendMessage(Text.translatable(undoLock).formatted(Formatting.YELLOW), false);
                    return;
                }
                BaseType currentData = current.toData();
                byte[] actual = DataStorageUtils.writeToBytes(currentData);
                if (Arrays.equals(actual, c.expected)) continue;
                if (c.path.size() == 2 && "camera".equals(c.path.get(0))
                    && ClipLockGuard.sameClipContent(currentData, DataStorageUtils.readFromBytes(c.expected))) continue;
                TogetherServerNetwork.rejectUndo(server, player, film, changes);
                return;
            }
        }
        boolean dirty = false;
        for (UndoChange c : changes) {
            boolean tracked = TogetherServerNetwork.isServerTracked(c.path);
            BaseValue target = tracked && film != null ? TogetherServerNetwork.resolveSyncTarget(film, c.path) : null;
            if (tracked && target == null) {
                /* Can't mirror an unresolvable path, but the other editors still need the
                 * rollback; relay it like an ordinary untracked data sync. */
                LOGGER.warn("[BBSTogether] Undo change relayed without mirroring, unresolvable path: " + String.join(".", c.path));
            }
            for (Map.Entry<UUID, String> entry : playerEditingFilm.entrySet()) {
                ServerPlayerEntity other;
                if (!entry.getValue().equals(filmId) || entry.getKey().equals(player.getUuid()) || (other = server.getPlayerManager().getPlayer(entry.getKey())) == null || !TogetherServerNetwork.playerBranch(filmId, other).equals(branch)) continue;
                TogetherServerNetwork.crusherFor(other).sendGuarded((PlayerEntity)other, CLIENT_FILM_DATA_SYNC, c.data, outBuf -> {
                    outBuf.writeString(filmId);
                    outBuf.writeString(branch);
                    outBuf.writeInt(c.path.size());
                    for (String s : c.path) {
                        outBuf.writeString(s);
                    }
                });
            }
            if (!tracked || target == null) {
                continue;
            }
            lastSavedFilmSnapshots.computeIfAbsent(TogetherServerNetwork.branchKey(filmId, branch), k -> (MapType)film.toData());
            target.fromData(DataStorageUtils.readFromBytes((byte[])c.data));
            dirty = true;
        }
        if (dirty) {
            TogetherServerNetwork.scheduleFilmSave(server, filmId, branch);
        }
    }

    private static void rejectUndo(MinecraftServer server, ServerPlayerEntity player, Film film, ArrayList<UndoChange> changes) {
        ArrayList<byte[]> current = new ArrayList<byte[]>();
        int count = 0;
        for (UndoChange c : changes) {
            /* Only push back mirrored values; a film-level copy would overwrite state the
             * server never tracked. */
            BaseValue value = TogetherServerNetwork.isServerTracked(c.path) ? TogetherServerNetwork.resolveSyncTarget(film, c.path) : null;
            byte[] data = value == null ? null : DataStorageUtils.writeToBytes((BaseType)value.toData());
            current.add(data);
            if (data == null) continue;
            ++count;
        }
        PacketByteBuf out = PacketByteBufs.create();
        out.writeString(film.getId());
        out.writeInt(count);
        for (int i = 0; i < changes.size(); ++i) {
            byte[] data = (byte[])current.get(i);
            if (data == null) continue;
            UndoChange c = changes.get(i);
            out.writeInt(c.path.size());
            for (String s : c.path) {
                out.writeString(s);
            }
            out.writeInt(data.length);
            out.writeBytes(data);
        }
        byte[] payload = new byte[out.readableBytes()];
        out.readBytes(payload);
        TogetherServerNetwork.crusherFor(player).sendGuarded((PlayerEntity)player, CLIENT_UNDO_REJECTED, payload, null);
        player.sendMessage(Text.translatable("bbs_together.commit.undo.rejected").formatted(Formatting.YELLOW), false);
    }

    private static BaseValue resolveServerValue(Film film, List<String> path) {
        try {
            BaseValue current = film;
            for (String segment : path) {
                if (!(current instanceof BaseValueGroup)) {
                    return null;
                }
                if ((current = ((BaseValueGroup)current).get(segment)) != null) continue;
                return null;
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
    }

    private static final class HashCacheEntry {
        final long mtime;
        final long size;
        final String sha1;

        HashCacheEntry(long mtime, long size, String sha1) {
            this.mtime = mtime;
            this.size = size;
            this.sha1 = sha1;
        }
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

    private static class CommitSelection {
        final String filmId;
        final String commitId;

        CommitSelection(String filmId, String commitId) {
            this.filmId = filmId;
            this.commitId = commitId;
        }
    }

    private static class AssetSendTask {
        final String relativePath;
        final File file;
        final long size;
        final String sha1;
        final boolean isPush;

        AssetSendTask(String relativePath, File file, long size, String sha1, boolean isPush) {
            this.relativePath = relativePath;
            this.file = file;
            this.size = size;
            this.sha1 = sha1;
            this.isPush = isPush;
        }
    }

    private static class PendingUpload {
        int files;
        long bytes;
        long lastTime;

        private PendingUpload() {
        }
    }

    private static class UndoChange {
        final ArrayList<String> path;
        final byte[] data;
        final byte[] expected;

        UndoChange(ArrayList<String> path, byte[] data, byte[] expected) {
            this.path = path;
            this.data = data;
            this.expected = expected;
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
        TogetherServerNetworking.register(
            ReplayStructureRecovery.getServerReplayStructureChannel(),
            (server, player, handler, buf, sender) -> {
                ReplayStructureRecovery.Structure structure = ReplayStructureRecovery.readMetadata(buf);
                byte[] payload = new byte[buf.readableBytes()];

                buf.readBytes(payload);

                server.execute(() -> TogetherServerNetwork.applyReplayStructure(server, player, structure, payload));
            }
        );

        TogetherServerNetworking.register(
            ReplayStructureRecovery.getClientReplayStructureChannel(),
            (server, player, handler, buf, sender) -> {
                ReplayStructureRecovery.Structure structure = ReplayStructureRecovery.readMetadata(buf);

                server.execute(() -> {
                    TogetherServerNetwork.remapReplaySelections(player.getUuid(), structure, -1);
                    TogetherServerNetwork.broadcastReplaySelections(server, structure.filmId());
                });
            }
        );
    }

    /**
     * Applies a structural replay change coming from {@code sender}, then tells everyone else
     * with the film open. The payload is only trusted after its length matches the promise: a
     * list that arrives short would otherwise empty the film.
     */
    private static void applyReplayStructure(MinecraftServer server, ServerPlayerEntity sender, ReplayStructureRecovery.Structure structure, byte[] payload) {
        if (sender == null || structure == null || structure.filmId().isEmpty()) {
            return;
        }

        BaseType data = DataStorageUtils.readFromBytes(payload);

        if (!ReplayStructureRecovery.isUsableStructure(structure, data)) {
            LOGGER.warn("[BBSTogether] Dropped replay structure film=" + structure.filmId()
                + " player=" + sender.getUuid()
                + " old=" + structure.oldSize() + " new=" + structure.newSize()
                + " payload=" + (data != null && data.isList() ? data.asList().size() : "not-a-list"));
            return;
        }

        Film film = (Film) BBSMod.getFilms().load(structure.filmId());

        if (film == null) {
            return;
        }

        int localSize = film.replays.getList().size();

        try {
            if (localSize == structure.oldSize()) {
                ReplayStructureRecovery.applyMappedReplayStructure(film, structure, data);
            }
            else {
                film.replays.fromData(data);
            }
        }
        catch (Throwable throwable) {
            LOGGER.warn("[BBSTogether] Failed to apply replay structure film=" + structure.filmId()
                + " old=" + structure.oldSize() + " new=" + structure.newSize()
                + " server=" + localSize, throwable);
            return;
        }

        BBSMod.getFilms().save(structure.filmId(), film.toData().asMap());

        TogetherServerNetwork.remapReplaySelections(sender.getUuid(), structure, localSize);
        TogetherServerNetwork.broadcastReplayStructure(server, sender, structure, film);

        TogetherServerNetwork.broadcastReplaySelections(server, structure.filmId());
    }

    /** Hands the new replay list to everyone but {@code sender}, who already applied it. */
    private static void broadcastReplayStructure(MinecraftServer server, ServerPlayerEntity sender, ReplayStructureRecovery.Structure structure, Film film) {
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
            if (player == sender) {
                continue;
            }

            PacketByteBuf buf = PacketByteBufs.create();

            buf.writeUuid(sender.getUuid());
            ReplayStructureRecovery.writeMetadata(buf, structure);

            for (Replay replay : film.replays.getList()) {
                buf.writeString(replay.getId());
            }

            TogetherServerNetwork.sendChunked(player, CLIENT_REPLAY_STRUCTURE, buf);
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

                if (!structure.filmId().equals(playerEditingFilm.get(playerId))) {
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
