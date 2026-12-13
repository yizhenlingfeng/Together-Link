package mchorse.bbs_together.ui;

import mchorse.bbs_mod.l10n.L10n;
import mchorse.bbs_mod.l10n.keys.IKey;
import mchorse.bbs_mod.ui.framework.UIContext;
import mchorse.bbs_mod.ui.framework.elements.UIElement;
import mchorse.bbs_mod.ui.framework.elements.UIScrollView;
import mchorse.bbs_mod.ui.framework.elements.buttons.UIButton;
import mchorse.bbs_mod.ui.framework.elements.buttons.UIToggle;
import mchorse.bbs_mod.ui.framework.elements.overlay.UIOverlay;
import mchorse.bbs_mod.ui.framework.elements.overlay.UIOverlayPanel;
import mchorse.bbs_mod.ui.framework.elements.utils.UIText;
import mchorse.bbs_mod.ui.utils.UI;
import mchorse.bbs_together.network.TogetherClientConsent;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** BBS dashboard controls for enabling Together and reviewing each proposed transfer. */
public final class TransferConsentUi {
    private static final Map<String, Review> PENDING = new LinkedHashMap<>();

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
        PENDING.remove(key);
    }

    public static void firstOpen(UIContext context) {
        if (TogetherClientConsent.firstPrompt()) {
            openControls(context);
        }
    }

    public static void openControls(UIContext context) {
        ClientPlayNetworkHandler connection = MinecraftClient.getInstance().getNetworkHandler();
        ConsentPanel panel = new ConsentPanel(text("title"));

        if (!TogetherClientConsent.available()) {
            panel.line(text("unavailable"));
            panel.buttons(new UIButton(text("close"), b -> panel.close()));
        } else if (TogetherClientConsent.requested()) {
            panel.line(text(TogetherClientConsent.session() == null ? "enabling" : "enabled"));
            panel.buttons(new UIButton(text("revoke"), b -> {
                if (MinecraftClient.getInstance().getNetworkHandler() == connection) {
                    TogetherClientConsent.revoke();
                }
                panel.close();
            }), new UIButton(text("close"), b -> panel.close()));
        } else {
            addOptInControls(panel, () -> {
                if (MinecraftClient.getInstance().getNetworkHandler() == connection) {
                    TogetherClientConsent.enable();
                }
            });
        }
        panel.open(context);
    }

    private static void addOptInControls(ConsentPanel panel, Runnable optIn) {
        panel.line(text("intro"));
        panel.line(text("downloads"));
        panel.line(text("uploads"));
        panel.line(text("duration"));
        List<UIToggle> boxes = new ArrayList<>();
        UIButton enable = new UIButton(text("enable"), b -> {
            if (boxes.stream().allMatch(UIToggle::getValue)) {
                optIn.run();
                panel.close();
            }
        });
        enable.setEnabled(false);
        for (String key : List.of("accept_edits", "accept_downloads", "accept_uploads")) {
            UIToggle box = new ConsentToggle(text(key),
                b -> enable.setEnabled(boxes.stream().allMatch(UIToggle::getValue)));
            boxes.add(box);
            panel.addRow(box);
        }
        panel.buttons(enable, new UIButton(text("decline"), b -> panel.close()));
    }

    public static void offer(String key, IKey title, List<IKey> details, Runnable approve, Runnable decline) {
        Review previous = PENDING.put(key, new Review(title, List.copyOf(details), approve, decline));
        if (previous != null) {
            previous.decline.run();
        }
    }

    public static void showPending(UIContext context, String key) {
        Review review = PENDING.get(key);
        if (review != null && !review.shown) show(context, key, review);
    }

    public static void showNext(UIContext context) {
        if (PENDING.isEmpty() || UIOverlay.has(context)) {
            return;
        }
        for (var entry : PENDING.entrySet()) {
            if (!entry.getValue().shown) {
                show(context, entry.getKey(), entry.getValue());
                return;
            }
        }
    }

    public static void openPending(UIContext context) {
        ConsentPanel panel = new ConsentPanel(text("pending"));
        if (PENDING.isEmpty()) {
            panel.line(text("empty"));
        }
        PENDING.forEach((key, review) -> panel.addRow(new UIButton(review.title, b -> {
            panel.close();
            if (PENDING.get(key) == review) {
                show(context, key, review);
            }
        })));
        panel.buttons(new UIButton(text("close"), b -> panel.close()));
        panel.open(context);
    }

    public static void clear() {
        PENDING.clear();
    }

    private static void show(UIContext context, String key, Review review) {
        review.shown = true;
        ConsentPanel panel = new ConsentPanel(review.title);
        review.details.forEach(panel::line);
        panel.buttons(new UIButton(text("approve"), b -> {
            panel.close();
            if (PENDING.remove(key, review)) {
                review.approve.run();
            }
        }), new UIButton(text("decline"), b -> {
            panel.close();
            if (PENDING.remove(key, review)) {
                review.decline.run();
            }
        }));
        panel.open(context);
    }

    private static final class Review {
        private final IKey title;
        private final List<IKey> details;
        private final Runnable approve;
        private final Runnable decline;
        private boolean shown;

        private Review(IKey title, List<IKey> details, Runnable approve, Runnable decline) {
            this.title = title;
            this.details = details;
            this.approve = approve;
            this.decline = decline;
        }
    }

    private static final class ConsentToggle extends UIToggle {
        private final UIText caption;

        private ConsentToggle(IKey label, Consumer<UIToggle> callback) {
            super(IKey.EMPTY, false, callback);
            this.caption = new UIText(label);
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
