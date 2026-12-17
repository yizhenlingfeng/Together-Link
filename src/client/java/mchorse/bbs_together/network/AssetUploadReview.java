package mchorse.bbs_together.network;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import mchorse.bbs_mod.l10n.keys.IKey;
import mchorse.bbs_together.TogetherSettings;
import mchorse.bbs_together.bbsop.BbsOpClientState;
import mchorse.bbs_together.bbsop.BbsOpDomain;
import mchorse.bbs_together.locks.AssetLockClient;
import mchorse.bbs_together.ui.TransferConsentUi;
import mchorse.bbs_together.utils.AssetPaths;
import org.slf4j.LoggerFactory;

/** A review is tied to one game connection, one server manifest and exact local contents. */
final class AssetUploadReview {
    record Candidate(String path, AssetTransferClient.LocalFile local, boolean manual) {
        String folder() {
            String group = AssetBundle.root(path);
            if (!group.isEmpty()) return group.substring(0, group.length() - 1);
            int slash = path.indexOf('/');
            return slash < 0 ? "/" : path.substring(0, slash);
        }
    }

    private AssetUploadReview() {}

    static boolean allowed(String path) {
        return BbsOpClientState.canEditDomain(BbsOpDomain.UPLOAD)
            && BbsOpClientState.canEditDomain(BbsOpDomain.assetDomain(path))
            && AssetLockClient.canEditModelPath(path);
    }

    static boolean possibleStub(String path, AssetTransferClient.LocalFile local) {
        String name = path.toLowerCase(Locale.ROOT);
        return name.endsWith(".json") && local.sha256().equals("44136fa355b3678a1146ad16f7e8649e94fb4fc21fe77e8310c060f61caaff8a")
            || name.endsWith(".png") && local.sha256().equals("b7a95783e8c945e9f2566ec4baaf0d118564bc09278f801c44f44140cfb2f1c0");
    }

    private static boolean automated(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        return BbsOpDomain.assetDomain(path) != BbsOpDomain.OTHER_ASSETS
            && !lower.endsWith(".zip") && !lower.endsWith(".rar") && !lower.endsWith(".7z")
            && !lower.endsWith(".psd") && !lower.endsWith(".blend") && !lower.endsWith(".kra");
    }

    static void findNew(AssetTransferClient.Manifest manifest, File root, long limit, boolean manual,
                        List<Candidate> selected, Set<String> incomplete) {
        if (!root.isDirectory() || !BbsOpClientState.canEditDomain(BbsOpDomain.UPLOAD)) return;
        Path directory = root.toPath();
        try (var paths = Files.walk(directory)) {
            var files = paths.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)).iterator();
            while (manifest.active() && files.hasNext()) {
                Path local = files.next();
                String path = directory.relativize(local).toString().replace(File.separatorChar, '/');
                if (manifest.removed().containsKey(path) || !AssetPaths.isPublishable(path)
                    || (!manual && !automated(path)) || AssetPaths.resolveExistingFile(root, path) == null) continue;
                if (!allowed(path) || Files.size(local) > limit) {
                    incomplete.add(AssetBundle.root(path));
                    continue;
                }
                if (manifest.entries().containsKey(path)) continue;
                var snapshot = AssetTransferClient.LocalFile.read(local);
                if (snapshot == null || snapshot.size() == 0 || (!manual && possibleStub(path, snapshot))) continue;
                selected.add(new Candidate(path, snapshot, manual));
            }
        } catch (IOException | java.io.UncheckedIOException failure) {
            LoggerFactory.getLogger(AssetUploadReview.class).warn("Incomplete local asset scan", failure);
            selected.clear();
        }
    }

    static boolean canOffer(String path, AssetTransferClient.LocalFile local, boolean manual) {
        return local.size() > 0 && allowed(path) && (manual || automated(path) && !possibleStub(path, local));
    }

    static void offer(AssetTransferClient.Manifest manifest, File root, List<Candidate> selected) {
        if (selected.isEmpty() || !manifest.active()) return;
        boolean manual = selected.get(0).manual();
        if (!manual && !TogetherSettings.assetSyncUpload.get()) return;
        Map<String, List<Candidate>> groups = new TreeMap<>();
        for (Candidate item : selected) {
            groups.computeIfAbsent(item.folder(), ignored -> new ArrayList<>()).add(item);
        }
        String address = TransferConsentUi.serverAddress();
        var session = manifest.session();
        groups.forEach((folder, items) -> {
            if (session.uploadingFolders.contains(folder)) return;
            items.sort(Comparator.comparing(Candidate::path));
            TransferConsentUi.offer("upload:" + folder, TransferConsentUi.text("upload_folder").format(folder),
                () -> details(manifest, address, items), () -> {
                    if (!session.active() || !address.equals(TransferConsentUi.serverAddress())) return;
                    if (!manual && !TogetherSettings.assetSyncUpload.get()) return;
                    TogetherClientNetwork.uploadAssets(manifest, root, folder, List.copyOf(items));
                }, () -> {});
        });
    }

    private static List<IKey> details(AssetTransferClient.Manifest manifest, String address, List<Candidate> items) {
        List<IKey> lines = new ArrayList<>();
        lines.add(TransferConsentUi.text("upload_target").format(address));
        lines.add(TransferConsentUi.text("upload_total").format(items.size(), items.stream().mapToLong(i -> i.local.size()).sum()));
        for (Candidate item : items) {
            String action = manifest.entries().containsKey(item.path) ? "upload_replace" : "upload_create";
            if (possibleStub(item.path, item.local)) action = "upload_stub";
            lines.add(TransferConsentUi.text(action).format(item.path, item.local.size()));
        }
        return lines;
    }
}
