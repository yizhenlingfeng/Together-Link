package mchorse.bbs_together.mixin;

import mchorse.bbs_mod.ui.dashboard.UIDashboard;
import mchorse.bbs_mod.ui.framework.UIBaseMenu;
import mchorse.bbs_mod.ui.framework.UIRenderingContext;
import mchorse.bbs_mod.ui.utils.icons.Icons;
import mchorse.bbs_together.FilmSnapshotClient;
import mchorse.bbs_together.network.TogetherClientNetwork;
import mchorse.bbs_together.ui.TransferConsentUi;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Environment(value=EnvType.CLIENT)
@Mixin(value={UIDashboard.class}, remap=false)
public class UIDashboardMixin {
    @Inject(method={"onOpen"}, at={@At(value="HEAD")}, remap=false)
    private void togetherMarkSmallReenter(UIBaseMenu oldMenu, CallbackInfo ci) {
        if (oldMenu == (Object) this || !TogetherClientNetwork.isConnected()) {
            return;
        }
        FilmSnapshotClient.markSmallReenterAppearJoinSuppressed();
    }

    @Inject(method={"onOpen"}, at={@At(value="TAIL")}, remap=false)
    private void onDashboardOpen(UIBaseMenu oldMenu, CallbackInfo ci) {
        if (oldMenu != (Object) this && TogetherClientNetwork.isConnected()) {
            TogetherClientNetwork.sendFilmScreen("open");
            FilmSnapshotClient.sendCachedFilmSmallReenter();
        }
    }

    @Inject(method={"onClose"}, at={@At(value="HEAD")}, remap=false)
    private void togetherSmallExitSave(UIBaseMenu nextMenu, CallbackInfo ci) {
        if (nextMenu == (Object) this || !TogetherClientNetwork.isConnected()) {
            return;
        }
        FilmSnapshotClient.sendCachedFilmSmallExit();
    }

    @Inject(method={"onClose"}, at={@At(value="TAIL")}, remap=false)
    private void onDashboardClose(UIBaseMenu nextMenu, CallbackInfo ci) {
        if (nextMenu != (Object) this && TogetherClientNetwork.isConnected()) {
            TogetherClientNetwork.sendFilmScreen("");
        }
    }

    @Inject(method={"preRenderMenu"}, at={@At(value="TAIL")}, remap=false)
    private void onPreRenderMenu(UIRenderingContext context, CallbackInfo ci) {
        UIDashboard dashboard = (UIDashboard) (Object) this;
        TransferConsentUi.showNext(dashboard.context);
        if (!TogetherClientNetwork.isConnected() || TogetherClientNetwork.playersInFilmScreen.isEmpty()) {
            return;
        }
        int padding = 8;
        int y = dashboard.height - Icons.LOCKED.h - padding;
        context.batcher.box(padding - 3, y - 3, padding + Icons.LOCKED.w + 3, y + Icons.LOCKED.h + 3, 0x55000000);
        context.batcher.icon(Icons.LOCKED, -1, padding, y);
    }
}

