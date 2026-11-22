package mchorse.bbs_together.locks;

import java.util.Map;
import java.util.UUID;

/**
 * Who may edit a locked asset.
 *
 * <p>The lock owner and any BBS level-2 admin always keep edit access; these
 * modes only describe what happens to everybody else.</p>
 */
public enum AssetLockMode
{
    /** Nobody else may edit. */
    ALL,
    /** Only the players in the whitelist may edit. */
    WHITELIST,
    /** Everyone except the players in the blacklist may edit. */
    BLACKLIST;

    public static AssetLockMode byOrdinal(int ordinal)
    {
        AssetLockMode[] values = values();

        return ordinal < 0 || ordinal >= values.length ? null : values[ordinal];
    }

    /**
     * Whether a player passes this mode given the lock's two lists. {@code null} lists count
     * as empty, so a lock that never had a list added has a plain meaning.
     *
     * <p>The owner is not a special case: only the level-2 bypass in the managers applies.
     * If an owner is demoted, the lock applies to them like to everyone else, which is what
     * "nobody except level 2" means.</p>
     */
    public boolean allows(Map<UUID, String> whitelist, Map<UUID, String> blacklist, UUID playerId)
    {
        if (playerId == null)
        {
            return false;
        }

        switch (this)
        {
            case WHITELIST:
                return whitelist != null && whitelist.containsKey(playerId);
            case BLACKLIST:
                return blacklist == null || !blacklist.containsKey(playerId);
            case ALL:
            default:
                return false;
        }
    }
}
