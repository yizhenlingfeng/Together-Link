package mchorse.bbs_together;

import java.util.ArrayList;
import java.util.List;
import mchorse.bbs_mod.settings.SettingsBuilder;
import mchorse.bbs_mod.settings.values.core.ValueString;
import mchorse.bbs_mod.settings.values.numeric.ValueBoolean;
import mchorse.bbs_mod.settings.values.numeric.ValueInt;
import mchorse.bbs_mod.utils.interps.IInterp;
import mchorse.bbs_mod.utils.interps.Interpolations;
import mchorse.bbs_mod.utils.colors.Color;
import mchorse.bbs_mod.utils.colors.Colors;
import mchorse.bbs_mod.utils.keyframes.KeyframeShape;
import mchorse.bbs_together.values.ValueAssetSync;
import mchorse.bbs_together.values.ValueConsent;
import mchorse.bbs_together.values.ValueKeyframeInterpolation;
import mchorse.bbs_together.values.ValueKeyframeShape;

public class TogetherSettings {
    public static final int DEFAULT_ASSET_EGRESS_KBPS = 0;
    public static final int DEFAULT_ASSET_UPLOAD_KBPS = 0;
    public static final int DEFAULT_ASSET_INGRESS_KBPS = 0;
    private static List<ValueConsent> consentOptions;
    public static ValueString cdnUrl;
    public static ValueString cdnToken;
    public static ValueBoolean assetSyncDownload;
    public static ValueBoolean assetSyncUpload;
    public static ValueBoolean assetSyncReceive;
    public static ValueBoolean assetSyncProgressBar;
    public static ValueBoolean assetSyncProgressBarAlways;
    public static ValueBoolean assetAutoSync;
    public static ValueInt assetAutoSyncCooldownSec;
    public static ValueInt assetSendIntervalMs;
    public static ValueInt assetSendBatchKb;
    public static ValueInt assetUploadIntervalMs;
    public static ValueInt assetUploadBatchKb;
    /** Total server->client asset bandwidth budget in KiB/s; 0 = unlimited. */
    public static ValueInt assetEgressKbps;
    /** This client's upload bandwidth budget in KiB/s; 0 = unlimited. */
    public static ValueInt assetUploadKbps;
    /** Total server-side asset ingress budget in KiB/s; 0 = unlimited. */
    public static ValueInt assetIngressKbps;
    /** Per-file transfer limit in MiB. Zero disables the limit. */
    public static ValueInt assetSyncMaxMb;
    public static ValueKeyframeShape defaultKeyframeShape;
    public static ValueBoolean defaultKeyframeInterpolationEnabled;
    public static ValueKeyframeInterpolation defaultKeyframeInterpolation;
    public static ValueBoolean defaultKeyframeColorEnabled;
    public static ValueInt defaultKeyframeColor;
    public static ValueBoolean editLockClips;
    public static ValueInt behaviorLogLimit;
    public static ValueInt coopInviteSeconds;

    public static void register(SettingsBuilder settingsBuilder) {
        settingsBuilder.category("consent");
        consentOptions = List.of(
            new ValueConsent("accept_edits", true),
            new ValueConsent("accept_downloads", false),
            new ValueConsent("accept_uploads", true)
        );
        consentOptions.forEach(settingsBuilder::register);

        settingsBuilder.category("cdn");
        cdnUrl = settingsBuilder.getString("url", "");
        cdnToken = settingsBuilder.getString("token", "");
        assetSyncDownload = new ValueAssetSync("download", true);
        assetSyncUpload = new ValueAssetSync("upload", true);
        assetSyncReceive = new ValueAssetSync("receive", false);
        settingsBuilder.register(assetSyncDownload);
        settingsBuilder.register(assetSyncUpload);
        settingsBuilder.register(assetSyncReceive);
        assetSyncProgressBar = settingsBuilder.getBoolean("progress_bar", true);
        assetSyncProgressBarAlways = settingsBuilder.getBoolean("progress_bar_always", false);
        settingsBuilder.category("server");
        assetAutoSync = settingsBuilder.getBoolean("auto_sync", false);
        assetAutoSyncCooldownSec = settingsBuilder.getInt("auto_sync_cooldown_sec", 20, 5, 300);
        assetSendIntervalMs = settingsBuilder.getInt("asset_send_interval_ms", 10, 0, 10000);
        assetSendBatchKb = settingsBuilder.getInt("asset_send_batch_kb", 1024, 30, 8192);
        assetEgressKbps = settingsBuilder.getInt("asset_egress_kbps", DEFAULT_ASSET_EGRESS_KBPS, 0, 1048576);
        assetUploadIntervalMs = settingsBuilder.getInt("asset_upload_interval_ms", 10, 0, 10000);
        assetUploadBatchKb = settingsBuilder.getInt("asset_upload_batch_kb", 4096, 30, 8192);
        assetUploadKbps = settingsBuilder.getInt("asset_upload_kbps", DEFAULT_ASSET_UPLOAD_KBPS, 0, 1048576);
        assetIngressKbps = settingsBuilder.getInt("asset_ingress_kbps", DEFAULT_ASSET_INGRESS_KBPS, 0, 1048576);
        assetSyncMaxMb = settingsBuilder.getInt("asset_sync_max_mb", 256, 0, 2048);
        settingsBuilder.category("keyframes");
        defaultKeyframeShape = new ValueKeyframeShape("default_shape", KeyframeShape.SQUARE);
        settingsBuilder.register(defaultKeyframeShape);
        defaultKeyframeInterpolationEnabled = settingsBuilder.getBoolean("default_interpolation_enabled", false);
        defaultKeyframeInterpolation = new ValueKeyframeInterpolation("default_interpolation", 0);
        settingsBuilder.register(defaultKeyframeInterpolation);
        defaultKeyframeColorEnabled = settingsBuilder.getBoolean("default_color_enabled", false);
        defaultKeyframeColor = settingsBuilder.getInt("default_color", -1).color();
        editLockClips = settingsBuilder.getBoolean("edit_lock_clips", false);
        settingsBuilder.category("behaviors");
        behaviorLogLimit = settingsBuilder.getInt("behavior_log_limit", 1000, 100, 50000);
        settingsBuilder.category("coop");
        coopInviteSeconds = settingsBuilder.getInt("coop_invite_seconds", 60, 10, 600);
    }

    public static List<ValueConsent> consentOptions() {
        return consentOptions;
    }

    public static boolean hasRequiredConsent() {
        return consentOptions.stream().allMatch(ValueConsent::isSatisfied);
    }

    public static int getBehaviorLogLimit() {
        return behaviorLogLimit == null ? 1000 : Math.max(100, behaviorLogLimit.get());
    }

    public static int getAssetEgressKbps() {
        return assetEgressKbps == null ? DEFAULT_ASSET_EGRESS_KBPS : Math.max(0, assetEgressKbps.get());
    }

    public static int getAssetUploadKbps() {
        return assetUploadKbps == null ? DEFAULT_ASSET_UPLOAD_KBPS : Math.max(0, assetUploadKbps.get());
    }

    public static int getAssetIngressKbps() {
        return assetIngressKbps == null ? DEFAULT_ASSET_INGRESS_KBPS : Math.max(0, assetIngressKbps.get());
    }

    public static int getAssetSyncMaxMb() {
        return assetSyncMaxMb == null ? 256 : Math.max(0, assetSyncMaxMb.get());
    }

    public static int getCoopInviteSeconds() {
        return coopInviteSeconds == null ? 60 : Math.max(10, coopInviteSeconds.get());
    }

    public static KeyframeShape getDefaultKeyframeShape() {
        int index = defaultKeyframeShape == null ? 0 : defaultKeyframeShape.get();
        KeyframeShape[] shapes = KeyframeShape.values();
        return index >= 0 && index < shapes.length ? shapes[index] : KeyframeShape.SQUARE;
    }

    public static IInterp getDefaultKeyframeInterpolation() {
        int index = defaultKeyframeInterpolation == null ? 0 : defaultKeyframeInterpolation.get();
        List<IInterp> interpolations = new ArrayList<>(Interpolations.MAP.values());
        return index >= 0 && index < interpolations.size() ? interpolations.get(index) : Interpolations.LINEAR;
    }

    public static boolean shouldApplyDefaultKeyframeInterpolation() {
        return defaultKeyframeInterpolationEnabled != null && defaultKeyframeInterpolationEnabled.get();
    }

    public static Color getDefaultKeyframeColor() {
        if (defaultKeyframeColorEnabled == null || !defaultKeyframeColorEnabled.get() || defaultKeyframeColor == null) {
            return null;
        }

        int value = defaultKeyframeColor.get();
        return value == -1 ? null : Color.rgba(value | Colors.A100);
    }

    public static boolean shouldEditLockClips() {
        return editLockClips != null && editLockClips.get();
    }
}

