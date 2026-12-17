package mchorse.bbs_together;

import mchorse.bbs_mod.BBSSettings;
import mchorse.bbs_mod.ui.framework.UIScreen;
import mchorse.bbs_mod.ui.framework.elements.utils.Batcher2D;
import mchorse.bbs_mod.ui.utils.icons.Icons;
import mchorse.bbs_together.compat.ClientCompat;
import mchorse.bbs_together.network.CoopClient;
import mchorse.bbs_together.network.TogetherClientConsent;
import mchorse.bbs_together.network.TogetherClientNetwork;
import mchorse.bbs_together.sync.FormCategorySync;
import mchorse.bbs_together.ui.TransferConsentUi;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;

@Environment(value=EnvType.CLIENT)
public class BBSTogetherModClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        TogetherClientNetwork.setup();
        BBSTogetherUndoGuard.register();
        for (var option : TogetherSettings.consentOptions()) {
            option.postCallback((value, fromFile) -> {
                if (!option.isSatisfied()) {
                    TogetherClientConsent.revoke();
                }
            });
        }
        TogetherSettings.assetSyncReceive.postCallback((value, fromFile) -> {
            if (!TogetherSettings.assetSyncReceive.get()) {
                TransferConsentUi.approvePendingChanges();
            }
        });
        TogetherSettings.assetSyncDownload.postCallback((value, fromFile) -> TogetherClientNetwork.sendSyncPref());
        BBSSettings.primaryColor.postCallback((value, fromFile) ->
            TogetherClientNetwork.sendPlayerColor(BBSSettings.primaryColor.get()));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            TransferConsentUi.promptOnJoin(client);
            TogetherClientNetwork.tickCommitColors();
            FormCategorySync.tick();
            if (client.world != null) {
                TogetherClientNetwork.interpolateCursors(ClientCompat.frameDelta(client));
            }
        });
        ClientPlayConnectionEvents.JOIN.register((handler, packetSender, client) -> TogetherClientNetwork.onJoin(handler));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> TogetherClientNetwork.onDisconnect());
        ClientCompat.registerHud(BBSTogetherModClient::renderHud);
    }

    private static void renderHud(DrawContext context) {
        if (!TogetherClientNetwork.isConnected()) return;

        // Invitations and deferred room changes also need updates while a BBS screen is open.
        CoopClient.pollPopupKeys();
        CoopClient.update();
        if (UIScreen.getCurrentMenu() != null || !TogetherClientNetwork.isConnected()) return;

        MinecraftClient client = MinecraftClient.getInstance();
        boolean showLock = TogetherClientNetwork.damageControlActive && client.player != null;
        if (CoopClient.pendingInvite == null && !showLock) return;

        Batcher2D batcher = new Batcher2D(context);
        int height = client.getWindow().getScaledHeight();
        if (CoopClient.pendingInvite != null) {
            CoopClient.renderPopup(batcher, client.getWindow().getScaledWidth(), height);
        }
        if (showLock) {
            int padding = 8;
            int y = height - Icons.LOCKED.h - padding;
            batcher.box(padding - 3, y - 3, padding + Icons.LOCKED.w + 3, y + Icons.LOCKED.h + 3, 0x55000000);
            batcher.icon(Icons.LOCKED, -1, padding, y);
        }
        batcher.flush();
    }
}

