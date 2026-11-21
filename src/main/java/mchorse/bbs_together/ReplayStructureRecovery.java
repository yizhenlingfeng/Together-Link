package mchorse.bbs_together;

import java.util.ArrayList;
import java.util.List;

import mchorse.bbs_mod.data.types.BaseType;
import mchorse.bbs_mod.data.types.ListType;
import mchorse.bbs_mod.film.Film;
import mchorse.bbs_mod.film.replays.Replay;
import mchorse.bbs_mod.settings.values.core.StableIds;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.Identifier;

/**
 * Wire contract for structural replay changes.
 *
 * <p>Adding, removing, duplicating or pasting a replay changes how many replays a film has,
 * which a per-replay delta cannot express. The whole replay list travels once on this channel
 * together with a mapping from the old indices to the new ones, so both sides rebuild the list
 * the same way and repoint whoever had a reply selected.</p>
 *
 * <p>This lives in the common source set because the server applies the list as well as the
 * client; see {@code TogetherServerNetwork} for the server side.</p>
 */
public final class ReplayStructureRecovery
{
    private static final Identifier SERVER_REPLAY_STRUCTURE = Identifier.of("bbs_together", "s_replay_structure_fix1615");
    private static final Identifier CLIENT_REPLAY_STRUCTURE = Identifier.of("bbs_together", "c_replay_structure_fix1615");

    /** A film cannot carry more replays than this; a longer payload is treated as garbage. */
    private static final int MAX_STRUCTURE_REPLAYS = 4096;

    /** Upper bound on the index mapping length, so a corrupt packet cannot allocate wildly. */
    private static final int MAX_MAPPING_LENGTH = 100000;

    private ReplayStructureRecovery()
    {
    }

    public static Identifier getServerReplayStructureChannel()
    {
        return SERVER_REPLAY_STRUCTURE;
    }

    public static Identifier getClientReplayStructureChannel()
    {
        return CLIENT_REPLAY_STRUCTURE;
    }

    public static int getMaxStructureReplays()
    {
        return MAX_STRUCTURE_REPLAYS;
    }

    /**
     * Maps each replay of {@code before} to its position in {@code after}. Identity is compared
     * with {@code !=} on purpose: {@code Replay.equals} compares content, and a film full of
     * duplicated replays would otherwise map every one of them onto the first equal replay.
     */
    public static int[] buildIdentityMapping(List<Replay> before, List<Replay> after)
    {
        int[] mapping = new int[before.size()];

        for (int i = 0; i < before.size(); i++)
        {
            mapping[i] = identityIndex(after, before.get(i));
        }

        return mapping;
    }

    private static int identityIndex(List<Replay> replays, Replay replay)
    {
        for (int i = 0; i < replays.size(); i++)
        {
            if (replays.get(i) != replay)
            {
                continue;
            }

            return i;
        }

        return -1;
    }

    /** True when the change is structural, i.e. the replay list cannot be patched by id alone. */
    public static boolean hasStructuralChange(int[] mapping, int oldSize, int newSize)
    {
        if (oldSize != newSize)
        {
            return true;
        }

        for (int i = 0; i < mapping.length; i++)
        {
            if (mapping[i] == i)
            {
                continue;
            }

            return true;
        }

        return false;
    }

    public static void writeMetadata(PacketByteBuf buf, Structure structure)
    {
        ReplayStructureRecovery.writeMetadata(buf, structure.filmId(), structure.oldSize(), structure.newSize(), structure.oldToNew(), structure.selectedIndex());
    }

    public static void writeMetadata(PacketByteBuf buf, String filmId, int oldSize, int newSize, int[] oldToNew, int selectedIndex)
    {
        buf.writeString(filmId);
        buf.writeInt(oldSize);
        buf.writeInt(newSize);
        buf.writeInt(oldToNew.length);

        for (int index : oldToNew)
        {
            buf.writeInt(index);
        }

        buf.writeInt(selectedIndex);
    }

    public static Structure readMetadata(PacketByteBuf buf)
    {
        String filmId = buf.readString();
        int oldSize = buf.readInt();
        int newSize = buf.readInt();
        int length = buf.readInt();

        if (length < 0 || length > MAX_MAPPING_LENGTH)
        {
            throw new IllegalArgumentException("Invalid replay index mapping length: " + length);
        }

        int[] oldToNew = new int[length];

        for (int i = 0; i < length; i++)
        {
            oldToNew[i] = buf.readInt();
        }

        return new Structure(filmId, oldSize, newSize, oldToNew, buf.readInt());
    }

    /**
     * Follows the mapping to the new position of an old index. When the replay itself is gone,
     * the nearest surviving neighbour takes its place, which keeps the selection near where the
     * player left it instead of jumping to the top of the list.
     */
    public static int remapIndex(int index, int[] mapping, int newSize)
    {
        if (index < 0 || newSize <= 0)
        {
            return -1;
        }

        if (mapping == null || index >= mapping.length)
        {
            return ReplayStructureRecovery.clampIndex(index, newSize);
        }

        int mapped = mapping[index];

        if (mapped >= 0 && mapped < newSize)
        {
            return mapped;
        }

        for (int i = index + 1; i < mapping.length; i++)
        {
            if (mapping[i] >= 0 && mapping[i] < newSize)
            {
                return mapping[i];
            }
        }

        for (int i = index - 1; i >= 0; i--)
        {
            if (mapping[i] >= 0 && mapping[i] < newSize)
            {
                return mapping[i];
            }
        }

        return 0;
    }

    public static int clampIndex(int index, int size)
    {
        return size <= 0 || index < 0 ? -1 : Math.min(index, size - 1);
    }

    /**
     * Rebuilds the list around the replays that survived, then fills the new slots from the
     * payload. Replays are a {@code ValueStableList}, so the ids must be taken from the payload
     * before insertion: {@code add()} would otherwise mint a random id that differs between the
     * server and each client and break every id-addressed delta for that replay. Building the new
     * elements before touching the list keeps a malformed entry from half replacing the film.
     */
    public static void applyMappedReplayStructure(Film film, Structure structure, BaseType data)
    {
        if (film == null || !ReplayStructureRecovery.isUsableStructure(structure, data))
        {
            return;
        }

        List<Replay> current = new ArrayList<Replay>(film.replays.getList());
        ListType list = data.asList();
        Replay[] rebuilt = new Replay[structure.newSize()];
        int[] mapping = structure.oldToNew();

        for (int i = 0; i < mapping.length && i < current.size(); i++)
        {
            int target = mapping[i];

            if (target < 0 || target >= rebuilt.length || rebuilt[target] != null)
            {
                continue;
            }

            rebuilt[target] = current.get(i);
        }

        for (int i = 0; i < rebuilt.length; i++)
        {
            if (rebuilt[i] != null)
            {
                continue;
            }

            BaseType item = list.get(i);
            Replay replay = new Replay(String.valueOf(i));

            replay.fromData(item);

            if (item.isMap() && StableIds.isStableId(item.asMap().getString(StableIds.KEY)))
            {
                replay.setId(item.asMap().getString(StableIds.KEY));
            }

            rebuilt[i] = replay;
        }

        List<Replay> target = film.replays.getAllTyped();

        target.clear();

        for (Replay replay : rebuilt)
        {
            film.replays.add(replay);
        }
    }

    /**
     * {@code ValueStableList#fromData} clears the list before it checks the payload type, so a
     * payload that does not carry the promised replays is how a film ends up with none.
     */
    public static boolean isUsableStructure(Structure structure, BaseType data)
    {
        if (structure == null || data == null || !data.isList())
        {
            return false;
        }

        if (structure.newSize() < 0 || structure.newSize() > MAX_STRUCTURE_REPLAYS)
        {
            return false;
        }

        return data.asList().size() == structure.newSize();
    }

    /** The header both sides exchange, followed by the replay list itself as payload. */
    public record Structure(String filmId, int oldSize, int newSize, int[] oldToNew, int selectedIndex)
    {
    }
}
