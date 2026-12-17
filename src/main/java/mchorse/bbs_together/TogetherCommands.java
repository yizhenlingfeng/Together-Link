package mchorse.bbs_together;

import mchorse.bbs_together.compat.CommandCompat;

import mchorse.bbs_together.compat.PlayerCompat;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import java.util.Collection;
import mchorse.bbs_together.bbsop.BbsOpDomain;
import mchorse.bbs_together.bbsop.BbsOpManager;
import mchorse.bbs_together.network.CoopSessionManager;
import mchorse.bbs_together.network.TogetherServerNetwork;
import mchorse.bbs_together.network.TogetherWire;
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
            var players = EntityArgumentType.getPlayers(ctx, "targets").stream()
                .filter(player -> TogetherWire.session(player) != null && !CoopSessionManager.isPlayerInSession(player.getUuid()))
                .toList();
            boolean stop = players.stream().anyMatch(TogetherServerNetwork::isPlayerRecording);
            for (ServerPlayerEntity player : players) {
                if (!stop || TogetherServerNetwork.isPlayerRecording(player)) {
                    TogetherServerNetwork.sendToggleRecording(player, !stop);
                }
            }
            return players.size();
        });
        var together = CommandManager.literal("bbstogether").requires(TogetherCommands::canUseBbsOp);
        together.then(CommandManager.literal("record").requires(src -> CommandCompat.hasPermission(src, 2)).then(target));

        var assets = CommandManager.literal("asset");
        assets.then(CommandManager.literal("info").then(CommandManager.argument("path", StringArgumentType.greedyString())
            .executes(ctx -> TogetherServerNetwork.manageAsset(ctx.getSource(), "info",
                StringArgumentType.getString(ctx, "path"), ""))));
        for (String operation : java.util.List.of("delete", "restore", "rollback")) {
            assets.then(CommandManager.literal(operation).then(CommandManager.argument("revision", StringArgumentType.word())
                .then(CommandManager.argument("path", StringArgumentType.greedyString()).executes(ctx ->
                    TogetherServerNetwork.manageAsset(ctx.getSource(), operation, StringArgumentType.getString(ctx, "path"),
                        StringArgumentType.getString(ctx, "revision"))))));
        }
        together.then(assets);
        together.then(CommandManager.literal("restore").then(CommandManager.argument("model", StringArgumentType.greedyString()).executes(ctx -> {
            String modelId = StringArgumentType.getString(ctx, "model");
            ServerCommandSource source = ctx.getSource();

            if (!TogetherServerNetwork.restoreServerModel(modelId)) {
                source.sendError(Text.translatable("bbs_together.command.restore.none", modelId));
                return 0;
            }

            TogetherServerNetwork.broadcastAssetsChanged(source.getServer());
            source.sendFeedback(() -> Text.translatable("bbs_together.command.restore.done", modelId), true);
            return 1;
        })));

        /* E1: /bbstogether diag — where the asset bytes are going right now. */
        together.then(CommandManager.literal("diag").requires(src -> CommandCompat.hasPermission(src, 2)).executes(ctx -> {
            for (Text line : TogetherServerNetwork.diagLines(ctx.getSource().getServer())) {
                ctx.getSource().sendFeedback(() -> line, false);
            }
            return 1;
        }));
        dispatcher.register(together);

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
