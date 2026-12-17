package mchorse.bbs_together.locks;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import mchorse.bbs_together.ServerLifecycle;
import mchorse.bbs_together.utils.AtomicJson;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.WorldSavePath;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Durable "this model was deliberately deleted" markers.
 *
 * <p>These live on disk: an in-memory 30-minute map could not survive a restart and the client upload
 * pass treats a missing manifest entry as "the server does not have it yet", so offline
 * clients resurrected deleted models. Tombstones live in
 * {@code <world>/bbs/asset_tombstones.json}; they are removed only by an explicit restore
 * command (or by re-creating the model through an admin action).</p>
 */
public final class AssetTombstones
implements ServerLifecycle
{
    private static final Logger LOGGER = LoggerFactory.getLogger("bbs_together/AssetTombstones");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Map<String, Long> DELETED = new ConcurrentHashMap<>();
    private static final int MAX_TOMBSTONES = 10_000;
    private static final String MODELS = "models";

    /** The single store instance registered in the server lifecycle list. */
    public static final AssetTombstones INSTANCE = new AssetTombstones();

    private static File file;
    private static boolean dirty;

    private AssetTombstones() {}

    @Override
    public void onServerStarted(MinecraftServer server)
    {
        DELETED.clear();
        file = server.getSavePath(WorldSavePath.ROOT).resolve("bbs").resolve("asset_tombstones.json").toFile();
        load();
    }

    /**
     * Also drops the in-memory map: tombstone reads only ever happen while a server is up,
     * so holding them after the stop would just leak into the next world.
     */
    @Override
    public void onServerStopping()
    {
        save();
        DELETED.clear();
        file = null;
    }

    public static boolean isTombstoned(String modelId)
    {
        while (modelId != null)
        {
            if (DELETED.containsKey(modelId)) return true;
            int parent = modelId.lastIndexOf('/');
            if (parent < 0) break;
            modelId = modelId.substring(0, parent);
        }
        return false;
    }

    public static void tombstone(String modelId, String actor)
    {
        if (modelId == null || modelId.isEmpty())
        {
            return;
        }

        DELETED.put(modelId, System.currentTimeMillis());
        trim();
        dirty = true;
        save();
    }

    public static boolean restore(String modelId)
    {
        if (modelId == null || DELETED.remove(modelId) == null)
        {
            return false;
        }

        dirty = true;
        save();
        return true;
    }

    public static Map<String, Long> snapshot()
    {
        return Map.copyOf(DELETED);
    }

    private static void trim()
    {
        while (DELETED.size() > MAX_TOMBSTONES)
        {
            String oldest = null;
            long oldestAt = Long.MAX_VALUE;

            for (Map.Entry<String, Long> entry : DELETED.entrySet())
            {
                if (entry.getValue() < oldestAt)
                {
                    oldestAt = entry.getValue();
                    oldest = entry.getKey();
                }
            }

            if (oldest == null)
            {
                return;
            }

            DELETED.remove(oldest);
            dirty = true;
        }
    }

    private static void load()
    {
        if (file == null || !file.isFile())
        {
            return;
        }

        try
        {
            JsonElement read = AtomicJson.read(file, GSON, null);

            if (read == null || !read.isJsonObject())
            {
                return;
            }

            JsonObject root = read.getAsJsonObject();

            if (!root.has(MODELS) || !root.get(MODELS).isJsonObject())
            {
                return;
            }

            for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject(MODELS).entrySet())
            {
                if (entry.getValue().isJsonPrimitive())
                {
                    DELETED.put(entry.getKey(), entry.getValue().getAsLong());
                }
            }

            trim();
        }
        catch (Exception e)
        {
            LOGGER.warn("[BBSTogether] Failed to load asset tombstones: " + e);
        }
    }

    private static void save()
    {
        if (file == null || !dirty)
        {
            return;
        }

        try
        {
            JsonObject root = new JsonObject();
            JsonObject models = new JsonObject();

            for (Map.Entry<String, Long> entry : DELETED.entrySet())
            {
                models.addProperty(entry.getKey(), entry.getValue());
            }

            root.add(MODELS, models);

            AtomicJson.write(file, GSON, root);

            dirty = false;
        }
        catch (Exception e)
        {
            LOGGER.warn("[BBSTogether] Failed to save asset tombstones: " + e);
        }
    }
}
