package mchorse.bbs_together;

import net.minecraft.server.MinecraftServer;

/**
 * A manager that loads its data when the server starts and writes it back when the server
 * stops. {@link BBSTogetherMod} runs every registered store through the same three Fabric
 * lifecycle events, so a new store only has to implement this and be added to the list.
 */
public interface ServerLifecycle
{
    /** Load from the world directory; the server is fully up by now. */
    void onServerStarted(MinecraftServer server);

    /** Last chance to write to disk while the server is still shutting down. */
    void onServerStopping();

    /**
     * Drop every in-memory reference. The next world may be a different save, so nothing
     * may survive here.
     */
    default void onServerStopped()
    {}
}
