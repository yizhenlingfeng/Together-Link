package mchorse.bbs_together.bbsop;

import java.util.Set;

/**
 * The one place that decides what a BBS permission level means.
 *
 * <p>Levels: 0 = read-only, 1 = editor (every {@link BbsOpDomain} unless the admin
 * restricted the player to a whitelist), 2 = admin (everything, including managing other
 * players and bypassing locks). Server ({@link BbsOpManager}) and client
 * ({@code BbsOpClientState}) both answer through the static functions below, so the two
 * sides cannot drift apart, and the role checks ({@code canManage}, {@code canOperateLocks})
 * exist exactly once.</p>
 */
public final class BbsOpPermission
{
    /** Level 0: read-only (browse + download, no upload/edit). */
    public static final int LEVEL_READ_ONLY = 0;
    /** Level 1: editor — full editing by default, restricted by the domain whitelist when set. */
    public static final int LEVEL_EDITOR = 1;
    /** Level 2: admin — edits everything and manages other players' BBS permissions. */
    public static final int LEVEL_ADMIN = 2;

    private BbsOpPermission() {}

    /**
     * Whether a player of this level may control the given domain. Level 2 always, level 0
     * never, level 1 unless the whitelist (evaluated only when a whitelist exists) denies it.
     */
    public static boolean canEdit(int level, BbsOpDomain domain, boolean whitelisted, Set<String> whitelist)
    {
        if (level >= LEVEL_ADMIN)
        {
            return true;
        }

        if (level <= LEVEL_READ_ONLY)
        {
            return false;
        }

        return !whitelisted || whitelist.contains(domain.id);
    }

    /** Whether the player may manage other players' BBS permissions: level 2 only. */
    public static boolean canManage(int level)
    {
        return level >= LEVEL_ADMIN;
    }

    /**
     * Whether the player may create, change or remove asset, clip and keyframe locks:
     * level 1 and up. The level-2 right to bypass somebody else's lock is checked where
     * reads are guarded, not here.
     */
    public static boolean canOperateLocks(int level)
    {
        return level >= LEVEL_EDITOR;
    }

    /** Clamps a requested level into the supported range. */
    public static int clamp(int level)
    {
        if (level < LEVEL_READ_ONLY)
        {
            return LEVEL_READ_ONLY;
        }

        return Math.min(level, LEVEL_ADMIN);
    }
}
