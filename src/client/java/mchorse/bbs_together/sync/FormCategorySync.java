package mchorse.bbs_together.sync;

import mchorse.bbs_mod.BBSMod;
import mchorse.bbs_mod.BBSModClient;
import mchorse.bbs_mod.forms.FormCategories;
import mchorse.bbs_mod.forms.sections.UserFormSection;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Migrates BBS form categories to the shared asset folder and reloads approved changes. */
public final class FormCategorySync
{
    private static final Logger LOGGER = LoggerFactory.getLogger("bbs_together/FormCategorySync");
    /** Folder under {@code config/bbs/assets} that holds the shared categories. */
    public static final String FOLDER = "form_categories";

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

    /** Copy legacy categories once when the shared folder is first created. */
    public static synchronized void ensureMigrated()
    {
        if (migrated)
        {
            return;
        }

        File target = directory();

        if (target == null)
        {
            // Retry once BBS has resolved its asset folder.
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
                LOGGER.warn("[BBS Assets] Could not migrate form category {}", file.getName(), e);
            }
        }

        LOGGER.info("[BBS Assets] Migrated {} form category files into {}", copied, target);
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

            LOGGER.info("[BBS Assets] Reloaded {} shared form categories", section.categories.size());
        }
        catch (Throwable e)
        {
            LOGGER.warn("[BBS Assets] Could not reload shared form categories", e);
        }
    }
}
