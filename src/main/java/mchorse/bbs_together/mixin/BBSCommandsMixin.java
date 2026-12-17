package mchorse.bbs_together.mixin;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import mchorse.bbs_mod.BBSCommands;
import mchorse.bbs_together.compat.CommandCompat;
import mchorse.bbs_together.network.TogetherServerNetwork;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.command.CommandManager;
import net.minecraft.text.Text;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.command.CommandRegistryAccess;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value={BBSCommands.class}, remap=false)
public class BBSCommandsMixin {
    @Inject(method="register", at=@At("TAIL"), remap=false)
    private static void onRegister(CommandDispatcher<ServerCommandSource> dispatcher, CommandRegistryAccess registry,
                                   CommandManager.RegistrationEnvironment environment, CallbackInfo ci) {
        dispatcher.register(CommandManager.literal("bbstogether")
            .then(CommandManager.literal("upload")
                .requires(source -> CommandCompat.hasPermission(source, 2))
                .executes(BBSCommandsMixin::together_updateAssets)));
    }

    private static int together_updateAssets(CommandContext<ServerCommandSource> context) throws CommandSyntaxException {
        ServerCommandSource source = context.getSource();
        ServerPlayerEntity requester = source.getPlayerOrThrow();
        MinecraftServer server = source.getServer();
        TogetherServerNetwork.sendAssetManifest(server, requester);
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
            if (player != requester) TogetherServerNetwork.sendAssetManifest(server, player);
        }
        source.sendFeedback(() -> Text.translatable("bbs_together.command.upload.refreshed"), false);
        return 1;
    }
}

