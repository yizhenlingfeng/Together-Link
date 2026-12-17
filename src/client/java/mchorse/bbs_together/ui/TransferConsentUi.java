package mchorse.bbs_together.ui;

import mchorse.bbs_mod.l10n.L10n;
import mchorse.bbs_mod.l10n.keys.IKey;
import mchorse.bbs_mod.settings.values.numeric.ValueBoolean;
import mchorse.bbs_mod.ui.framework.UIBaseMenu;
import mchorse.bbs_mod.ui.framework.UIContext;
import mchorse.bbs_mod.ui.framework.UIScreen;
import mchorse.bbs_mod.ui.framework.elements.UIElement;
import mchorse.bbs_mod.ui.framework.elements.UIScrollView;
import mchorse.bbs_mod.ui.framework.elements.buttons.UIButton;
import mchorse.bbs_mod.ui.framework.elements.buttons.UIIcon;
import mchorse.bbs_mod.ui.framework.elements.buttons.UIToggle;
import mchorse.bbs_mod.ui.framework.elements.overlay.UIOverlay;
import mchorse.bbs_mod.ui.framework.elements.overlay.UIOverlayPanel;
import mchorse.bbs_mod.ui.framework.elements.utils.UIText;
import mchorse.bbs_mod.ui.utils.UI;
import mchorse.bbs_mod.ui.utils.icons.Icons;
import mchorse.bbs_mod.utils.Direction;
import mchorse.bbs_mod.utils.colors.Colors;
import mchorse.bbs_together.TogetherSettings;
import mchorse.bbs_together.network.TogetherClientConsent;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** Connection consent and transfer prompts on the client thread. */
public final class TransferConsentUi {
    private static final Map<String, Review> PROMPTS = new LinkedHashMap<>();

    private TransferConsentUi() {}

    public static IKey text(String key) {
        return L10n.lang("bbs_together.consent." + key);
    }

    public static String serverAddress() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.getCurrentServerEntry() != null) return client.getCurrentServerEntry().address;
        ClientPlayNetworkHandler handler = client.getNetworkHandler();
        return handler == null ? "" : String.valueOf(handler.getConnection().getAddress());
    }

    public static void remove(String key) {
        Review review = PROMPTS.remove(key);
        if (review != null) review.close();
    }

    public static void promptOnJoin(MinecraftClient client) {
        // Opening to LAN reuses the play connection, so JOIN alone misses the host.
        if (client.world != null && client.player != null && client.currentScreen == null
            && client.getOverlay() == null && TogetherClientConsent.shouldPrompt()) {
            UIScreen.open(new ConsentMenu());
        }
    }

    public static void openControls(UIContext context) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.isConnectedToLocalServer()) return;

        ClientPlayNetworkHandler connection = client.getNetworkHandler();
        ConsentPanel panel = new ConsentPanel(text("title"));
        if (context.menu instanceof ConsentMenu menu) {
            panel.onClose(event -> {
                if (UIScreen.getCurrentMenu() == menu) menu.closeThisMenu();
            });
        }

        if (!TogetherClientConsent.available()) {
            panel.line(text("unavailable"));
            panel.buttons(new UIButton(text("close"), b -> panel.close()));
        } else if (TogetherClientConsent.requested()) {
            panel.line(text(TogetherClientConsent.session() == null ? "enabling" : "enabled"));
            panel.buttons(new UIButton(text("revoke"), b -> {
                if (client.getNetworkHandler() == connection) {
                    TogetherClientConsent.revoke();
                }
                panel.close();
            }), new UIButton(text("close"), b -> panel.close()));
        } else {
            TogetherClientConsent.markPrompted();
            addOptInControls(panel, () -> {
                if (client.getNetworkHandler() == connection) {
                    TogetherClientConsent.enable();
                }
            });
        }
        panel.open(context);
    }

    private static final class ConsentMenu extends UIBaseMenu {
        @Override
        public void onOpen(UIBaseMenu oldMenu) {
            super.onOpen(oldMenu);
            openControls(this.context);
        }

        @Override
        public boolean canPause() {
            return false;
        }

        @Override
        public boolean canHideHUD() {
            return false;
        }
    }

    private static void addOptInControls(ConsentPanel panel, Runnable optIn) {
        panel.line(text("intro"));
        panel.line(text("downloads"));
        panel.line(text("uploads"));
        panel.line(text("duration"));
        UIButton enable = new UIButton(text("enable"), b -> {
            if (TogetherSettings.hasRequiredConsent()) {
                optIn.run();
                panel.close();
            }
        });
        enable.setEnabled(TogetherSettings.hasRequiredConsent());
        for (ValueBoolean option : TogetherSettings.consentOptions()) {
            panel.addRow(new ConsentToggle(option, enable));
        }
        panel.buttons(enable, new UIButton(text("decline"), b -> panel.close()));
    }

    public static void offer(String key, IKey title, Supplier<List<IKey>> details, Runnable approve, Runnable decline) {
        Review previous = PROMPTS.remove(key);
        if (previous != null) {
            previous.close();
            previous.onDecline.run();
        }
        if (!TogetherSettings.assetSyncReceive.get()) {
            approve.run();
            return;
        }
        PROMPTS.put(key, new Review(key, title, details, approve, decline));
    }

    public static void approvePendingChanges() {
        List.copyOf(PROMPTS.values()).forEach(Review::approve);
    }

    public static void showPrompt(UIContext context, String key) {
        Review review = PROMPTS.get(key);
        if (review != null && review.panel == null) review.show(context);
    }

    public static void showNext(UIContext context) {
        if (PROMPTS.isEmpty() || UIOverlay.has(context)) return;
        for (Review review : PROMPTS.values()) {
            if (review.panel == null) {
                review.show(context);
                return;
            }
        }
    }

    public static void clear() {
        var reviews = List.copyOf(PROMPTS.values());
        PROMPTS.clear();
        reviews.forEach(Review::close);
    }

    private static final class Review {
        private final String key;
        private final IKey title;
        private final Supplier<List<IKey>> details;
        private final Runnable onApprove;
        private final Runnable onDecline;
        private ConsentPanel panel;

        private Review(String key, IKey title, Supplier<List<IKey>> details, Runnable approve, Runnable decline) {
            this.key = key;
            this.title = title;
            this.details = details;
            this.onApprove = approve;
            this.onDecline = decline;
        }

        private void show(UIContext context) {
            if (!TogetherSettings.assetSyncReceive.get()) {
                approve();
                return;
            }
            panel = new ConsentPanel(title);
            panel.addNotificationButton();
            details.get().forEach(panel::line);
            panel.buttons(new UIButton(text("approve"), b -> approve()), new UIButton(text("decline"), b -> close()));
            panel.onClose(event -> {
                if (PROMPTS.remove(key, this)) onDecline.run();
            });
            panel.open(context);
        }

        private void approve() {
            if (!PROMPTS.remove(key, this)) return;
            close();
            onApprove.run();
        }

        private void close() {
            if (panel != null) panel.close();
        }
    }

    private static final class ConsentToggle extends UIToggle {
        private final UIText caption;

        private ConsentToggle(ValueBoolean option, UIButton enable) {
            super(IKey.EMPTY, option.get(), toggle -> {
                option.set(toggle.getValue());
                enable.setEnabled(TogetherSettings.hasRequiredConsent());
            });
            this.caption = new UIText(text(option.getId()));
            this.caption.relative(this).y(0.5F).anchorY(0.5F).w(1F, -30);
            this.add(this.caption);
        }

        @Override
        public void resize() {
            super.resize();
            this.h(Math.max(14, this.caption.getFlex().getH() + 2));
        }
    }

    private static final class ConsentPanel extends UIOverlayPanel {
        private static final int MAX_WIDTH = 340;
        private static final int MAX_HEIGHT = 300;
        private static final int SCREEN_MARGIN = 12;
        private static final int INSET = 8;
        private static final int TOP = 4;
        private static final int GAP = 4;
        private static final int SCROLLBAR_GUTTER = 10;
        private static final int BUTTON_HEIGHT = 20;
        private static final int FOOTER = BUTTON_HEIGHT + INSET + GAP;

        private final UIScrollView body = new UIScrollView();

        private ConsentPanel(IKey title) {
            super(title);
            this.content.w(1F);
            this.title.w(1F, -26);
            this.body.column(GAP).vertical().scroll();
            this.body.relative(this.content).xy(INSET, TOP).w(1F, -INSET * 2).h(1F, -TOP - FOOTER);
            this.content.add(this.body);
        }

        private void addNotificationButton() {
            UIIcon notifications = new UIIcon(Icons.BUBBLE, button -> TogetherSettings.assetSyncReceive.set(false)) {
                @Override
                protected void renderSkin(UIContext context) {
                    super.renderSkin(context);
                    for (int offset = -6; offset < 6; offset++) {
                        int x = this.area.mx() + offset;
                        int y = this.area.my() + offset;
                        context.batcher.box(x - 1, y - 1, x + 1, y + 1, 0xFF000000 | Colors.NEGATIVE);
                    }
                }
            };
            notifications.tooltip(text("mute_changes"), Direction.LEFT);
            this.content.w(1F, -20);
            this.icons.add(notifications);
        }

        private void addRow(UIElement row) {
            row.relative(this.body).w(1F, -SCROLLBAR_GUTTER);
            this.body.add(row);
        }

        private void line(IKey text) {
            this.addRow(new UIText(text));
        }

        private void buttons(UIButton... buttons) {
            UIElement row = UI.row(GAP, buttons);
            row.relative(this.content).x(INSET).y(1F, -BUTTON_HEIGHT - INSET).w(1F, -INSET * 2).h(BUTTON_HEIGHT);
            this.content.add(row);
        }

        @Override
        public boolean isResizable() {
            return false;
        }

        @Override
        public void resize() {
            UIElement overlay = this.getParent();
            if (overlay == null) {
                super.resize();
                return;
            }

            this.w(Math.min(MAX_WIDTH, overlay.area.w - SCREEN_MARGIN * 2));
            super.resize();

            // The first pass establishes the width and wraps the text. Lay out the viewport
            // and footer again if the measured content needs a different height.
            int rowsHeight = 0;
            for (var child : this.body.getChildren()) {
                rowsHeight += ((UIElement) child).getFlex().getH() + GAP;
            }
            int bodyHeight = Math.max(0, rowsHeight - GAP);
            int chromeHeight = this.content.getFlex().y.offset + TOP + FOOTER;
            int maxHeight = Math.min(MAX_HEIGHT, overlay.area.h - SCREEN_MARGIN * 2);
            int height = Math.min(chromeHeight + bodyHeight, Math.max(chromeHeight, maxHeight));
            if (this.area.h != height || this.body.scroll.scrollSize != bodyHeight) {
                this.h(height);
                super.resize();
            }
        }

        private void open(UIContext context) {
            UIOverlay overlay = UIOverlay.addOverlay(context, this, 1F, 0.5F);
            if (this.getFlex().x.offset != 0 || this.getFlex().y.offset != 0) {
                this.xy(0.5F, 0.5F);
                overlay.resize();
            }
        }
    }
}
