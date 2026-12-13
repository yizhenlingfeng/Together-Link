package mchorse.bbs_together.mixin;

import mchorse.bbs_mod.data.types.MapType;
import mchorse.bbs_mod.film.Film;
import mchorse.bbs_mod.l10n.L10n;
import mchorse.bbs_mod.l10n.keys.IKey;
import mchorse.bbs_mod.network.ClientNetwork;
import mchorse.bbs_mod.settings.values.core.ValueGroup;
import mchorse.bbs_mod.ui.ContentType;
import mchorse.bbs_mod.ui.UIKeys;
import mchorse.bbs_mod.ui.dashboard.list.UIDataPathList;
import mchorse.bbs_mod.ui.dashboard.panels.UIDataDashboardPanel;
import mchorse.bbs_mod.ui.dashboard.panels.overlay.UICRUDOverlayPanel;
import mchorse.bbs_mod.ui.dashboard.panels.overlay.UIDataOverlayPanel;
import mchorse.bbs_mod.ui.framework.UIContext;
import mchorse.bbs_mod.ui.utils.context.MenuIcon;
import mchorse.bbs_mod.ui.utils.context.MenuVerb;
import mchorse.bbs_mod.ui.utils.icons.Icons;
import mchorse.bbs_mod.ui.utils.presets.UICopyPasteController;
import mchorse.bbs_mod.utils.DataPath;
import mchorse.bbs_mod.utils.repos.RepositoryOperation;
import mchorse.bbs_together.bbsop.BbsOpClientState;
import mchorse.bbs_together.bbsop.BbsOpDomain;
import mchorse.bbs_together.locks.AssetLockType;
import mchorse.bbs_together.network.FilmTransferClient;
import mchorse.bbs_together.network.TogetherClientConsent;
import mchorse.bbs_together.network.TogetherClientNetwork;
import mchorse.bbs_together.network.TogetherServerNetwork;
import mchorse.bbs_together.ui.AssetLockUi;
import mchorse.bbs_together.ui.IFilmListMarker;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

@Environment(value=EnvType.CLIENT)
@Mixin(value={UIDataOverlayPanel.class}, remap=false)
public class UIDataOverlayPanelMixin {
    @Shadow(remap=false)
    protected UIDataDashboardPanel<?> panel;

    @Shadow(remap=false)
    protected UICopyPasteController copyPasteController;

    @Unique
    private String together$renameFrom;
    @Unique
    private String together$deleteId;

    @Inject(method={"addNewData(Lmchorse/bbs_mod/ui/framework/UIContext;Ljava/lang/String;Lmchorse/bbs_mod/data/types/MapType;)V"}, at={@At(value="TAIL")}, remap=false)
    private void onAddNewData(UIContext context, String name, MapType data, CallbackInfo ci) {
        this.together_syncNewFilm();
    }

    @Inject(
        method = "addNewData(Lmchorse/bbs_mod/ui/framework/UIContext;Ljava/lang/String;Lmchorse/bbs_mod/data/types/MapType;)V",
        at = @At("HEAD"), cancellable = true, remap = false
    )
    private void together$pasteFilm(UIContext context, String id, MapType data, CallbackInfo ci) {
        TogetherClientConsent.Session session = TogetherClientConsent.session();
        if (data == null || this.panel.getType() != ContentType.FILMS || session == null) {
            return;
        }

        ci.cancel();

        if (id.isBlank() || id.endsWith("/")) {
            context.notifyError(UIKeys.PANELS_MODALS_EMPTY);
            return;
        }

        UIDataPathList namesList = ((UICRUDOverlayPanel) (Object) this).namesList;
        IKey failure = L10n.lang("bbs_together.film_paste.failed").format(id);

        if (!BbsOpClientState.canEditDomain(BbsOpDomain.FILM) || namesList.hasInHierarchy(id)) {
            context.notifyError(failure);
            return;
        }

        MapType request = new MapType();
        request.putString("id", id);
        request.put("data", data);
        request.putBool(TogetherServerNetwork.FILM_CREATE_KEY, true);
        ValueGroup source = this.panel.getData();

        ClientNetwork.sendManagerData(RepositoryOperation.SAVE, request, result -> {
            if (!session.active()) return;
            this.panel.requestNames();

            if (!result.isNumeric() || !result.asNumeric().boolValue()) {
                context.notifyError(failure);
                return;
            }

            TogetherClientNetwork.evictCachedFilm(id);

            if (this.panel.getData() == source && this.panel.getContext() == context) {
                if (BbsOpClientState.canEdit(BbsOpDomain.FILM.id)) {
                    this.panel.save();
                }

                FilmTransferClient.readback(() -> this.panel.requestData(id));
            }
        });
    }

    @Inject(method={"addNewFolder"}, at={@At(value="TAIL")}, remap=false)
    private void onAddNewFolder(String path, CallbackInfo ci) {
        TogetherClientNetwork.sendFilmListChanged();
    }

    @Inject(method={"dupeData"}, at={@At(value="TAIL")}, remap=false)
    private void onDupeData(String name, CallbackInfo ci) {
        this.together_syncNewFilm();
    }

    @Unique
    private void together_syncNewFilm() {
        if (!TogetherClientNetwork.isConnected()) {
            return;
        }
        if (this.panel == null || this.panel.getData() == null) {
            return;
        }
        ValueGroup valueGroup = this.panel.getData();
        if (valueGroup instanceof Film) {
            Film film = (Film)valueGroup;
            TogetherClientNetwork.sendFilmSaveSync(film.getId(), film);
        }
        TogetherClientNetwork.sendFilmListChanged();
    }

    @Inject(method={"renameData"}, at={@At(value="HEAD")}, remap=false)
    private void onRenameDataHead(String name, CallbackInfo ci) {
        this.together$renameFrom = this.panel != null && this.panel.getData() != null ? this.panel.getData().getId() : null;
    }

    @Inject(method={"renameData"}, at={@At(value="TAIL")}, remap=false)
    private void onRenameDataTail(String name, CallbackInfo ci) {
        if (this.together$renameFrom == null || name == null || this.panel == null || this.panel.getData() == null) {
            return;
        }
        /* BBS refuses empty/duplicate names; only mirror a rename that actually landed. */
        if (name.equals(this.panel.getData().getId())) {
            TogetherClientNetwork.sendFilmRenamed(this.together$renameFrom, name);
        }
    }

    @Inject(method={"renameFolder"}, at={@At(value="TAIL")}, remap=false)
    private void onRenameFolder(String name, CallbackInfo ci) {
        TogetherClientNetwork.sendFilmListChanged();
    }

    @Inject(method={"removeData"}, at={@At(value="HEAD")}, remap=false)
    private void onRemoveDataHead(CallbackInfo ci) {
        this.together$deleteId = this.panel != null && this.panel.getData() != null ? this.panel.getData().getId() : null;
    }

    @Inject(method={"removeData"}, at={@At(value="TAIL")}, remap=false)
    private void onRemoveDataTail(CallbackInfo ci) {
        if (this.together$deleteId != null && this.panel != null && this.panel.getData() == null) {
            TogetherClientNetwork.sendFilmDeleted(this.together$deleteId);
        }
    }

    @Inject(method={"removeFolder"}, at={@At(value="TAIL")}, remap=false)
    private void onRemoveFolder(CallbackInfo ci) {
        TogetherClientNetwork.sendFilmListChanged();
    }

    @Inject(method = "<init>", at = @At("TAIL"), remap = false)
    private void together$configureFilmMenu(IKey title, UIDataDashboardPanel<?> panel, Consumer<String> callback, CallbackInfo ci) {
        if (panel.getType() != ContentType.FILMS) {
            return;
        }

        UIDataPathList namesList = ((UICRUDOverlayPanel) (Object) this).namesList;

        if (namesList instanceof IFilmListMarker marker) {
            marker.bbs$setFilmList(true);
        }

        this.copyPasteController.canPaste(() -> BbsOpClientState.canEditDomain(BbsOpDomain.FILM));
        namesList.context((menu) -> {
            if (!BbsOpClientState.canManage()) {
                return;
            }

            DataPath path = namesList.getCurrentFirst();

            if (path == null || path.folder || "..".equals(path.getLast())) {
                return;
            }

            String filmId = path.toString();

            /* Resolved while the menu is built, with the list still in the tree: asking it
             * again on click returns null once an asset reload has rebuilt the list. */
            UIContext context = namesList.getContext();

            if (context == null) {
                return;
            }

            menu.icons.add(new MenuIcon(Icons.LOCKED, AssetLockUi.lockActionLabel(AssetLockType.FILM), MenuVerb.Slot.CLIPBOARD, () -> {
                AssetLockUi.openMenu(context, AssetLockType.FILM, filmId);
            }));
        });
    }
}
