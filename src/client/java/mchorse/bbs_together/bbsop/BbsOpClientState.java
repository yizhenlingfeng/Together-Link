package mchorse.bbs_together.bbsop;

import mchorse.bbs_together.locks.AssetLockClient;
import mchorse.bbs_together.network.TogetherClientNetwork;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Client-side mirror of the local player's BBS edit level, pushed by the server via
 * {@code c_bbsop_sync}. This is purely the presentation layer: every greyed-out button,
 * overlay and lock icon reads {@link #canEdit(String)}; the server
 * still re-checks on every write packet, so a tampered client cannot edit even if it hides
 * the overlay.
 *
 * <p>Restrictions only apply while connected to a BBS-Together server. In singleplayer /
 * local world everything stays unlocked, matching how the other mixins gate on
 * {@link TogetherClientNetwork#isConnected()}.</p>
 *
 * <p>The level-to-permission mapping itself lives in {@link BbsOpPermission}, shared with
 * the server; this class only adds the two things the server does not know: whether we are
 * connected at all, and whether the film currently open in the editor is locked.</p>
 */
@Environment(EnvType.CLIENT)
public final class BbsOpClientState
{
    /** Local player's level as last pushed by the server; 0 = read-only. */
    private static volatile int level = 0;
    /** Explicit domain whitelist for a restricted level-1 editor; null = unrestricted. */
    private static volatile Set<String> whitelist = null;

    private BbsOpClientState() {}

    /** Applies a full sync from the server: level plus (optionally) the domain whitelist. */
    public static void sync(int newLevel, List<String> whitelistIds)
    {
        level = newLevel;
        whitelist = whitelistIds == null ? null : new HashSet<>(whitelistIds);
    }

    public static int getLevel()
    {
        return level;
    }

    /**
     * Whether the local player may currently control the given {@link BbsOpDomain} id
     * (use {@code BbsOpDomain.X.id}). Unconnected (singleplayer) everything is allowed.
     */
    public static boolean canEdit(String domainId)
    {
        if (!TogetherClientNetwork.isConnected())
        {
            return true;
        }

        Set<String> current = whitelist;

        if (!BbsOpPermission.canEdit(level, BbsOpDomain.byId(domainId), current != null, current))
        {
            return false;
        }

        /* A per-asset lock narrows the domain further: a level-1 editor looking at a
         * locked film gets the same read-only UI a level-0 player sees. Admins bypass
         * locks above, and the server re-checks every write anyway. */
        return !(BbsOpDomain.FILM.id.equals(domainId) && AssetLockClient.isCurrentFilmLocked());
    }

    /**
     * Whether the local player may start a coop-recording invitation. Both level 1 and level 2
     * are allowed; domain whitelists only restrict what may be edited, not who may invite.
     */
    public static boolean canInviteCoop()
    {
        if (!TogetherClientNetwork.isConnected())
        {
            return true;
        }

        return level >= BbsOpPermission.LEVEL_EDITOR;
    }

    /**
     * Whether the local player may manage other players' BBS permissions: BBS level 2 only.
     * Vanilla OPs are deliberately excluded — they manage through the {@code /bbsop}
     * command instead. The server re-checks on every packet.
     */
    public static boolean canManage()
    {
        return BbsOpPermission.canManage(level);
    }

    /**
     * Whether the local player may create or change lock records (clip, keyframe and asset
     * locks): BBS level 1 and up. Level 1 may lock a free clip but cannot open, rewrite or
     * remove a lock somebody else holds, which stays a level-2 privilege; the server
     * re-checks every write (see {@code BbsOpManager.canOperateLocks}).
     */
    public static boolean canOperateLocks()
    {
        return BbsOpPermission.canOperateLocks(level);
    }

    /** Reset on disconnect, so singleplayer / local worlds never stay locked. */
    public static void reset()
    {
        level = 0;
        whitelist = null;
    }
}
