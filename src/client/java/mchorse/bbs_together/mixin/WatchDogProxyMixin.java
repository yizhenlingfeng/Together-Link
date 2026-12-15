package mchorse.bbs_together.mixin;

import java.nio.file.Path;
import mchorse.bbs_mod.utils.watchdog.WatchDogEvent;
import mchorse.bbs_mod.utils.watchdog.WatchDogProxy;
import mchorse.bbs_together.sync.ModelWatchBatch;
import mchorse.bbs_together.utils.AssetPaths;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = WatchDogProxy.class, remap = false)
public class WatchDogProxyMixin {
    /** A rename publishes a real asset and deletes its staging name. Only the former is an asset. */
    @Inject(method = "accept", at = @At("HEAD"), cancellable = true)
    private void together$ignoreStagingFiles(Path path, WatchDogEvent event, CallbackInfo ci) {
        if (path.getFileName() != null && AssetPaths.isTransferTemp(path.getFileName().toString())) {
            ci.cancel();
        }
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void together$beginBatch(CallbackInfo ci) {
        ModelWatchBatch.begin();
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void together$endBatch(CallbackInfo ci) {
        ModelWatchBatch.end();
    }
}
