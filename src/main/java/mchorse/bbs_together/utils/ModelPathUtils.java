package mchorse.bbs_together.utils;

import java.io.File;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import mchorse.bbs_mod.BBSMod;

/** Maps model definitions and their resources to the same model ID. */
public class ModelPathUtils
{
    public static boolean isSkinPath(String path)
    {
        if (path == null)
        {
            return false;
        }

        String lower = path.toLowerCase(Locale.ROOT);

        return lower.contains("/skins/")
            || lower.contains("/skin/")
            || lower.endsWith("/skins")
            || lower.endsWith("/skin");
    }

    /**
     * Extract a model ID from a relative asset path. Returns null for paths
     * that don't live under <code>models/</code>.
     */
    public static String extractModelId(String relativePath)
    {
        return extractModelId(relativePath, ModelPathUtils::hasDefinition);
    }

    /** Resolve incoming assets against the server's definitions even on a fresh client. */
    public static Set<String> definitionRoots(Iterable<String> paths)
    {
        Set<String> roots = new HashSet<>();
        for (String path : paths)
        {
            int slash = path.lastIndexOf('/');
            if (slash > 7 && path.regionMatches(true, 0, "models/", 0, 7)
                && isDefinition(path.substring(7, slash), path.substring(slash + 1)))
            {
                roots.add(path.substring(7, slash));
            }
        }
        return roots;
    }

    public static String extractModelId(String relativePath, Predicate<String> defined)
    {
        if (relativePath == null || !relativePath.regionMatches(true, 0, "models/", 0, 7))
        {
            return null;
        }

        String after = relativePath.substring("models/".length());
        int slash = after.lastIndexOf('/');
        if (slash < 0) return stripModelExtension(after);

        String folder = after.substring(0, slash);
        if (isDefinition(folder, after.substring(slash + 1))) return folder;

        // A model can live in a nested category. Resource subdirectories belong
        // to the enclosing model unless they contain their own model definition.
        int end = folder.length();
        while (end > 0)
        {
            String candidate = folder.substring(0, end);
            if (defined.test(candidate)) return candidate;
            int parent = candidate.lastIndexOf('/');
            if (parent < 0) break;
            switch (candidate.substring(parent + 1).toLowerCase(Locale.ROOT))
            {
                case "skins", "skin", "textures", "animations", "shapes" -> folder = candidate.substring(0, parent);
            }
            end = parent;
        }

        // Dots in directory names are part of the model ID.
        return folder;
    }

    private static boolean isDefinition(String folder, String file)
    {
        String directory = "/" + folder.toLowerCase(Locale.ROOT) + "/";
        if (directory.contains("/animations/") || directory.contains("/shapes/")) return false;
        String name = file.toLowerCase(Locale.ROOT);
        return name.equals("config.json") || name.endsWith(".bbmodel") || name.endsWith(".geo.json")
            || name.endsWith(".bbs.json") || name.endsWith(".bobj") || name.endsWith(".obj")
            || name.endsWith(".animation.json") || name.endsWith(".jem") || name.endsWith(".jpm") || name.endsWith(".vox");
    }

    private static boolean hasDefinition(String id)
    {
        File root = BBSMod.getAssetsFolder();
        var path = AssetPaths.resolveSafe(root, "models/" + id);
        if (path == null) return false;
        String[] files = path.toFile().list((folder, name) -> isDefinition(id, name));
        return files != null && files.length != 0;
    }

    /** Strip the model file extensions (including the double ones BBS uses). */
    private static String stripModelExtension(String file)
    {
        if (file.endsWith(".geo.json"))
        {
            return file.substring(0, file.length() - ".geo.json".length());
        }
        if (file.endsWith(".bbs.json"))
        {
            return file.substring(0, file.length() - ".bbs.json".length());
        }

        return stripExtension(file);
    }

    /**
     * Strip the last file extension, but only when it follows the last path
     * separator — so <code>foo/bar</code> and <code>my.v2/bar</code> keep their dots.
     */
    private static String stripExtension(String value)
    {
        int dot = value.lastIndexOf('.');
        int slash = value.lastIndexOf('/');

        if (dot > slash && dot > 0)
        {
            return value.substring(0, dot);
        }

        return value;
    }
}
