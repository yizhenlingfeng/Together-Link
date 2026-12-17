package mchorse.bbs_together.mixin;

import java.nio.file.Path;
import mchorse.bbs_mod.forms.sections.ModelFormSection;
import mchorse.bbs_mod.utils.watchdog.WatchDogEvent;
import mchorse.bbs_together.sync.ModelWatchBatch;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ModelFormSection.class, remap = false)
public class ModelFormSectionMixin {
    @Unique
    private final ModelWatchBatch together$modelBatch = new ModelWatchBatch();

    // A full scan can outlast BBS's 100 ms debounce. Other listeners still need each event.
    @Inject(method = "accept", at = @At("HEAD"), cancellable = true)
    private void together$skipAfterFullScan(Path path, WatchDogEvent event, CallbackInfo ci) {
        if (together$modelBatch.alreadyScanned()) ci.cancel();
    }

    @Inject(method = "initiate", at = @At("RETURN"))
    private void together$recordFullScan(CallbackInfo ci) {
        together$modelBatch.recordScan();
    }
}
