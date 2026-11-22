package mchorse.bbs_together.locks;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One locked asset: who locked it, how it is locked, and the two player lists
 * that back the whitelist / blacklist modes.
 *
 * <p>Both lists are kept even while the other mode is active, so switching a
 * lock from "only these players" to "everybody but these players" does not throw
 * away the list the owner already picked.</p>
 */
public class AssetLock
{
    public final AssetLockType type;
    public final String assetId;
    public UUID owner;
    public String ownerName = "";
    public AssetLockMode mode = AssetLockMode.ALL;

    /** Players explicitly allowed when {@link #mode} is {@link AssetLockMode#WHITELIST}. */
    public final Map<UUID, String> whitelist = new ConcurrentHashMap<>();
    /** Players explicitly denied when {@link #mode} is {@link AssetLockMode#BLACKLIST}. */
    public final Map<UUID, String> blacklist = new ConcurrentHashMap<>();

    public AssetLock(AssetLockType type, String assetId)
    {
        this.type = type;
        this.assetId = assetId;
    }

    public Map<UUID, String> listFor(AssetLockMode mode)
    {
        return mode == AssetLockMode.WHITELIST ? this.whitelist : this.blacklist;
    }

    public boolean allows(UUID playerId)
    {
        return this.mode.allows(this.whitelist, this.blacklist, playerId);
    }
}
