package mchorse.bbs_together.network;

import mchorse.bbs_mod.data.types.BaseType;
import mchorse.bbs_mod.data.types.ListType;
import mchorse.bbs_mod.data.types.MapType;
import mchorse.bbs_together.commits.FilmDiffBuilder;
import mchorse.bbs_together.locks.ClipLockData;
import mchorse.bbs_together.locks.KeyframeLockData;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Three-way merge of a full film payload saved by a player into the server's current working copy.
 *
 * <p>The BBS client always sends a whole film when it saves, and it does not know about edits made
 * by collaborators in the meantime. Merging by base / incoming / stored keeps those edits:</p>
 * <ul>
 *     <li>{@code base}: the last film state this player actually received or edited from;</li>
 *     <li>{@code incoming}: the film the player just saved;</li>
 *     <li>{@code stored}: the server's current working copy.</li>
 * </ul>
 *
 * <p>This class only works on data maps, so it can be tested without Minecraft running.</p>
 */
public final class FilmSaveMerge
{
    private static final String KIND_ROOT = "root";
    private static final String KIND_REPLAY = "replay";
    private static final String KIND_CHANNEL_MAP = "channel_map";
    private static final String KIND_CHANNEL = "channel";
    private static final String KIND_PROPERTIES = "properties";
    private static final String KIND_TRACK = "track";
    private static final String KIND_GENERIC = "generic";

    private static final String TIME_SPENT = "time_spent_active";
    private static final String CREATED_AT = "created_at";
    private static final String PROPERTIES = "properties";
    private static final String LOOPS = "loops";
    private static final String TICK = "tick";
    private static final String ID = FilmDiffBuilder.ID;

    private interface KeyFn
    {
        String key(MapType map);
    }

    private static final KeyFn ID_KEY = map ->
    {
        BaseType id = map.get(ID);

        return id != null && id.isString() && !id.asString().isEmpty() ? id.asString() : null;
    };

    private static final KeyFn TRACK_KEY = FilmDiffBuilder::trackKey;

    private static final KeyFn KEYFRAME_TICK_KEY = map ->
    {
        BaseType tick = map.get(TICK);

        return tick != null && tick.isNumeric() ? Double.toString(tick.asNumeric().doubleValue()) : null;
    };

    private FilmSaveMerge()
    {}

    /**
     * @param base           the player's last known film data (may be null when unknown)
     * @param incoming       the film the player saved
     * @param stored         the server's current working film data
     * @param canManageLocks whether the saving player may edit locks
     * @param saverId        the saving player's UUID (may be null in tests)
     */
    public static MapType merge(MapType base, MapType incoming, MapType stored, boolean canManageLocks, UUID saverId)
    {
        if (incoming == null)
        {
            return stored != null ? (MapType) stored.copy() : new MapType();
        }

        if (stored == null)
        {
            return (MapType) incoming.copy();
        }

        return mergeMap(base, incoming, stored, KIND_ROOT, canManageLocks, saverId);
    }

    private static MapType mergeMap(MapType base, MapType incoming, MapType stored, String kind, boolean canManageLocks, UUID saverId)
    {
        MapType out = new MapType(false);

        for (String key : stored.keys())
        {
            BaseType value = mergeEntry(
                base != null ? base.get(key) : null, base != null && base.has(key),
                incoming.get(key), incoming.has(key),
                stored.get(key), true,
                kind, key, canManageLocks, saverId
            );

            if (value != null)
            {
                out.put(key, value);
            }
        }

        for (String key : incoming.keys())
        {
            if (stored.has(key))
            {
                continue;
            }

            BaseType value = mergeEntry(
                base != null ? base.get(key) : null, base != null && base.has(key),
                incoming.get(key), true,
                null, false,
                kind, key, canManageLocks, saverId
            );

            if (value != null)
            {
                out.put(key, value);
            }
        }

        if (KIND_REPLAY.equals(kind))
        {
            keepLockedChannels(out, stored);
        }

        return out;
    }

    private static BaseType mergeEntry(
        BaseType base, boolean hasBase, BaseType incoming, boolean hasIncoming, BaseType stored, boolean hasStored,
        String kind, String key, boolean canManageLocks, UUID saverId)
    {
        /* Locks and other namespaced data are server-owned: full non-manager saves must not edit them. */
        if (isForeign(key) && !canManageLocks)
        {
            return hasStored ? stored.copy() : null;
        }

        if (KIND_ROOT.equals(kind))
        {
            if (TIME_SPENT.equals(key))
            {
                if (hasIncoming && hasStored && incoming.isNumeric() && stored.isNumeric())
                {
                    double storedValue = stored.asNumeric().doubleValue();
                    double value = Math.max(storedValue, incoming.asNumeric().doubleValue());

                    if (hasBase && base != null && base.isNumeric())
                    {
                        value = Math.max(value, base.asNumeric().doubleValue());
                    }

                    return value > storedValue ? incoming.copy() : stored.copy();
                }

                if (hasStored && !hasIncoming)
                {
                    return stored.copy();
                }

                if (hasIncoming && !hasStored)
                {
                    return incoming.copy();
                }
            }

            if (CREATED_AT.equals(key))
            {
                if (hasStored && !hasIncoming)
                {
                    return stored.copy();
                }

                if (hasIncoming && !hasStored)
                {
                    return incoming.copy();
                }

                if (hasIncoming && hasStored && incoming.isString() && stored.isString())
                {
                    String incomingValue = incoming.asString();
                    String storedValue = stored.asString();

                    if (incomingValue.isEmpty() && !storedValue.isEmpty())
                    {
                        return stored.copy();
                    }

                    if (storedValue.isEmpty() && !incomingValue.isEmpty())
                    {
                        return incoming.copy();
                    }
                }
            }
        }

        if (!hasIncoming)
        {
            if (!hasStored)
            {
                return null;
            }

            /* Only delete when the stored side still equals the base; otherwise the collaborator changed it. */
            if (hasBase && base != null && BaseType.equals(base, stored))
            {
                return null;
            }

            return stored.copy();
        }

        if (!hasStored)
        {
            /* Only drop when the incoming side still equals the base; otherwise the saver added or changed it. */
            if (hasBase && base != null && BaseType.equals(base, incoming))
            {
                return null;
            }

            return incoming.copy();
        }

        if (BaseType.equals(incoming, stored))
        {
            return incoming.copy();
        }

        /* Maps and lists must always go through the structural merge so that locks,
         * namespaced keys and clip/keyframe identities are preserved even when one side
         * still equals the base. */
        if ((incoming.isMap() && stored.isMap()) || (incoming.isList() && stored.isList()))
        {
            return mergeFieldValues(base, hasBase, incoming, stored, kind, key, canManageLocks, saverId);
        }

        if (hasBase && base != null)
        {
            boolean incomingUnchanged = BaseType.equals(incoming, base);
            boolean storedUnchanged = BaseType.equals(stored, base);

            if (incomingUnchanged && storedUnchanged)
            {
                return incoming.copy();
            }

            if (incomingUnchanged)
            {
                return stored.copy();
            }

            if (storedUnchanged)
            {
                return incoming.copy();
            }
        }

        return mergeFieldValues(base, hasBase, incoming, stored, kind, key, canManageLocks, saverId);
    }

    private static BaseType mergeFieldValues(
        BaseType base, boolean hasBase, BaseType incoming, BaseType stored,
        String kind, String key, boolean canManageLocks, UUID saverId)
    {
        if (KIND_ROOT.equals(kind))
        {
            if (FilmDiffBuilder.CAMERA.equals(key))
            {
                return mergeClipList(base, hasBase, incoming, stored, true, canManageLocks, saverId);
            }

            if (FilmDiffBuilder.REPLAYS.equals(key))
            {
                return mergeKeyedList(base, hasBase, incoming, stored, ID_KEY, KIND_REPLAY, true, canManageLocks, saverId);
            }

            if (FilmDiffBuilder.MARKERS.equals(key) || FilmDiffBuilder.CATEGORIES.equals(key))
            {
                return mergeKeyedList(base, hasBase, incoming, stored, ID_KEY, KIND_GENERIC, false, canManageLocks, saverId);
            }
        }
        else if (KIND_REPLAY.equals(kind) && FilmDiffBuilder.ACTIONS.equals(key))
        {
            return mergeClipList(base, hasBase, incoming, stored, false, canManageLocks, saverId);
        }
        else if (KIND_PROPERTIES.equals(kind) && FilmDiffBuilder.TRACKS.equals(key))
        {
            if (incoming.isList() && stored.isList())
            {
                return mergeKeyedList(base, hasBase, incoming, stored, TRACK_KEY, KIND_TRACK, false, canManageLocks, saverId);
            }
        }
        else if (KIND_CHANNEL.equals(kind) && FilmDiffBuilder.KEYFRAMES.equals(key))
        {
            if (incoming.isList() && stored.isList())
            {
                return mergeKeyedList(base, hasBase, incoming, stored, KEYFRAME_TICK_KEY, KIND_GENERIC, false, canManageLocks, saverId);
            }
        }

        if (incoming.isMap() && stored.isMap())
        {
            MapType baseMap = hasBase && base != null && base.isMap() ? base.asMap() : null;

            return mergeMap(baseMap, incoming.asMap(), stored.asMap(), nestedMapKind(kind, key), canManageLocks, saverId);
        }

        if (incoming.isList() && stored.isList())
        {
            return mergeGenericList(base, hasBase, incoming, stored, canManageLocks, saverId);
        }

        return mergeScalar(hasBase && base != null, incoming, stored);
    }

    private static String nestedMapKind(String kind, String key)
    {
        if (KIND_REPLAY.equals(kind))
        {
            if (FilmDiffBuilder.KEYFRAMES.equals(key))
            {
                return KIND_CHANNEL_MAP;
            }

            if (PROPERTIES.equals(key))
            {
                return KIND_PROPERTIES;
            }
        }

        if (KIND_TRACK.equals(kind) && FilmDiffBuilder.CHANNEL.equals(key))
        {
            return KIND_CHANNEL;
        }

        if (KIND_CHANNEL_MAP.equals(kind))
        {
            return KIND_CHANNEL;
        }

        return KIND_GENERIC;
    }

    private static BaseType mergeScalar(boolean hasBase, BaseType incoming, BaseType stored)
    {
        /* Both sides changed the same scalar. Prefer the saver normally, but protect the collaborator
         * when there is no base to tell which side actually changed. */
        return (hasBase ? incoming : stored).copy();
    }

    private static BaseType mergeElement(
        BaseType base, boolean hasBase, BaseType incoming, BaseType stored,
        String elementKind, boolean canManageLocks, UUID saverId)
    {
        if (BaseType.equals(incoming, stored))
        {
            return incoming.copy();
        }

        /* Structural merge first so locked channels and clips stay on the server copy. */
        if (incoming.isMap() && stored.isMap())
        {
            MapType baseMap = hasBase && base != null && base.isMap() ? base.asMap() : null;

            return mergeMap(baseMap, incoming.asMap(), stored.asMap(), elementKind, canManageLocks, saverId);
        }

        if (incoming.isList() && stored.isList())
        {
            return mergeGenericList(base, hasBase, incoming, stored, canManageLocks, saverId);
        }

        if (hasBase && base != null)
        {
            boolean incomingUnchanged = BaseType.equals(incoming, base);
            boolean storedUnchanged = BaseType.equals(stored, base);

            if (incomingUnchanged && storedUnchanged)
            {
                return incoming.copy();
            }

            if (incomingUnchanged)
            {
                return stored.copy();
            }

            if (storedUnchanged)
            {
                return incoming.copy();
            }
        }

        return mergeScalar(hasBase && base != null, incoming, stored);
    }

    private static BaseType mergeKeyedList(
        BaseType base, boolean hasBase, BaseType incoming, BaseType stored,
        KeyFn keyFn, String elementKind, boolean stripLocksOnAdd, boolean canManageLocks, UUID saverId)
    {
        if (incoming == null || stored == null || !incoming.isList() || !stored.isList())
        {
            return mergeGenericList(base, hasBase, incoming, stored, canManageLocks, saverId);
        }

        ListType baseList = hasBase && base != null && base.isList() ? base.asList() : null;
        LinkedHashMap<String, MapType> incomingByKey = keyed(incoming.asList(), keyFn);
        LinkedHashMap<String, MapType> storedByKey = keyed(stored.asList(), keyFn);
        LinkedHashMap<String, MapType> baseByKey = baseList != null ? keyed(baseList, keyFn) : new LinkedHashMap<>();

        if (incomingByKey == null || storedByKey == null || baseByKey == null)
        {
            return mergeGenericList(base, hasBase, incoming, stored, canManageLocks, saverId);
        }

        ListType out = new ListType();

        for (Map.Entry<String, MapType> entry : storedByKey.entrySet())
        {
            String key = entry.getKey();
            MapType storedItem = entry.getValue();
            MapType incomingItem = incomingByKey.get(key);
            MapType baseItem = baseByKey.get(key);

            if (incomingItem != null)
            {
                BaseType merged = mergeElement(
                    baseItem, baseItem != null,
                    incomingItem,
                    storedItem,
                    elementKind, canManageLocks, saverId
                );

                if (merged != null)
                {
                    out.add(merged);
                }
            }
            else if (baseItem == null || !BaseType.equals(baseItem, storedItem))
            {
                out.add(storedItem.copy());
            }
        }

        for (Map.Entry<String, MapType> entry : incomingByKey.entrySet())
        {
            if (storedByKey.containsKey(entry.getKey()))
            {
                continue;
            }

            MapType baseItem = baseByKey.get(entry.getKey());

            if (baseItem != null && BaseType.equals(baseItem, entry.getValue()))
            {
                continue;
            }

            BaseType added = entry.getValue().copy();

            if (stripLocksOnAdd && !canManageLocks && added.isMap())
            {
                added.asMap().remove(KeyframeLockData.KEY);
            }

            out.add(added);
        }

        return out;
    }

    private static LinkedHashMap<String, MapType> keyed(ListType list, KeyFn keyFn)
    {
        LinkedHashMap<String, MapType> out = new LinkedHashMap<>();

        for (int i = 0; i < list.size(); i++)
        {
            BaseType value = list.get(i);

            if (value == null || !value.isMap())
            {
                return null;
            }

            String key = keyFn.key(value.asMap());

            if (key == null || out.containsKey(key))
            {
                return null;
            }

            out.put(key, value.asMap());
        }

        return out;
    }

    private static BaseType mergeClipList(
        BaseType base, boolean hasBase, BaseType incoming, BaseType stored,
        boolean camera, boolean canManageLocks, UUID saverId)
    {
        if (incoming == null || stored == null || !incoming.isList() || !stored.isList())
        {
            return mergeGenericList(base, hasBase, incoming, stored, canManageLocks, saverId);
        }

        List<MapType> incomingClips = mapsOf(incoming.asList());
        List<MapType> storedClips = mapsOf(stored.asList());
        ListType baseList = hasBase && base != null && base.isList() ? base.asList() : null;
        List<MapType> baseClips = baseList != null ? mapsOf(baseList) : new ArrayList<>();

        if (incomingClips == null || storedClips == null || baseClips == null)
        {
            return mergeGenericList(base, hasBase, incoming, stored, canManageLocks, saverId);
        }

        List<int[]> baseStored = FilmDiffBuilder.matchClips(baseClips, storedClips);
        List<int[]> baseIncoming = FilmDiffBuilder.matchClips(baseClips, incomingClips);
        List<int[]> storedIncoming = FilmDiffBuilder.matchClips(storedClips, incomingClips);

        int[] storedToBase = fillMapping(baseStored, storedClips.size(), 0, 1);
        int[] baseToStored = fillMapping(baseStored, baseClips.size(), 1, 0);
        int[] baseToIncoming = fillMapping(baseIncoming, baseClips.size(), 0, 1);
        int[] incomingToBase = fillMapping(baseIncoming, incomingClips.size(), 1, 0);
        int[] storedToIncoming = new int[storedClips.size()];
        int[] incomingToStored = new int[incomingClips.size()];
        Arrays.fill(storedToIncoming, -1);
        Arrays.fill(incomingToStored, -1);
        boolean[] incomingUsed = new boolean[incomingClips.size()];

        /* First pair clips that still match each other directly. */
        for (int[] pair : storedIncoming)
        {
            storedToIncoming[pair[0]] = pair[1];
            incomingToStored[pair[1]] = pair[0];
            incomingUsed[pair[1]] = true;
        }

        /* Then bridge clips a collaborator retitled/moved through their shared base clip. */
        for (int s = 0; s < storedClips.size(); s++)
        {
            if (storedToIncoming[s] >= 0)
            {
                continue;
            }

            int b = storedToBase[s];

            if (b < 0)
            {
                continue;
            }

            int j = baseToIncoming[b];

            if (j >= 0 && !incomingUsed[j])
            {
                storedToIncoming[s] = j;
                incomingToStored[j] = s;
                incomingUsed[j] = true;
            }
        }

        ListType out = new ListType();

        for (int s = 0; s < storedClips.size(); s++)
        {
            MapType storedClip = storedClips.get(s);
            int j = storedToIncoming[s];

            if (j >= 0)
            {
                int b = storedToBase[s];
                MapType baseClip = b >= 0 ? baseClips.get(b) : null;
                out.add(mergeMap(baseClip, incomingClips.get(j), storedClip, KIND_GENERIC, canManageLocks, saverId));
                continue;
            }

            int b = storedToBase[s];

            if (b >= 0)
            {
                int jForBase = baseToIncoming[b];

                if (jForBase < 0)
                {
                    /* Incoming removed this clip. Keep the collaborator's version if it changed. */
                    if (!BaseType.equals(baseClips.get(b), storedClip))
                    {
                        out.add(storedClip.copy());
                    }
                }
                else
                {
                    /* The incoming clip that belongs to the same base clip is merged elsewhere. */
                    out.add(storedClip.copy());
                }
            }
            else
            {
                /* Not in the base: added by a collaborator. */
                out.add(storedClip.copy());
            }
        }

        for (int j = 0; j < incomingClips.size(); j++)
        {
            if (incomingUsed[j])
            {
                continue;
            }

            MapType incomingClip = incomingClips.get(j);
            int b = incomingToBase[j];

            if (b >= 0)
            {
                if (baseToStored[b] >= 0)
                {
                    /* Already represented through its stored counterpart. */
                    continue;
                }

                if (BaseType.equals(baseClips.get(b), incomingClip))
                {
                    /* Stored deleted it and the saver did not touch it. */
                    continue;
                }
            }

            out.add(incomingClip.copy());
        }

        if (camera && !canManageLocks)
        {
            restoreLockedClips(out, stored.asList(), saverId);
        }

        return out;
    }

    private static int[] fillMapping(List<int[]> pairs, int size, int from, int to)
    {
        int[] mapping = new int[size];
        Arrays.fill(mapping, -1);

        for (int[] pair : pairs)
        {
            mapping[pair[from]] = pair[to];
        }

        return mapping;
    }

    private static void restoreLockedClips(ListType merged, ListType storedClips, UUID saverId)
    {
        List<MapType> mergedClips = mapsOf(merged);

        if (mergedClips == null)
        {
            return;
        }

        for (int i = 0; i < storedClips.size(); i++)
        {
            BaseType storedValue = storedClips.get(i);

            if (storedValue == null || !storedValue.isMap())
            {
                continue;
            }

            MapType storedClip = storedValue.asMap();
            ClipLockData lock = ClipLockData.read(storedClip);

            if (lock == null || lock.clipId == null || (saverId != null && lock.allows(saverId)))
            {
                continue;
            }

            int found = -1;

            for (int k = 0; k < mergedClips.size(); k++)
            {
                ClipLockData mergedLock = ClipLockData.read(mergedClips.get(k));

                if (mergedLock != null && Objects.equals(lock.clipId, mergedLock.clipId))
                {
                    found = k;
                    break;
                }
            }

            if (found >= 0)
            {
                mergedClips.set(found, (MapType) storedClip.copy());
            }
            else
            {
                mergedClips.add(Math.min(i, mergedClips.size()), (MapType) storedClip.copy());
            }
        }

        merged.elements.clear();

        for (MapType clip : mergedClips)
        {
            merged.add(clip);
        }
    }

    private static BaseType mergeGenericList(
        BaseType base, boolean hasBase, BaseType incoming, BaseType stored,
        boolean canManageLocks, UUID saverId)
    {
        if (incoming == null || stored == null || !incoming.isList() || !stored.isList())
        {
            return mergeScalar(hasBase && base != null, incoming, stored);
        }

        if (BaseType.equals(incoming, stored))
        {
            return incoming.copy();
        }

        ListType incomingList = incoming.asList();
        ListType storedList = stored.asList();
        ListType baseList = hasBase && base != null && base.isList() ? base.asList() : null;

        if (baseList != null)
        {
            if (BaseType.equals(incoming, baseList))
            {
                return stored.copy();
            }

            if (BaseType.equals(stored, baseList))
            {
                return incoming.copy();
            }

            if (baseList.size() == incomingList.size() && storedList.size() == incomingList.size())
            {
                ListType out = new ListType();

                for (int i = 0; i < incomingList.size(); i++)
                {
                    BaseType merged = mergeElement(
                        baseList.get(i), true,
                        incomingList.get(i),
                        storedList.get(i),
                        KIND_GENERIC, canManageLocks, saverId
                    );

                    if (merged != null)
                    {
                        out.add(merged);
                    }
                }

                return out;
            }
        }

        ListType out = new ListType();

        for (int i = 0; i < storedList.size(); i++)
        {
            out.add(storedList.get(i).copy());
        }

        for (int i = 0; i < incomingList.size(); i++)
        {
            BaseType value = incomingList.get(i);
            boolean present = false;

            for (int k = 0; k < out.size(); k++)
            {
                if (BaseType.equals(out.get(k), value))
                {
                    present = true;
                    break;
                }
            }

            if (!present)
            {
                out.add(value.copy());
            }
        }

        return out;
    }

    private static void keepLockedChannels(MapType mergedReplay, MapType storedReplay)
    {
        List<KeyframeLockData> locks = KeyframeLockData.fromPayload(mergedReplay);

        if (locks == null || locks.isEmpty())
        {
            return;
        }

        BaseType storedKeyframesValue = storedReplay.get(FilmDiffBuilder.KEYFRAMES);

        if (storedKeyframesValue == null || !storedKeyframesValue.isMap())
        {
            return;
        }

        Set<String> channels = new HashSet<>();

        for (KeyframeLockData lock : locks)
        {
            for (KeyframeLockData.Range range : lock.ranges())
            {
                channels.add(range.channel());
            }
        }

        if (channels.isEmpty())
        {
            return;
        }

        BaseType mergedKeyframesValue = mergedReplay.get(FilmDiffBuilder.KEYFRAMES);
        MapType mergedKeyframes;

        if (mergedKeyframesValue == null)
        {
            mergedKeyframes = new MapType(false);
            mergedReplay.put(FilmDiffBuilder.KEYFRAMES, mergedKeyframes);
        }
        else if (mergedKeyframesValue.isMap())
        {
            mergedKeyframes = mergedKeyframesValue.asMap();
        }
        else
        {
            return;
        }

        MapType storedKeyframes = storedKeyframesValue.asMap();

        for (String channel : channels)
        {
            if (storedKeyframes.has(channel))
            {
                mergedKeyframes.put(channel, storedKeyframes.get(channel).copy());
            }
        }
    }

    private static List<MapType> mapsOf(ListType list)
    {
        List<MapType> out = new ArrayList<>();

        for (int i = 0; i < list.size(); i++)
        {
            BaseType value = list.get(i);

            if (value == null || !value.isMap())
            {
                return null;
            }

            out.add(value.asMap());
        }

        return out;
    }

    private static boolean isForeign(String key)
    {
        return key != null && key.indexOf(':') >= 0;
    }
}
