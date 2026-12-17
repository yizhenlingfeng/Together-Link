package mchorse.bbs_together.mixin;

import mchorse.bbs_mod.BBSMod;
import mchorse.bbs_mod.data.DataStorageUtils;
import mchorse.bbs_mod.data.types.BaseType;
import mchorse.bbs_mod.data.types.ByteType;
import mchorse.bbs_mod.data.types.MapType;
import mchorse.bbs_mod.film.Film;
import mchorse.bbs_mod.film.FilmManager;
import mchorse.bbs_mod.film.replays.Replay;
import mchorse.bbs_mod.network.ServerNetwork;
import mchorse.bbs_mod.settings.values.core.ValueGroup;
import mchorse.bbs_mod.utils.DataPath;
import mchorse.bbs_mod.utils.PermissionUtils;
import mchorse.bbs_mod.utils.clips.Clip;
import mchorse.bbs_mod.utils.repos.RepositoryOperation;
import mchorse.bbs_together.bbsop.BbsOpDomain;
import mchorse.bbs_together.bbsop.BbsOpManager;
import mchorse.bbs_together.behaviors.ModelBlockTracker;
import mchorse.bbs_together.commits.FilmBranchStore;
import mchorse.bbs_together.commits.FilmCommitStore;
import mchorse.bbs_together.locks.AssetLockManager;
import mchorse.bbs_together.locks.AssetLockType;
import mchorse.bbs_together.locks.ClipLockGuard;
import mchorse.bbs_together.locks.KeyframeLockGuard;
import mchorse.bbs_together.network.FilmLoadContext;
import mchorse.bbs_together.network.FilmWriteGuard;
import mchorse.bbs_together.network.FilmOperations;
import mchorse.bbs_together.network.ServerCrusherPool;
import mchorse.bbs_together.network.TogetherServerNetwork;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * All ServerNetwork injections in one class: the level-0 hard stop, the model-block
 * tracker arming, the film-load player context and the per-asset lock gates.
 *
 * <p>These handlers already gate on {@code PermissionUtils.arePanelsAllowed} (global gamerule /
 * OP), but a level-0 player must be refused even when the gamerule opens editing to everyone.
 * We cancel at HEAD: model-block form/transform writes. {@code handlePlayerFormPacket} is
 * deliberately NOT blocked — it only sets the player's own morph (a browsing feature, the
 * disguise list's "become this form" action), not any editable asset.</p>
 *
 * <p>{@code handleManagerDataPacket} is reimplemented below so read operations (LOAD / KEYS /
 * BACKUPS) keep working for everybody the global gate allows, while every write branch
 * (SAVE / RENAME / DELETE / ADD_FOLDER / RENAME_FOLDER / DELETE_FOLDER) is checked against both
 * the player's film permission and the film's asset lock. This closes the hole left by the
 * {@code bbsEditing} gamerule defaulting to {@code true} and keeps a locked film locked even
 * for write paths BBS-Together does not originate itself.</p>
 */
@Mixin(value = ServerNetwork.class, remap = false)
public class ServerNetworkBbsOpMixin
{
    private static final Logger LOGGER = LoggerFactory.getLogger("bbs_together/mixin/ServerNetworkBbsOpMixin");
    /** BBS 2.6's manager-data LOAD calls {@code toData()} without a null check. */
    private static final boolean BBS_26 = FabricLoader.getInstance().getModContainer("bbs")
        .map((container) -> container.getMetadata().getVersion().getFriendlyString().startsWith("2.6"))
        .orElse(false);

    @Inject(method = "handleManagerDataPacket", at = @At("HEAD"), remap = false)
    private static void bbs$rememberFilmLoadPlayer(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf, CallbackInfo ci)
    {
        FilmLoadContext.set(player);
    }

    @Inject(method = "handleManagerDataPacket", at = @At("RETURN"), remap = false)
    private static void bbs$forgetFilmLoadPlayer(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf, CallbackInfo ci)
    {
        FilmLoadContext.clear();
    }

    /** The block position rides in the metadata of the last model-block-form chunk. */
    private static BlockPos readModelBlockPos(PacketByteBuf buf)
    {
        try
        {
            /* Chunk header: [id][index][total][size][bytes] (+ metadata on the last chunk) */
            PacketByteBuf copy = new PacketByteBuf(buf.duplicate());

            copy.readInt(); // chunk id

            int index = copy.readInt();
            int total = copy.readInt();
            int size = copy.readInt();

            copy.skipBytes(size);

            if (index == total - 1 && copy.isReadable(1))
            {
                return copy.readBlockPos();
            }
        }
        catch (Exception ignored)
        {}

        return null;
    }

    @Inject(method = "handleModelBlockFormPacket", at = @At("HEAD"), cancellable = true, remap = false)
    private static void together$blockModelBlockForm(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf, CallbackInfo ci)
    {
        if (!BbsOpManager.isAllowed(player, BbsOpDomain.MODEL_BLOCKS))
        {
            ci.cancel();

            return;
        }

        BlockPos pos = readModelBlockPos(buf);

        if (pos != null && !AssetLockManager.canEdit(player.getUuid(), AssetLockType.MODEL_BLOCK, AssetLockManager.modelBlockId(player, pos)))
        {
            AssetLockManager.notifyLocked(server, player, AssetLockType.MODEL_BLOCK);
            ci.cancel();

            return;
        }

        /* Arm the behavior tracker only for writes that are actually going to land. */
        if (pos != null)
        {
            ModelBlockTracker.arm(pos, player.getUuid());
        }
    }

    @Inject(method = "handleModelBlockTransformsPacket", at = @At("HEAD"), cancellable = true, remap = false)
    private static void together$blockModelBlockTransforms(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf, CallbackInfo ci)
    {
        if (!BbsOpManager.isAllowed(player, BbsOpDomain.MODEL_BLOCKS))
        {
            ci.cancel();
        }
    }

    /**
     * Reimplementation of BBS' film manager-data handler: reads are answered exactly like the
     * original, writes are refused when the player may not edit films or the specific film is
     * locked. The original handler is cancelled for every caller so a locked film cannot be
     * written through a stale path.
     */
    @Inject(method = "handleManagerDataPacket", at = @At("HEAD"), cancellable = true, remap = false)
    private static void together$gateManagerData(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf, CallbackInfo ci)
    {
        ci.cancel();

        /* Keep BBS's own global gate for the operations we forward. */
        if (!PermissionUtils.arePanelsAllowed(server, player))
        {
            return;
        }

        ServerCrusherPool.get(player.getUuid()).receive(buf, (bytes, packetByteBuf) ->
        {
            FilmLoadContext.set(player);

            try
            {
                MapType data = (MapType) DataStorageUtils.readFromBytes(bytes);
                int callbackId = packetByteBuf.readInt();
                int opOrdinal = packetByteBuf.readInt();

                if (opOrdinal < 0 || opOrdinal >= RepositoryOperation.values().length)
                {
                    return;
                }

                RepositoryOperation op = RepositoryOperation.values()[opOrdinal];
                FilmManager films = BBSMod.getFilms();
                boolean mayEditFilms = BbsOpManager.isAllowed(player, BbsOpDomain.FILM);
                String id = data.getString("id");

                switch (op)
                {
                    case LOAD:
                    {
                        boolean reviewed = mchorse.bbs_together.network.TogetherWire.session(player) != null
                            && !mchorse.bbs_together.network.FilmTransferServer.isLocal(server, player);
                        Film film = reviewed ? null : films.load(id);

                        if (film != null)
                        {
                            TogetherServerNetwork.recordPlayerFilmBaseline(player, id,
                                FilmBranchStore.branchOf(id, player.getUuid()), film.toData().asMap());
                        }

                        ServerNetwork.sendManagerData(player, callbackId, op, film == null ? new ByteType(false) : film.toData());
                        break;
                    }

                    case KEYS:
                    {
                        ServerNetwork.sendManagerData(player, callbackId, op, DataStorageUtils.stringListToData(films.getKeys()));
                        break;
                    }
                    case BACKUPS:
                    {
                        ServerNetwork.sendManagerData(player, callbackId, op, DataStorageUtils.stringListToData(films.getBackupKeys(id)));
                        break;
                    }

                    case SAVE:
                    {
                        if (data.getBool(TogetherServerNetwork.FILM_CREATE_KEY))
                        {
                            if (callbackId < 0)
                            {
                                return;
                            }

                            server.execute(() -> {
                                if (server.getPlayerManager().getPlayer(player.getUuid()) != player) return;
                                boolean created = together$createFilm(player, id, data.get("data"));
                                ServerNetwork.sendManagerData(player, callbackId, op, new ByteType(created));
                                if (created) TogetherServerNetwork.broadcastFilmListChanged(server, player);
                            });

                            break;
                        }

                        if (!mayEditFilms)
                        {
                            return;
                        }

                        if (!FilmWriteGuard.canWrite(player, id))
                        {
                            if (!AssetLockManager.canEdit(player.getUuid(), AssetLockType.FILM, id))
                            {
                                AssetLockManager.notifyLocked(server, player, AssetLockType.FILM);
                            }

                            return;
                        }

                        String branch = FilmBranchStore.branchOf(id, player.getUuid());

                        MapType incoming = data.getMap("data");

                        if (incoming == null)
                        {
                            return;
                        }

                        if (!ClipLockGuard.canWrite(player, id, branch, incoming))
                        {
                            return;
                        }

                        /* Merge instead of overwriting: BBS' whole-film save comes from a
                         * client that does not know about collaborators' pending edits.
                         * This only updates the working copy; the Together save packet that
                         * follows broadcasts and commits the merged film. */
                        TogetherServerNetwork.mergeAndSaveFilm(player, id, branch, incoming);
                        break;
                    }
                    case RENAME, DELETE, ADD_FOLDER, RENAME_FOLDER, DELETE_FOLDER:
                    {
                        server.execute(() -> FilmOperations.process(server, player, callbackId, op, data));
                        break;
                    }
                    default:
                        break;
                }
            }
            catch (Exception e)
            {
                LOGGER.warn("e", e);
            }
            finally
            {
                FilmLoadContext.clear();
            }
        });
    }

    @Unique
    private static boolean together$createFilm(ServerPlayerEntity player, String id, BaseType data)
    {
        if (data == null || !data.isMap() || !FilmOperations.valid(BBSMod.getFilms(), id)
            || !FilmWriteGuard.canWrite(player, id, FilmCommitStore.BRANCH_MAIN))
        {
            return false;
        }

        try
        {
            Film film = new Film();
            film.setId(id);
            film.fromData(data);
            boolean canManageLocks = BbsOpManager.canManage(player);

            for (Clip clip : film.camera.get())
            {
                ClipLockGuard.prepareCopiedClip(clip, canManageLocks);
            }

            if (!canManageLocks)
            {
                for (Replay replay : film.replays.getList())
                {
                    KeyframeLockGuard.stripLocks(replay);
                }
            }

            return FilmBranchStore.create(film);
        }
        catch (RuntimeException e)
        {
            LOGGER.warn("[BBSTogether] Failed to prepare new film " + id, e);

            return false;
        }
    }

    /**
     * BBS' native film delta path (used by actions / older clients). Reimplemented for the same
     * reason as the manager-data handler: the film id is inside the compressed payload, so the
     * lock cannot be checked without decoding it here.
     */
    @Inject(method = "handleSyncData", at = @At("HEAD"), cancellable = true, remap = false)
    private static void together$gateSyncData(MinecraftServer server, ServerPlayerEntity player, PacketByteBuf buf, CallbackInfo ci)
    {
        ci.cancel();

        if (!PermissionUtils.arePanelsAllowed(server, player))
        {
            return;
        }

        ServerCrusherPool.get(player.getUuid()).receive(buf, (bytes, packetByteBuf) ->
        {
            try
            {
                String filmId = packetByteBuf.readString();
                List<String> path = new ArrayList<>();
                int count = packetByteBuf.readInt();

                for (int i = 0; i < count; i++)
                {
                    path.add(packetByteBuf.readString());
                }

                BaseType data = DataStorageUtils.readFromBytes(bytes);

                server.execute(() ->
                {
                    if (!BbsOpManager.isAllowed(player, BbsOpDomain.FILM))
                    {
                        return;
                    }

                    if (!AssetLockManager.canEdit(player.getUuid(), AssetLockType.FILM, filmId))
                    {
                        AssetLockManager.notifyLocked(server, player, AssetLockType.FILM);
                        return;
                    }

                    BBSMod.getActions().syncData(filmId, new DataPath(path), data);
                });
            }
            catch (Exception e)
            {
                LOGGER.warn("e", e);
            }
        });
    }

    /**
     * BBS 2.6 calls {@code film.toData()} on a manager LOAD without checking for a missing
     * film, which disconnects the player. 2.7 already handles null (and sends the explicit
     * "does not exist" response), so substitute an empty film only on 2.6. The target is the
     * lambda that holds the manager-data switch; both 2.6 and 2.7 compile it to the same name.
     */
    @Redirect(
        method = "lambda$handleManagerDataPacket$24",
        at = @At(value = "INVOKE", target = "Lmchorse/bbs_mod/film/FilmManager;load(Ljava/lang/String;)Lmchorse/bbs_mod/settings/values/core/ValueGroup;"),
        require = 0,
        remap = false
    )
    private static ValueGroup together$nullFilmFix(FilmManager films, String id)
    {
        ValueGroup film = films.load(id);

        if (film == null && BBS_26)
        {
            return new Film();
        }

        return film;
    }

}
