package mchorse.bbs_together;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import mchorse.bbs_mod.data.DataStorageUtils;
import mchorse.bbs_mod.data.types.BaseType;
import mchorse.bbs_mod.data.types.ListType;
import mchorse.bbs_mod.film.Film;
import mchorse.bbs_mod.film.replays.Replay;
import mchorse.bbs_mod.settings.values.core.StableIds;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.Identifier;

/**
 * Encodes a replay list and its old-to-new index mapping as a single chunked payload.
 * Selection-only reports use the mapping without the list.
 */
public final class ReplayStructureRecovery
{
    private static final Identifier SERVER_REPLAY_STRUCTURE = Identifier.of("bbs_together", "s_replay_structure_fix1615");
    private static final Identifier CLIENT_REPLAY_STRUCTURE = Identifier.of("bbs_together", "c_replay_structure_fix1615");

    private static final int MAX_STRUCTURE_REPLAYS = 4096;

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

    /**
     * Compare by identity so duplicated replays with equal contents keep distinct indices.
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
            if (replays.get(i) == replay)
            {
                return i;
            }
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
            if (mapping[i] != i)
            {
                return true;
            }
        }

        return false;
    }

    public static void writeMetadata(PacketByteBuf buf, Structure structure)
    {
        buf.writeString(structure.filmId());
        buf.writeInt(structure.oldSize());
        buf.writeInt(structure.newSize());
        buf.writeInt(structure.oldToNew().length);

        for (int index : structure.oldToNew())
        {
            buf.writeInt(index);
        }

        buf.writeInt(structure.selectedIndex());
    }

    public static Structure readMetadata(PacketByteBuf buf)
    {
        String filmId = buf.readString();
        int oldSize = buf.readInt();
        int newSize = buf.readInt();
        int length = buf.readInt();

        /* Each old replay has one index, followed by the selection. Never interpret a
         * partial chunk as the mapping or allocate an array from an unchecked count. */
        if (filmId.isEmpty() || oldSize < 0 || oldSize > MAX_STRUCTURE_REPLAYS
            || newSize < 0 || newSize > MAX_STRUCTURE_REPLAYS || length != oldSize
            || buf.readableBytes() < (length + 1) * Integer.BYTES)
        {
            throw new IllegalArgumentException("Invalid replay mapping: " + oldSize + " -> " + newSize + ", length=" + length);
        }

        int[] oldToNew = new int[length];

        for (int i = 0; i < length; i++)
        {
            oldToNew[i] = buf.readInt();
        }

        return new Structure(filmId, oldSize, newSize, oldToNew, buf.readInt());
    }

    public static void writePayload(PacketByteBuf buf, String branch, Structure structure, List<String> previousIds, BaseType replays)
    {
        buf.writeString(branch);
        writeMetadata(buf, structure);

        for (String id : previousIds)
        {
            buf.writeString(id);
        }

        buf.writeBytes(DataStorageUtils.writeToBytes(replays));
    }

    public static Payload readPayload(PacketByteBuf buf)
    {
        String branch = buf.readString();
        Structure structure = readMetadata(buf);

        List<String> previousIds = new ArrayList<>(structure.oldSize());

        for (int i = 0; i < structure.oldSize(); i++)
        {
            previousIds.add(buf.readString());
        }

        if (!buf.isReadable())
        {
            throw new IllegalArgumentException("Missing replay list");
        }

        byte[] replays = new byte[buf.readableBytes()];
        buf.readBytes(replays);

        return new Payload(branch, structure, previousIds, replays);
    }

    public static boolean matchesPreviousList(List<Replay> replays, List<String> previousIds)
    {
        if (replays.size() != previousIds.size())
        {
            return false;
        }

        for (int i = 0; i < replays.size(); i++)
        {
            if (!replays.get(i).getId().equals(previousIds.get(i)))
            {
                return false;
            }
        }

        return true;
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

        List<Replay> current = film.replays.getList();
        ListType list = data.asList();
        Replay[] rebuilt = new Replay[structure.newSize()];
        int[] mapping = structure.oldToNew();

        for (int i = 0; i < mapping.length && i < current.size(); i++)
        {
            int target = mapping[i];

            if (target >= 0)
            {
                rebuilt[target] = current.get(i);
            }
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
            replay.setId(item.asMap().getString(StableIds.KEY));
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

        ListType replays = data.asList();

        if (replays.size() != structure.newSize() || structure.oldSize() != structure.oldToNew().length)
        {
            return false;
        }

        boolean[] mapped = new boolean[replays.size()];

        for (int index : structure.oldToNew())
        {
            if (index == -1)
            {
                continue;
            }

            if (index < 0 || index >= mapped.length || mapped[index])
            {
                return false;
            }

            mapped[index] = true;
        }

        Set<String> ids = new HashSet<>();
        for (BaseType replay : replays)
        {
            if (!replay.isMap())
            {
                return false;
            }

            String id = replay.asMap().getString(StableIds.KEY);
            if (!StableIds.isStableId(id) || !ids.add(id))
            {
                return false;
            }
        }

        return true;
    }

    public static boolean isUsablePayload(Payload payload, BaseType data)
    {
        Structure structure = payload.structure();
        if (!isUsableStructure(structure, data) || payload.previousIds().size() != structure.oldSize())
        {
            return false;
        }

        ListType replays = data.asList();
        Set<String> newIds = new HashSet<>();
        for (BaseType replay : replays)
        {
            newIds.add(replay.asMap().getString(StableIds.KEY));
        }

        for (int i = 0; i < structure.oldSize(); i++)
        {
            String previousId = payload.previousIds().get(i);
            int target = structure.oldToNew()[i];

            if (target < 0 ? newIds.contains(previousId) : !previousId.equals(replays.get(target).asMap().getString(StableIds.KEY)))
            {
                return false;
            }
        }

        return true;
    }

    public record Payload(String branch, Structure structure, List<String> previousIds, byte[] replays)
    {
    }

    /** The index mapping and the originating player’s selection. */
    public record Structure(String filmId, int oldSize, int newSize, int[] oldToNew, int selectedIndex)
    {
    }
}
