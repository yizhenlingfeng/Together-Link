package mchorse.bbs_together.mixin;

import java.nio.file.Path;
import mchorse.bbs_mod.forms.sections.ModelFormSection;
import mchorse.bbs_mod.utils.watchdog.WatchDogEvent;
import mchorse.bbs_together.sync.ModelWatchBatch;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ModelFormSection.class, remap = false)
public class ModelFormSectionMixin {
    /** BBS measures its 100 ms delay from the start of the scan. On a slow disk every
     * directory can exceed it. Keep the other listeners (including model unloading) intact. */
    @Inject(method = "accept", at = @At("HEAD"), cancellable = true)
    private void together$skipAfterFullScan(Path path, WatchDogEvent event, CallbackInfo ci) {
        if (ModelWatchBatch.alreadyScanned((ModelFormSection) (Object) this)) ci.cancel();
    }

    @Inject(method = "initiate", at = @At("RETURN"))
    private void together$recordFullScan(CallbackInfo ci) {
        ModelWatchBatch.scanned((ModelFormSection) (Object) this);
    }
}
