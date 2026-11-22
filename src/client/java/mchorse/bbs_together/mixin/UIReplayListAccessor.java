/* Access to static helpers of the client mixin UIReplayListMixin.
 *
 * Mixin only allows private static members in a mixin class, but TogetherClientNetwork (a plain
 * class in the same source set) needs to call one of them, so the private method is reached through
 * a @Invoker instead of being widened to public.
 */
package mchorse.bbs_together.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import mchorse.bbs_together.mixin.UIReplayListMixin;
import net.minecraft.client.MinecraftClient;

@Mixin(value = UIReplayListMixin.class, remap = false)
public interface UIReplayListAccessor
{
    @Invoker("together_remapRemoteSelections")
    static void callRemapRemoteSelections(MinecraftClient client, String filmId, int oldSize, int newSize, int[] mapping, int selected)
    {
        throw new AssertionError();
    }
}
