package mchorse.bbs_together;

import mchorse.bbs_mod.ui.framework.elements.input.keyframes.UIKeyframeSheet;
import mchorse.bbs_mod.utils.colors.Color;
import mchorse.bbs_mod.utils.keyframes.Keyframe;
import mchorse.bbs_mod.utils.keyframes.KeyframeStyle;
import mchorse.bbs_together.TogetherSettings;

public final class DefaultKeyframeStyle {
    private static final ThreadLocal<Boolean> APPLY_TO_NEXT_KEYFRAME = ThreadLocal.withInitial(() -> false);

    private DefaultKeyframeStyle() {
    }

    public static void beginAddKeyframe(UIKeyframeSheet uIKeyframeSheet, float f) {
        boolean bl = false;
        if (uIKeyframeSheet != null && uIKeyframeSheet.channel != null) {
            for (Object e : uIKeyframeSheet.channel.getKeyframes()) {
                Keyframe keyframe;
                if (!(e instanceof Keyframe) || (keyframe = (Keyframe)e).getTick() != f) continue;
                bl = true;
                break;
            }
        }
        APPLY_TO_NEXT_KEYFRAME.set(!bl);
    }

    public static void applyDefaultsToNewKeyframe(Keyframe<?> keyframe) {
        try {
            if (Boolean.TRUE.equals(APPLY_TO_NEXT_KEYFRAME.get())) {
                DefaultKeyframeStyle.applyDefaults(keyframe);
            }
        }
        finally {
            APPLY_TO_NEXT_KEYFRAME.remove();
        }
    }

    /**
     * Applies the configured default style to a freshly created keyframe. BBS stores shape and
     * colour on {@link KeyframeStyle} (Keyframe#getStyle), not on the keyframe itself, so the style
     * has to be written through that object.
     */
    private static void applyDefaults(Keyframe<?> keyframe) {
        if (keyframe == null) {
            return;
        }

        KeyframeStyle style = keyframe.getStyle();

        if (style != null) {
            style.setShape(TogetherSettings.getDefaultKeyframeShape());

            Color color = TogetherSettings.getDefaultKeyframeColor();

            if (color != null) {
                style.setColor(color);
            }
        }

        if (TogetherSettings.shouldApplyDefaultKeyframeInterpolation()) {
            keyframe.getInterpolation().setInterp(TogetherSettings.getDefaultKeyframeInterpolation());
        }
    }
}

