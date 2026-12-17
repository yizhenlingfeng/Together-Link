package mchorse.bbs_together.mixin;

import mchorse.bbs_mod.l10n.L10n;
import mchorse.bbs_mod.l10n.keys.IKey;
import mchorse.bbs_mod.ui.framework.elements.UIScrollView;
import mchorse.bbs_mod.ui.framework.elements.buttons.UIButton;
import mchorse.bbs_mod.ui.framework.elements.buttons.UIToggle;
import mchorse.bbs_mod.ui.utility.UIUtilityOverlayPanel;
import mchorse.bbs_mod.ui.utils.UI;
import mchorse.bbs_mod.ui.utils.UIConstants;
import mchorse.bbs_together.ClientInitHooks;
import mchorse.bbs_together.TogetherSettings;
import mchorse.bbs_together.network.TogetherClientNetwork;
import mchorse.bbs_together.ui.TransferConsentUi;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Environment(EnvType.CLIENT)
@Mixin(value = UIUtilityOverlayPanel.class, remap = false)
public abstract class UIUtilityOverlayPanelMixin {
    @Shadow(remap = false)
    public UIScrollView view;

    @Inject(method = "<init>", at = @At("TAIL"), remap = false)
    private void onInit(IKey title, Runnable callback, CallbackInfo ci) {
        UIToggle syncDownload = ClientInitHooks.assetSyncToggle(TogetherSettings.assetSyncDownload)
            .label(L10n.lang("bbs_together.utility.sync.download"));
        UIToggle syncUpload = ClientInitHooks.assetSyncToggle(TogetherSettings.assetSyncUpload)
            .label(L10n.lang("bbs_together.utility.sync.upload"));
        UIToggle syncReceive = ClientInitHooks.assetSyncToggle(TogetherSettings.assetSyncReceive)
            .label(L10n.lang("bbs_together.utility.sync.receive"));
        UIToggle syncProgress = new UIToggle(L10n.lang("bbs_together.utility.sync.progress"),
            TogetherSettings.assetSyncProgressBar.get(), b -> TogetherSettings.assetSyncProgressBar.set(b.getValue()));
        UIToggle syncProgressAlways = new UIToggle(L10n.lang("bbs_together.utility.sync.progress_always"),
            TogetherSettings.assetSyncProgressBarAlways.get(), b -> TogetherSettings.assetSyncProgressBarAlways.set(b.getValue()));

        UIButton consent = new UIButton(TransferConsentUi.text("title"),
            b -> TransferConsentUi.openControls(b.getContext()));
        UIButton pending = new UIButton(TransferConsentUi.text("pending"),
            b -> TransferConsentUi.openPending(b.getContext()));
        UIButton download = new UIButton(L10n.lang("bbs_together.utility.sync.btn_download"),
            b -> TogetherClientNetwork.requestModelResync());
        UIButton upload = new UIButton(L10n.lang("bbs_together.utility.sync.btn_upload"),
            b -> TogetherClientNetwork.forceUploadModels());
        boolean multiplayer = !MinecraftClient.getInstance().isConnectedToLocalServer();
        consent.setEnabled(multiplayer);
        pending.setEnabled(multiplayer);
        download.setEnabled(multiplayer);
        upload.setEnabled(multiplayer);

        this.view.add(
            UI.label(L10n.lang("bbs_together.utility.sync.title")).marginTop(UIConstants.SECTION_GAP),
            consent, pending,
            UI.row(download, upload).marginTop(0).marginBottom(4),
            UI.column(syncDownload, syncUpload, syncReceive, syncProgress, syncProgressAlways).marginBottom(8)
        );
    }
}

