package mchorse.bbs_together.mixin;

import mchorse.bbs_mod.film.Film;
import mchorse.bbs_mod.ui.dashboard.panels.UIDataDashboardPanel;
import mchorse.bbs_mod.ui.film.UIFilmPanel;
import mchorse.bbs_mod.ui.framework.UIContext;
import mchorse.bbs_together.FilmSnapshotClient;
import mchorse.bbs_together.RecordingSyncGate;
import mchorse.bbs_together.ReplayBackupSlots;
import mchorse.bbs_together.network.TogetherClientNetwork;
import mchorse.bbs_together.network.TogetherEditSyncQueue;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Environment(EnvType.CLIENT)
@Mixin(value = UIDataDashboardPanel.class, remap = false)
public class UIFilmPanelSaveSyncMixin {
    @Unique
    private boolean together$periodicSave;

    @Inject(method = "checkPeriodicSave", at = @At("HEAD"))
    private void together$beginPeriodicSave(UIContext context, CallbackInfo ci) {
        together$periodicSave = true;
    }

    @Inject(method = "checkPeriodicSave", at = @At("RETURN"))
    private void together$endPeriodicSave(UIContext context, CallbackInfo ci) {
        together$periodicSave = false;
    }

    @Inject(method = "forceSave", at = @At("TAIL"))
    private void together$syncFilmSave(CallbackInfo ci) {
        if (!TogetherClientNetwork.isConnected() || !((Object) this instanceof UIFilmPanel panel)) {
            return;
        }
        Film film = panel.getData();
        if (film == null) return;
        if (together$periodicSave) {
            ReplayBackupSlots.writePeriodicClientBackup(film);
            return;
        }
        if (TogetherClientNetwork.recordingSessionActive
            || RecordingSyncGate.shouldSuppressFullFilmSaveAfterRecording()
            || FilmSnapshotClient.consumeCloseSaveBroadcastSuppressed(film.getId())) {
            return;
        }
        TogetherEditSyncQueue.flushNow(panel);
        TogetherClientNetwork.sendFilmSaveSync(film.getId(), film, true);
        TogetherEditSyncQueue.markCommitted();
    }
}

