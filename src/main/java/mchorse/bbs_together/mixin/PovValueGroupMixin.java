package mchorse.bbs_together.mixin;

import mchorse.bbs_mod.data.types.BaseType;
import mchorse.bbs_mod.settings.values.core.ValueGroup;
import mchorse.bbs_together.PovData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ValueGroup.class, remap = false)
public abstract class PovValueGroupMixin {
    @Inject(method = "fromData", at = @At("HEAD"))
    private void together$preservePov(BaseType data, CallbackInfo ci) {
        if (data != null && data.isMap()) PovData.registerMissing((ValueGroup) (Object) this, data.asMap());
    }
}
