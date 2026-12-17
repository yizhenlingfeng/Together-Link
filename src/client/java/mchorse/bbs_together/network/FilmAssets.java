package mchorse.bbs_together.network;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import mchorse.bbs_mod.BBSMod;
import mchorse.bbs_mod.data.types.BaseType;
import mchorse.bbs_mod.data.types.MapType;
import mchorse.bbs_mod.l10n.keys.IKey;
import mchorse.bbs_mod.resources.Link;
import mchorse.bbs_together.TogetherSettings;
import mchorse.bbs_together.ui.TransferConsentUi;
import mchorse.bbs_together.utils.AssetPaths;
import mchorse.bbs_together.utils.ModelPathUtils;
import net.minecraft.client.MinecraftClient;

/** Inspect the approved film locally. No inventory or external URL is sent to a provider. */
final class FilmAssets {
    private static final Set<String> FIELDS = Set.of("model", "texture", "material_textures", "audio", "video", "font",
        "effect", "structure", "pov_hand_texture", "pov_hand_model");
    private static final int MAX_REFERENCES = 512;
    private static final String REVIEW = "film-assets";

    private FilmAssets() {}

    static Map<String, String> references(MapType film) {
        Map<String, String> paths = new LinkedHashMap<>();
        collect(film, "", paths, 0);
        return paths;
    }

    private static void collect(BaseType data, String field, Map<String, String> paths, int depth) {
        if (data == null || depth > 64 || paths.size() >= MAX_REFERENCES) return;
        if (data.isMap()) {
            for (String key : data.asMap().keys()) {
                String context = FIELDS.contains(key) ? key : switch (key) {
                    case "keyframes", "value", "values", "data" -> field;
                    default -> "material_textures".equals(field) ? field : "";
                };
                collect(data.asMap().get(key), context, paths, depth + 1);
            }
        } else if (data.isList()) {
            for (BaseType value : data.asList()) collect(value, field, paths, depth + 1);
        } else if (data.isString()) {
            String value = data.asString();
            if (value.isBlank() || field.isEmpty() && !value.startsWith("assets:")) return;
            if (value.startsWith("http:") || value.startsWith("https:")) {
                paths.put("url", "external");
                return;
            }
            Link link = Link.create(value);
            if (!Link.isAssets(link)) {
                if (!"color".equals(link.source)) paths.put(link.source + ":…", "provider");
                return;
            }
            boolean model = field.equals("model") || field.equals("pov_hand_model");
            String path = switch (field) {
                case "model", "pov_hand_model" -> "models/" + link.path;
                case "effect" -> "particles/" + link.path + ".json";
                case "structure" -> "structures/" + link.path + ".nbt";
                default -> link.path;
            };
            if (AssetPaths.isPublishable(path)) paths.put(path, model ? "model" : "file");
        }
    }

    static void review(TogetherClientConsent.Session session, String film, Map<String, String> paths) {
        TransferConsentUi.remove(REVIEW);
        if (paths.isEmpty()) return;
        AssetTransferClient.scan(() -> {
            var manifest = AssetTransferClient.current(session);
            if (!session.active() || manifest == null) return;
            try {
                var results = inspect(paths, manifest.entries(), BBSMod.getAssetsFolder(), TogetherClientNetwork.clientMaxAssetBytes());
                MinecraftClient.getInstance().execute(() -> {
                    boolean truncated = paths.size() >= MAX_REFERENCES || results.size() >= MAX_REFERENCES;
                    if (!manifest.active() || !truncated && results.values().stream().allMatch("local"::equals)) return;
                    TransferConsentUi.offer(REVIEW, TransferConsentUi.text("dependency_title").format(film),
                        () -> details(results, truncated), () -> {
                            if (!manifest.active()) return;
                            if (TogetherSettings.assetSyncReceive.get()) TogetherClientNetwork.requestModelResync();
                            else if (results.containsValue("download")) TogetherClientNetwork.checkAssetChanges(session);
                        }, () -> {});
                });
            } catch (RuntimeException failure) {
                org.slf4j.LoggerFactory.getLogger(FilmAssets.class).warn("Could not check film assets for {}", film, failure);
            }
        });
    }

    private static List<IKey> details(Map<String, String> results, boolean truncated) {
        List<IKey> lines = new ArrayList<>();
        results.forEach((path, state) -> lines.add(TransferConsentUi.text("dependency_" + state).format(path)));
        if (truncated) lines.add(TransferConsentUi.text("dependency_truncated"));
        lines.add(TransferConsentUi.text("dependency_review"));
        return lines;
    }

    private static Map<String, String> inspect(Map<String, String> paths, Map<String, AssetDownloadEntry> entries,
                                                File root, long limit) {
        Map<String, String> results = new LinkedHashMap<>();
        var definitions = ModelPathUtils.definitionRoots(entries.keySet());
        for (var item : paths.entrySet()) {
            String path = item.getKey();
            if ("model".equals(item.getValue())) {
                var files = entries.keySet().stream().filter(key -> key.startsWith(path + "/")
                    && path.substring(7).equals(ModelPathUtils.extractModelId(key, definitions::contains))).toList();
                if (files.isEmpty()) {
                    if (AssetPaths.resolveSafe(root, path) == null) continue;
                    var available = BBSMod.getProvider().getLinksFromPath(Link.assets(path), false);
                    boolean found = !ModelPathUtils.definitionRoots(available.stream().map(link -> link.path).toList()).isEmpty();
                    results.put(path, found ? "local" : "unknown");
                } else {
                    for (String file : files) {
                        String state = status(file, root, entries.get(file), limit);
                        if (!state.equals("local")) results.put(file, state);
                        if (results.size() >= MAX_REFERENCES) break;
                    }
                }
            } else if ("file".equals(item.getValue())) {
                results.put(path, status(path, root, entries.get(path), limit));
            } else {
                results.put(path, item.getValue());
            }
            if (results.size() >= MAX_REFERENCES) break;
        }
        return results;
    }

    private static String status(String path, File root, AssetDownloadEntry entry, long limit) {
        if (AssetPaths.resolveSafe(root, path) == null) return "unknown";
        if (AssetPaths.resolveExistingFile(root, path) != null || BBSMod.getProvider().hasAsset(Link.assets(path))) return "local";
        if (entry == null) return "unknown";
        return entry.size() > limit ? "oversize" : "download";
    }
}
