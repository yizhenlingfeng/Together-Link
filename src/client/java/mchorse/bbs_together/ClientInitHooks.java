package mchorse.bbs_together;

import java.util.ArrayList;
import java.util.List;
import mchorse.bbs_mod.l10n.keys.IKey;
import mchorse.bbs_mod.settings.ui.UIValueFactory;
import mchorse.bbs_mod.settings.ui.UIValueMap;
import mchorse.bbs_mod.settings.values.numeric.ValueBoolean;
import mchorse.bbs_mod.ui.UIKeys;
import mchorse.bbs_mod.ui.framework.UIContext;
import mchorse.bbs_mod.ui.framework.elements.buttons.UIIcon;
import mchorse.bbs_mod.ui.framework.elements.buttons.UIToggle;
import mchorse.bbs_mod.ui.framework.elements.context.UIInterpolationContextMenu;
import mchorse.bbs_mod.ui.framework.elements.input.keyframes.shapes.IKeyframeShapeRenderer;
import mchorse.bbs_mod.ui.framework.elements.input.keyframes.shapes.KeyframeShapeRenderers;
import mchorse.bbs_mod.ui.framework.tooltips.InterpolationTooltip;
import mchorse.bbs_mod.ui.utils.icons.Icon;
import mchorse.bbs_mod.ui.utils.icons.Icons;
import mchorse.bbs_mod.utils.interps.IInterp;
import mchorse.bbs_mod.utils.interps.Interpolation;
import mchorse.bbs_mod.utils.interps.Interpolations;
import mchorse.bbs_mod.utils.keyframes.KeyframeShape;
import mchorse.bbs_together.values.ValueAssetSync;
import mchorse.bbs_together.values.ValueConsent;
import mchorse.bbs_together.values.ValueKeyframeInterpolation;
import mchorse.bbs_together.values.ValueKeyframeShape;
import net.minecraft.client.MinecraftClient;

public class ClientInitHooks {
    private static boolean registered;

    public static void registerSettingUIs() {
        if (registered) {
            return;
        }
        registered = true;
        UIValueMap.register(ValueConsent.class, (option, ui) -> {
            var toggle = UIValueFactory.booleanUI(option, null);
            toggle.resetFlex();
            // The dashboard reuses its settings panel after edits in the consent dialog.
            toggle.valueBinding(() -> toggle.setValue(option.get()));
            return List.of(toggle);
        });
        UIValueMap.register(ValueAssetSync.class, (option, ui) -> {
            UIToggle toggle = assetSyncToggle(option);
            toggle.resetFlex();
            return List.of(toggle);
        });
        UIValueMap.register(ValueKeyframeShape.class, (option, ui) -> {
            UIIcon icon = new UIIcon(() -> shapeIcon(option.get()), button -> {
                UIContext context = button.getContext();
                if (context == null) return;

                context.replaceContextMenu(menu -> {
                    KeyframeShape selected = shapeAt(option.get());
                    for (KeyframeShape shape : KeyframeShape.values()) {
                        IKeyframeShapeRenderer renderer = KeyframeShapeRenderers.SHAPES.get(shape);
                        if (renderer == null) continue;
                        menu.action(renderer.getIcon(), renderer.getLabel(), shape == selected, () -> option.set(shape.ordinal()));
                    }
                });
            });
            icon.tooltip(shapeLabel(option.get()));
            return List.of(UIValueFactory.column(icon, option));
        });
        UIValueMap.register(ValueKeyframeInterpolation.class, (option, ui) -> {
            UIIcon icon = new UIIcon(() -> interpolationIcon(option.get()), button -> {
                UIContext context = button.getContext();
                if (context == null) return;

                Interpolation interpolation = new Interpolation("default_interpolation_picker",
                    Interpolations.MAP, interpolationAt(option.get()));
                context.replaceContextMenu(new UIInterpolationContextMenu(interpolation)
                    .callback(() -> option.set(interpolationIndex(interpolation.getInterp()))));
            });
            icon.tooltip(new InterpolationTooltip(0F, 0.5F, () -> interpolationAt(option.get())));
            return List.of(UIValueFactory.column(icon, option));
        });
    }

    public static UIToggle assetSyncToggle(ValueBoolean option) {
        UIToggle toggle = UIValueFactory.booleanUI(option, null);
        // Hide the saved transfer preferences in a private world without overwriting them.
        Runnable refresh = () -> {
            boolean enabled = option == TogetherSettings.assetSyncReceive
                || !MinecraftClient.getInstance().isConnectedToLocalServer();
            toggle.setEnabled(enabled);
            toggle.setValue(enabled && option.get());
        };
        refresh.run();
        toggle.valueBinding(refresh);
        return toggle;
    }

    private static KeyframeShape shapeAt(int index) {
        KeyframeShape[] shapes = KeyframeShape.values();
        return index >= 0 && index < shapes.length ? shapes[index] : KeyframeShape.SQUARE;
    }

    private static Icon shapeIcon(int index) {
        IKeyframeShapeRenderer renderer = KeyframeShapeRenderers.SHAPES.get(shapeAt(index));
        return renderer != null ? renderer.getIcon() : Icons.SHAPES;
    }

    private static IKey shapeLabel(int index) {
        IKeyframeShapeRenderer renderer = KeyframeShapeRenderers.SHAPES.get(shapeAt(index));
        return renderer != null ? renderer.getLabel() : UIKeys.KEYFRAMES_SHAPES_SQUARE;
    }

    private static List<IInterp> interpolations() {
        return new ArrayList<>(Interpolations.MAP.values());
    }

    private static IInterp interpolationAt(int index) {
        List<IInterp> list = ClientInitHooks.interpolations();
        return index >= 0 && index < list.size() ? list.get(index) : Interpolations.LINEAR;
    }

    private static Icon interpolationIcon(int index) {
        return UIInterpolationContextMenu.INTERP_ICON_MAP.getOrDefault(interpolationAt(index), Icons.INTERP_LINEAR);
    }

    private static int interpolationIndex(IInterp interpolation) {
        return Math.max(0, interpolations().indexOf(interpolation));
    }
}

