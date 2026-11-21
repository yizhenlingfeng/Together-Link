package mchorse.bbs_together;

import mchorse.bbs_together.compat.CommandCompat;

import mchorse.bbs_together.compat.PlayerCompat;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import java.util.ArrayList;
import java.util.Collection;
import mchorse.bbs_together.bbsop.BbsOpDomain;
import mchorse.bbs_together.bbsop.BbsOpManager;
import mchorse.bbs_together.locks.AssetTombstones;
import mchorse.bbs_together.network.CoopSessionManager;
import mchorse.bbs_together.network.TogetherServerNetwork;
import net.minecraft.command.CommandRegistryAccess;
import net.minecraft.command.EntitySelector;
import net.minecraft.command.argument.EntityArgumentType;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class TogetherCommands {
    private static final Logger LOGGER = LoggerFactory.getLogger("bbs_together/TogetherCommands");
    public static void register(CommandDispatcher<ServerCommandSource> dispatcher, CommandRegistryAccess registryAccess, CommandManager.RegistrationEnvironment env) {
        RequiredArgumentBuilder<ServerCommandSource, EntitySelector> target = CommandManager.argument("targets", EntityArgumentType.players());
        target.executes(ctx -> {
            Collection<ServerPlayerEntity> players = EntityArgumentType.getPlayers(ctx, "targets");
            ServerCommandSource source = ctx.getSource();
            /* Coop recording sessions own their members' recording flow; the command must
             * not remote-toggle someone a coop session is driving (double bookkeeping). */
            players = players.stream()
                .filter(p -> !CoopSessionManager.isPlayerInSession(p.getUuid()))
                .collect(java.util.stream.Collectors.toList());
            boolean anyRecording = players.stream().anyMatch(TogetherServerNetwork::isPlayerRecording);
            if (anyRecording) {
                ArrayList<ServerPlayerEntity> stopping = new ArrayList<ServerPlayerEntity>();
                for (ServerPlayerEntity player : players) {
                    if (!TogetherServerNetwork.isPlayerRecording(player)) continue;
                    stopping.add(player);
                }
                TogetherServerNetwork.beginRecordingSession(stopping);
                for (ServerPlayerEntity player : stopping) {
                    TogetherServerNetwork.sendToggleRecording(player, false);
                }
            } else {
                for (ServerPlayerEntity player : players) {
                    TogetherServerNetwork.sendToggleRecording(player, true);
                }
            }
            return players.size();
        });
        dispatcher.register(((LiteralArgumentBuilder<ServerCommandSource>)CommandManager.literal("bbstogether").requires(src -> CommandCompat.hasPermission(src, 2))).then(CommandManager.literal("record").then(target)));

        /* /bbstogether restore <model> — clear a persistent delete tombstone so a model
         * may be uploaded again. The deleted files themselves are not recreated. */
        dispatcher.register(((LiteralArgumentBuilder<ServerCommandSource>)CommandManager.literal("bbstogether")
            .requires(src -> CommandCompat.hasPermission(src, 2) || (src.getPlayer() != null && BbsOpManager.canManage(src.getPlayer()))))
            .then(CommandManager.literal("restore").then(CommandManager.argument("model", StringArgumentType.greedyString()).executes(ctx -> {
                String modelId = StringArgumentType.getString(ctx, "model");
                ServerCommandSource source = ctx.getSource();

                if (!AssetTombstones.restore(modelId)) {
                    source.sendError(Text.translatable("bbs_together.command.restore.none", modelId));
                    return 0;
                }

                TogetherServerNetwork.broadcastAssetsChanged(source.getServer());
                source.sendFeedback(() -> Text.translatable("bbs_together.command.restore.done", modelId), true);
                return 1;
            }))));

        /* E1: /bbstogether diag — where the asset bytes are going right now. */
        dispatcher.register(((LiteralArgumentBuilder<ServerCommandSource>)CommandManager.literal("bbstogether").requires(src -> CommandCompat.hasPermission(src, 2))).then(CommandManager.literal("diag").executes(ctx -> {
            for (Text line : TogetherServerNetwork.diagLines(ctx.getSource().getServer())) {
                ctx.getSource().sendFeedback(() -> line, false);
            }
            return 1;
        })));

        /* /bbsop <player> [level] — set or query a player's BBS edit permission (0 = read-only). */
        RequiredArgumentBuilder<ServerCommandSource, EntitySelector> bbsopTarget = CommandManager.argument("targets", EntityArgumentType.players());
        /* No level argument -> query current level. */
        bbsopTarget.executes(ctx -> {
            Collection<ServerPlayerEntity> players = EntityArgumentType.getPlayers(ctx, "targets");
            ServerCommandSource source = ctx.getSource();
            for (ServerPlayerEntity player : players) {
                int level = BbsOpManager.get(player.getUuid());
                source.sendFeedback(() -> Text.translatable("bbs_together.command.bbsop.query", PlayerCompat.name(player.getGameProfile()), level), false);
            }
            return players.size();
        });
        /* With a level argument -> set it. */
        bbsopTarget.then(CommandManager.argument("level", IntegerArgumentType.integer(0, 2)).executes(ctx -> {
            Collection<ServerPlayerEntity> players = EntityArgumentType.getPlayers(ctx, "targets");
            int level = IntegerArgumentType.getInteger(ctx, "level");
            ServerCommandSource source = ctx.getSource();
            for (ServerPlayerEntity player : players) {
                BbsOpManager.set(player.getUuid(), level);
                source.sendFeedback(() -> Text.translatable("bbs_together.command.bbsop.set", PlayerCompat.name(player.getGameProfile()), level), false);
                LOGGER.warn("[BBSTogether] " + source.getName() + " set " + PlayerCompat.name(player.getGameProfile()) + " BBS op level to " + level);
            }
            /* Push immediately so every online client refreshes its UI lock state. */
            BbsOpManager.syncToAll(source.getServer());
            TogetherServerNetwork.broadcastPermissions(source.getServer());
            return players.size();
        }));
        /* /bbsop <player> grant <domain> <allow|deny> — control one editable domain of a level-1 player. */
        bbsopTarget.then(CommandManager.literal("grant").then(CommandManager.argument("domain", StringArgumentType.word()).then(CommandManager.argument("mode", StringArgumentType.word()).executes(ctx -> {
            Collection<ServerPlayerEntity> players = EntityArgumentType.getPlayers(ctx, "targets");
            String domainId = StringArgumentType.getString(ctx, "domain");
            String mode = StringArgumentType.getString(ctx, "mode");
            ServerCommandSource source = ctx.getSource();
            mchorse.bbs_together.bbsop.BbsOpDomain domain = BbsOpDomain.byId(domainId);
            if (domain == null) {
                source.sendError(Text.translatable("bbs_together.command.bbsop.unknown_domain", domainId));
                return 0;
            }
            boolean allowed;
            if (mode.equalsIgnoreCase("allow") || mode.equalsIgnoreCase("on") || mode.equalsIgnoreCase("true")) {
                allowed = true;
            } else if (mode.equalsIgnoreCase("deny") || mode.equalsIgnoreCase("off") || mode.equalsIgnoreCase("false")) {
                allowed = false;
            } else {
                source.sendError(Text.translatable("bbs_together.command.bbsop.bad_mode"));
                return 0;
            }
            for (ServerPlayerEntity player : players) {
                BbsOpManager.setGrant(player.getUuid(), domain, allowed);
                source.sendFeedback(() -> Text.translatable(allowed ? "bbs_together.command.bbsop.granted" : "bbs_together.command.bbsop.denied", domain.id, PlayerCompat.name(player.getGameProfile())), false);
            }
            BbsOpManager.syncToAll(source.getServer());
            return players.size();
        })).then(CommandManager.literal("reset").executes(ctx -> {
            Collection<ServerPlayerEntity> players = EntityArgumentType.getPlayers(ctx, "targets");
            ServerCommandSource source = ctx.getSource();
            for (ServerPlayerEntity player : players) {
                BbsOpManager.resetGrants(player.getUuid());
                source.sendFeedback(() -> Text.translatable("bbs_together.command.bbsop.reset", PlayerCompat.name(player.getGameProfile())), false);
            }
            BbsOpManager.syncToAll(source.getServer());
            return players.size();
        }))));
        dispatcher.register(((LiteralArgumentBuilder<ServerCommandSource>)CommandManager.literal("bbsop").requires(TogetherCommands::canUseBbsOp)).then(bbsopTarget));
    }

    /**
     * /bbsop gate: server console (or command blocks), vanilla OP level 2+ (the server
     * owner), or a player whose BBS op level is 2. Everyone else — including plain
     * vanilla OPs of lower level and BBS level-1 editors — is rejected.
     */
    private static boolean canUseBbsOp(ServerCommandSource source) {
        if (!source.isExecutedByPlayer()) {
            return true;
        }
        if (CommandCompat.hasPermission(source, 2)) {
            return true;
        }
        ServerPlayerEntity player = source.getPlayer();
        return BbsOpManager.get(player.getUuid()) == BbsOpManager.LEVEL_ADMIN;
    }
}
