package mchorse.bbs_together.sync;

import mchorse.bbs_mod.BBSMod;
import mchorse.bbs_mod.BBSModClient;
import mchorse.bbs_mod.forms.FormCategories;
import mchorse.bbs_mod.forms.sections.UserFormSection;
import mchorse.bbs_together.utils.FileHashes;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Migrates BBS form categories to the shared asset folder and reloads approved changes. */
public final class FormCategorySync
{
    private static final Logger LOGGER = LoggerFactory.getLogger("bbs_together/FormCategorySync");
    /** Folder under {@code config/bbs/assets} that holds the shared categories. */
    public static final String FOLDER = "form_categories";

    /** BBS reads at most this many category files ({@code UserFormSection.loadNewCategories}). */
    private static final int MAX_CATEGORIES = 420;

    /** Coalesces a burst of downloaded files (a reorder rewrites every category) into one reload. */
    private static final long RELOAD_DEBOUNCE_MS = 1500L;

    private static boolean migrated;
    private static long reloadAt;

    private FormCategorySync()
    {}

    /** The shared category folder, or {@code null} while BBS has no asset folder yet. */
    private static File directory()
    {
        File assets = BBSMod.getAssetsFolder();

        return assets == null ? null : new File(assets, FOLDER);
    }

    /**
     * The file BBS would use for the category at {@code index}, in its shared location.
     *
     * <p>Returns {@code null} when the asset folder is unavailable, which makes the mixin leave
     * BBS's own path alone rather than break category saving.</p>
     */
    public static File file(int index)
    {
        File directory = directory();

        return directory == null ? null : new File(directory, index + ".json");
    }

    /**
     * Moves a player's private categories into the shared folder, once.
     *
     * <p>Copied rather than moved so an older version still finds the originals, and only while
     * {@code form_categories} does not exist yet. The modification time is preserved because the
     * sync arbitrates conflicts by mtime: a fresh timestamp would let a long-forgotten category
     * overwrite the one the server actually has.</p>
     */
    public static synchronized void ensureMigrated()
    {
        if (migrated)
        {
            return;
        }

        File target = directory();

        if (target == null)
        {
            /* BBS has not resolved its asset folder yet (this also runs during start-up); leaving
             * the flag alone keeps the one migration from silently being skipped for good. */
            return;
        }

        migrated = true;

        if (target.isDirectory())
        {
            return;
        }

        File legacy = BBSMod.getSettingsPath("forms");
        File[] files = legacy == null ? null : legacy.listFiles((dir, name) -> name.endsWith(".json"));

        if (files == null || files.length == 0 || !target.mkdirs())
        {
            return;
        }

        int copied = 0;

        for (File file : files)
        {
            try
            {
                Files.copy(file.toPath(), new File(target, file.getName()).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
                copied += 1;
            }
            catch (Exception e)
            {
                LOGGER.warn("[BBS Assets] Could not migrate form category " + file.getName());
                LOGGER.warn("e", e);
            }
        }

        LOGGER.warn("[BBS Assets] Migrated " + copied + " form category file(s) into " + target);
    }

    /**
     * Asks for the categories to be re-read once the burst of downloads settles.
     *
     * <p>Not driven by BBS's own watch dog: that one also fires for the player's own saves, and
     * rebuilding the categories in the middle of an edit loses the edit, because the pending
     * {@code flush} looks its category up by identity. Only a file that arrived is worth a reload.</p>
     */
    public static void requestReload()
    {
        synchronized (FormCategorySync.class)
        {
            reloadAt = System.currentTimeMillis() + RELOAD_DEBOUNCE_MS;
        }
    }

    /** Pumps {@link #requestReload()}; called from the client tick. */
    public static void tick()
    {
        synchronized (FormCategorySync.class)
        {
            if (reloadAt == 0L || System.currentTimeMillis() < reloadAt)
            {
                return;
            }

            reloadAt = 0L;
        }

        reload();
    }

    private static void reload()
    {
        FormCategories categories = BBSModClient.getFormCategories();

        if (categories == null)
        {
            return;
        }

        UserFormSection section = categories.getUserForms();

        if (section == null)
        {
            return;
        }

        try
        {
            section.initiate();
            categories.markDirty();

            LOGGER.warn("[BBS Assets] Reloaded " + section.categories.size() + " shared form category(ies)");
        }
        catch (Throwable e)
        {
            /* Runs from the client tick: anything thrown here would take the game down. */
            LOGGER.warn("[BBS Assets] Could not reload the shared form categories: " + e);
        }
    }

    /**
     * How many categories the server manifest describes.
     *
     * <p>Files are named by index, so the highest one plus one is the count. A reorder or a
     * deletion rewrites the set, and the indices always stay contiguous.</p>
     */
    public static int countServerCategories(Collection<String> manifestKeys)
    {
        int highest = -1;

        for (String key : manifestKeys)
        {
            if (key == null || !key.startsWith(FOLDER + "/"))
            {
                continue;
            }

            int index = parseIndex(key.substring(FOLDER.length() + 1));

            if (index > highest)
            {
                highest = index;
            }
        }

        return highest + 1;
    }

    /** Finds stale local category files after a manifest shrinks. The caller reviews the paths before deleting them. */
    public static Set<String> stalePaths(int previous, int serverCount, Collection<String> serverSha1)
    {
        if (previous < 0 || serverCount <= 0 || serverCount >= previous || serverCount >= MAX_CATEGORIES)
        {
            return Set.of();
        }

        File directory = directory();
        File[] files = directory == null ? null : directory.listFiles();

        if (files == null)
        {
            return Set.of();
        }

        Set<String> hashes = new HashSet<>(serverSha1);
        Set<String> stale = new HashSet<>();

        for (File file : files)
        {
            int index = parseIndex(file.getName());

            if (index >= serverCount && index < previous && Files.isRegularFile(file.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
            {
                String sha1 = FileHashes.sha1(file.toPath());

                if (sha1 != null && !hashes.contains(sha1))
                {
                    stale.add(FOLDER + "/" + file.getName());
                }
            }
        }

        return stale;
    }

    private static int parseIndex(String name)
    {
        if (!name.endsWith(".json"))
        {
            return -1;
        }

        try
        {
            return Integer.parseInt(name.substring(0, name.length() - 5));
        }
        catch (NumberFormatException e)
        {
            return -1;
        }
    }
}
