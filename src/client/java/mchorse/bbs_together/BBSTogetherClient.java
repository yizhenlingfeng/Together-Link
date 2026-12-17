package mchorse.bbs_together;

import mchorse.bbs_mod.BBSMod;
import mchorse.bbs_mod.api.BBSAddonMod;
import mchorse.bbs_mod.api.Subscribe;
import mchorse.bbs_mod.api.client.events.RegisterDashboardPanelsEvent;
import mchorse.bbs_mod.api.client.events.RegisterL10nEvent;
import mchorse.bbs_mod.l10n.L10n;
import mchorse.bbs_mod.resources.Link;
import mchorse.bbs_mod.resources.packs.InternalAssetsSourcePack;
import mchorse.bbs_mod.ui.utils.icons.Icons;
import mchorse.bbs_together.ui.UIServerBehaviorsPanel;
import mchorse.bbs_together.ui.commits.CommitUi;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.loader.api.FabricLoader;

@Environment(value=EnvType.CLIENT)
public class BBSTogetherClient implements BBSAddonMod {
    @Subscribe
    public void onRegisterL10n(RegisterL10nEvent event) {
        event.l10n.registerOne(lang -> new Link(TogetherSourcePack.PREFIX, "strings/" + lang + ".json"));

        // POV 1.1.1 registers both language paths without registering their BBS asset source.
        var provider = BBSMod.getProvider();
        if (FabricLoader.getInstance().isModLoaded("bbs_pov") && !provider.getSourceKeys().contains("bbs_pov")) {
            var pov = new InternalAssetsSourcePack("bbs_pov", "assets/bbs_pov", BBSTogetherClient.class);
            if (pov.hasAsset(new Link("bbs_pov", "strings/en_us.json"))) {
                provider.register(pov);
            }
        }
    }

    @Subscribe
    public void onRegisterDashboardPanels(RegisterDashboardPanelsEvent event) {
        event.dashboard.getPanels().registerPanel(new UIServerBehaviorsPanel(event.dashboard),
            L10n.lang("bbs_together.behaviors.title"), Icons.SERVER);
        CommitUi.install(event.dashboard);
    }
}
