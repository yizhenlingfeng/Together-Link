package mchorse.bbs_together.network;

import mchorse.bbs_mod.BBSMod;
import mchorse.bbs_mod.data.types.ByteType;
import mchorse.bbs_mod.data.types.MapType;
import mchorse.bbs_mod.film.FilmManager;
import mchorse.bbs_mod.network.ServerNetwork;
import mchorse.bbs_mod.utils.PermissionUtils;
import mchorse.bbs_mod.utils.repos.RepositoryOperation;
import mchorse.bbs_together.commits.FilmBranchStore;
import mchorse.bbs_together.commits.FilmCommitStore;
import mchorse.bbs_together.locks.AssetLockManager;
import mchorse.bbs_together.locks.AssetLockType;
import mchorse.bbs_together.utils.AssetPaths;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/** Complete the BBS operation and its dependent side effects once, on the server thread. */
public final class FilmOperations {
    private static final Logger LOGGER = LoggerFactory.getLogger(FilmOperations.class);

    private FilmOperations() {}

    public static void process(MinecraftServer server, ServerPlayerEntity player, int callback,
                               RepositoryOperation op, MapType data) {
        if (server.getPlayerManager().getPlayer(player.getUuid()) != player) return;
        boolean success = false;
        try {
            if (PermissionUtils.arePanelsAllowed(server, player)) {
                success = apply(server, player, BBSMod.getFilms(), op, data);
            }
        } catch (RuntimeException error) {
            LOGGER.warn("Film operation {} failed", op, error);
        }
        if (callback >= 0) ServerNetwork.sendManagerData(player, callback, op, new ByteType(success));
    }

    private static boolean apply(MinecraftServer server, ServerPlayerEntity player, FilmManager films,
                                 RepositoryOperation op, MapType data) {
        String id = data.getString("id");
        String from = data.getString("from");
        String to = data.getString("to");
        switch (op) {
            case RENAME -> {
                if (!valid(films, from) || !valid(films, to) || films.exists(to)
                    || !FilmWriteGuard.canWrite(player, from) || !FilmWriteGuard.canWrite(player, to)
                    || !FilmCommitStore.prepareRename(from, to) || !films.rename(from, to)) return false;
                if (!FilmCommitStore.renameFilm(from, to, false)) {
                    if (!films.rename(to, from)) LOGGER.error("Could not revert failed film rename {} to {}", from, to);
                    return false;
                }
                renamed(server, player, from, to);
            }
            case DELETE -> {
                if (!valid(films, id) || !FilmWriteGuard.canWrite(player, id) || !films.delete(id)) return false;
                AssetLockManager.removeForAsset(AssetLockType.FILM, id);
                FilmCommitStore.deleteFilm(id);
                FilmBranchStore.forgetFilm(id);
                TogetherServerNetwork.applyFilmDeleteRuntime(server, id);
            }
            case RENAME_FOLDER -> {
                String source = trimSlash(from);
                String target = trimSlash(to);
                if (!valid(films, source) || !valid(films, target) || films.getFolder(target).exists()
                    || !FilmWriteGuard.canWriteFolder(player, source)) return false;
                List<String> affected = films.getKeys().stream().filter(key -> !key.endsWith("/") && key.startsWith(source + "/")).toList();
                for (String key : affected) {
                    String destination = target + key.substring(source.length());
                    if (!valid(films, destination) || !FilmWriteGuard.canWrite(player, destination)
                        || !FilmCommitStore.prepareRename(key, destination)) return false;
                }
                if (!films.renameFolder(source, target)) return false;
                for (String key : affected) {
                    String destination = target + key.substring(source.length());
                    FilmCommitStore.renameFilm(key, destination, true);
                    renamed(server, null, key, destination);
                }
                if (affected.isEmpty()) TogetherServerNetwork.broadcastFilmListChanged(server, player);
            }
            case ADD_FOLDER, DELETE_FOLDER -> {
                String folder = trimSlash(data.getString("folder"));
                if (!valid(films, folder) || !FilmWriteGuard.canWriteFolder(player, folder)) return false;
                // BBS deletes only empty directories. A failed delete must never purge descendants.
                boolean changed = op == RepositoryOperation.ADD_FOLDER ? films.addFolder(folder) : films.deleteFolder(folder);
                if (!changed) return false;
                TogetherServerNetwork.broadcastFilmListChanged(server, player);
            }
            default -> { return false; }
        }
        return true;
    }

    public static boolean valid(FilmManager films, String name) {
        return name != null && !name.isBlank() && name.length() <= 512
            && AssetPaths.resolveSafe(films.getFolder(), name) != null;
    }

    private static String trimSlash(String path) {
        return path != null && path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
    }

    private static void renamed(MinecraftServer server, ServerPlayerEntity player, String from, String to) {
        AssetLockManager.rename(AssetLockType.FILM, from, to);
        FilmBranchStore.renameFilm(from, to);
        TogetherServerNetwork.applyFilmRenameRuntime(server, from, to, player == null ? null : player.getUuid());
    }
}
