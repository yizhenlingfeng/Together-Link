package mchorse.bbs_together.locks;

import mchorse.bbs_mod.data.types.BaseType;
import mchorse.bbs_mod.data.types.MapType;

import java.util.Map;
import java.util.UUID;

/**
 * Reading and writing the player lists and player ids shared by the clip and keyframe
 * locks. Both record types store a whitelist and a blacklist as {@code {uuid: name}} maps
 * in the same BBS data format, so the codec lives here once instead of in each record.
 *
 * <p>The map values are display names captured when the lock was made; they are a
 * convenience for the UI and are never trusted for matching, which goes by key only.</p>
 */
final class LockCodec
{
    private LockCodec() {}

    /** Serializes a name map, skipping entries without an id. */
    static MapType list(Map<UUID, String> members)
    {
        MapType map = new MapType();

        for (Map.Entry<UUID, String> entry : members.entrySet())
        {
            if (entry.getKey() != null)
            {
                map.putString(entry.getKey().toString(), entry.getValue() == null ? "" : entry.getValue());
            }
        }

        return map;
    }

    /** Fills {@code output} from a name map, ignoring keys that are not valid UUIDs. */
    static void readList(MapType map, Map<UUID, String> output)
    {
        if (map == null)
        {
            return;
        }

        for (Map.Entry<String, BaseType> entry : map)
        {
            UUID id = parseId(entry.getKey());

            if (id != null)
            {
                output.put(id, entry.getValue().isString() ? entry.getValue().asString() : "");
            }
        }
    }

    /** Parses a stored id, returning {@code null} for empty or malformed values. */
    static UUID parseId(String value)
    {
        if (value == null || value.isEmpty())
        {
            return null;
        }

        try
        {
            return UUID.fromString(value);
        }
        catch (IllegalArgumentException e)
        {
            return null;
        }
    }

    /** Parses a stored mode name, falling back to the closed default. */
    static AssetLockMode mode(String name)
    {
        for (AssetLockMode mode : AssetLockMode.values())
        {
            if (mode.name().equals(name))
            {
                return mode;
            }
        }

        return AssetLockMode.ALL;
    }
}
