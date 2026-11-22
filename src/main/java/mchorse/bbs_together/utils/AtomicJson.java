package mchorse.bbs_together.utils;

import com.google.gson.Gson;
import com.google.gson.JsonElement;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Small UTF-8 JSON file helpers for the persisted stores under {@code <world>/bbs}.
 *
 * <p>Writes go to a sibling {@code .tmp} file and are then moved over the target, so a crash
 * mid-write leaves the previous file intact instead of a truncated one. Renames are atomic
 * where the filesystem supports it and fall back to a plain replace where it does not
 * (some network shares).</p>
 */
public final class AtomicJson
{
    private AtomicJson() {}

    /** Parses {@code file}; returns {@code null} when it is missing or not valid JSON. */
    public static JsonElement read(File file, Gson gson, JsonElement fallback)
    {
        if (file == null || !file.isFile())
        {
            return fallback;
        }

        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8))
        {
            JsonElement root = gson.fromJson(reader, JsonElement.class);

            return root == null ? fallback : root;
        }
        catch (Exception e)
        {
            return fallback;
        }
    }

    /**
     * Writes {@code root} to {@code file} atomically, creating the parent directory first.
     * Throws so the caller can log the file it failed on.
     */
    public static void write(File file, Gson gson, JsonElement root) throws IOException
    {
        Path target = file.toPath();

        Files.createDirectories(target.toAbsolutePath().getParent());

        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");

        try (Writer writer = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8))
        {
            gson.toJson(root, writer);
        }

        try
        {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        }
        catch (AtomicMoveNotSupportedException e)
        {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
