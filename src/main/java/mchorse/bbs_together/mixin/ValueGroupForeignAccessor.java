package mchorse.bbs_together.mixin;

import mchorse.bbs_mod.data.types.BaseType;
import mchorse.bbs_mod.settings.values.core.ValueGroup;
import mchorse.bbs_together.duck.ValueGroupForeign;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

/**
 * Exposes the foreign-key map described by {@link ValueGroupForeign}. See that interface
 * for why the callback lives in {@code duck} while the injector class stays here.
 */
@Mixin(value = ValueGroup.class, remap = false)
public interface ValueGroupForeignAccessor extends ValueGroupForeign
{
    @Override
    @Accessor("foreign")
    Map<String, BaseType> bbs_together$getForeign();

    @Override
    @Accessor("foreign")
    void bbs_together$setForeign(Map<String, BaseType> foreign);
}
