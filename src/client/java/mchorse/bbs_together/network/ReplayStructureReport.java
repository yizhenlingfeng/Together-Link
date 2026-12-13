package mchorse.bbs_together.network;

import mchorse.bbs_together.ReplayStructureRecovery;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.network.PacketByteBuf;

/**
 * Client side of the replay-structure remap report.
 *
 * <p>Lives in a plain class rather than in {@code UIReplayListMixin} for two reasons Mixin enforces:
 * a mixin may not declare a non-private static member, and an accessor may not target another mixin.
 * The code touches no mixin state, so it does not need to be there at all.</p>
 */
public final class ReplayStructureReport
{
    private ReplayStructureReport()
    {}

    /**
     * Reports which replay the remote player kept after a structural change this client applied
     * locally. Without it their head stays on an index that now means a different replay.
     */
    public static void remapRemoteSelections(MinecraftClient client, String filmId, int oldSize, int newSize, int[] mapping, int selected)
    {
        if (client == null || client.player == null || filmId == null || filmId.isEmpty())
        {
            return;
        }

        PacketByteBuf buf = PacketByteBufs.create();

        ReplayStructureRecovery.writeMetadata(buf, new ReplayStructureRecovery.Structure(filmId, oldSize, newSize, mapping, selected));
        TogetherClientNetworking.send(ReplayStructureRecovery.getClientReplayStructureChannel(), buf);
    }
}
