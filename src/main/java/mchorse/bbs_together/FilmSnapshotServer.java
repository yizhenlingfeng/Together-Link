package mchorse.bbs_together;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import mchorse.bbs_mod.data.DataStorageUtils;
import mchorse.bbs_mod.data.types.BaseType;
import mchorse.bbs_mod.data.types.MapType;
import mchorse.bbs_together.bbsop.BbsOpDomain;
import mchorse.bbs_together.bbsop.BbsOpManager;
import mchorse.bbs_together.commits.FilmBranchStore;
import mchorse.bbs_together.locks.AssetLockManager;
import mchorse.bbs_together.locks.AssetLockType;
import mchorse.bbs_together.locks.ClipLockGuard;
import mchorse.bbs_together.network.FilmWriteGuard;
import mchorse.bbs_together.network.TogetherServerNetwork;
import mchorse.bbs_together.network.TogetherServerNetworking;
import mchorse.bbs_together.network.TogetherWire;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Editor membership and full snapshots taken on exit or before recording. */
public final class FilmSnapshotServer {
    private static final Logger LOGGER = LoggerFactory.getLogger("bbs_together/FilmSnapshotServer");
    private static final Map<UUID, String> EDITORS = new HashMap<>();
    private static final Map<Branch, Long> BASELINES = new HashMap<>();
    private static boolean registered;

    private record Branch(String film, String name) {}

    private FilmSnapshotServer() {}

    public static void registerReceivers() {
        if (registered) return;
        registered = true;
        TogetherServerNetworking.register(FilmChannels.SERVER_FILM_JOIN_REQUEST, (server, player, handler, buf, reply) -> {
            UUID session = TogetherWire.session(player);
            String film = buf.readString();
            server.execute(() -> {
                if (!TogetherWire.active(player, session)) return;
                if (film.isEmpty()) {
                    leave(player.getUuid());
                } else {
                    EDITORS.put(player.getUuid(), film);
                    TogetherServerNetwork.syncFilmBranchState(server, player, film);
                }
            });
        });
        registerSnapshot(FilmChannels.SERVER_FILM_LEAVE_SNAPSHOT, false);
        registerSnapshot(FilmChannels.SERVER_RECORDING_BASELINE_SNAPSHOT, true);
    }

    private static void registerSnapshot(Identifier channel, boolean recording) {
        TogetherServerNetworking.register(channel, (server, player, handler, buf, reply) -> {
            UUID session = TogetherWire.session(player);
            TogetherServerNetwork.receiveCrusher(player, buf, (bytes, tail) -> {
                if (bytes == null || bytes.length == 0) return;
                String film;
                String branch;
                try {
                    film = tail.readString();
                    branch = tail.readString(128);
                    if (film.isEmpty() || branch.isEmpty() || tail.isReadable()) return;
                } catch (RuntimeException e) {
                    LOGGER.warn("Invalid film snapshot header from {}", player.getUuid(), e);
                    return;
                }
                server.execute(() -> {
                    if (TogetherWire.active(player, session)) {
                        applySnapshot(server, player, film, branch, recording, bytes);
                    }
                });
            });
        });
    }

    private static void applySnapshot(MinecraftServer server, ServerPlayerEntity player, String film,
                                      String branch, boolean recording, byte[] bytes) {
        UUID id = player.getUuid();
        if (!branch.equals(FilmBranchStore.branchOf(film, id))) return;
        if (recording && !BbsOpManager.isAllowed(player, BbsOpDomain.RECORD)) return;
        if (!FilmWriteGuard.canWrite(player, film, branch)) {
            if (!AssetLockManager.canEdit(id, AssetLockType.FILM, film)) {
                AssetLockManager.notifyLocked(server, player, AssetLockType.FILM);
            }
            return;
        }
        Branch key = new Branch(film, branch);
        long now = System.currentTimeMillis();
        if (recording && now - BASELINES.getOrDefault(key, 0L) < 2000L) return;

        BaseType payload;
        try {
            payload = DataStorageUtils.readFromBytes(bytes);
        } catch (RuntimeException e) {
            LOGGER.warn("Invalid snapshot for film {} from {}", film, id, e);
            return;
        }
        if (payload == null || !payload.isMap()) return;
        MapType data = payload.asMap();
        if (!ClipLockGuard.canWrite(player, film, branch, data)) return;
        /* A player's exit snapshot is also a whole-film save from a possibly stale copy.
         * Merge it into the working copy instead of replacing collaborators' edits. */
        MapType merged = TogetherServerNetwork.mergeAndSaveFilm(player, film, branch, data);
        if (merged == null) return;
        if (recording) {
            BASELINES.put(key, now);
            return;
        }
        EDITORS.remove(id, film);
        for (var editor : EDITORS.entrySet()) {
            if (film.equals(editor.getValue()) && branch.equals(FilmBranchStore.branchOf(film, editor.getKey()))) return;
        }
        TogetherServerNetwork.broadcastFilmSaved(server, film, branch, merged);
    }

    public static void leave(UUID player) {
        EDITORS.remove(player);
    }

    public static void resetState() {
        EDITORS.clear();
        BASELINES.clear();
    }
}
