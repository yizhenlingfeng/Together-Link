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
import mchorse.bbs_mod.utils.repos.IRepository;
import mchorse.bbs_mod.utils.repos.FilmRepository;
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
import org.spongepowered.asm.mixin.injection.Redirect;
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
    private boolean together$editingFilm() {
        return this.panel != null && this.panel.getType() == ContentType.FILMS && TogetherClientConsent.session() != null;
    }

    @Inject(
        method = "addNewData(Lmchorse/bbs_mod/ui/framework/UIContext;Ljava/lang/String;Lmchorse/bbs_mod/data/types/MapType;)V",
        at = @At("HEAD"), cancellable = true, remap = false
    )
    private void together$createFilm(UIContext context, String id, MapType data, CallbackInfo ci) {
        if (!this.together$editingFilm()) return;
        ci.cancel();
        this.together$requestCreate(context, id, data);
    }

    @Inject(method = "dupeData", at = @At("HEAD"), cancellable = true, remap = false)
    private void together$duplicateFilm(String name, CallbackInfo ci) {
        if (!this.together$editingFilm() || !(this.panel.getData() instanceof Film source)) return;
        ci.cancel();
        this.together$requestCreate(this.panel.getContext(), name, source.toData().asMap());
    }

    @Unique
    private void together$requestCreate(UIContext context, String id, MapType data) {
        TogetherClientConsent.Session session = TogetherClientConsent.session();
        if (session == null || context == null) return;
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

        if (data == null && this.panel instanceof mchorse.bbs_mod.ui.film.UIFilmPanel editor) {
            Film fresh = new FilmRepository().create(id, null);
            editor.fillDefaultData(fresh);
            data = fresh.toData().asMap();
        }
        if (data == null) return;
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

    /* Route the integrated host through the same checked folder operations as remote editors. */
    @Redirect(method = {"addNewFolder", "removeFolder"},
        at = @At(value = "INVOKE", target = "Lmchorse/bbs_mod/ui/ContentType;getRepository()Lmchorse/bbs_mod/utils/repos/IRepository;"),
        remap = false)
    private IRepository<?> together$folderRepository(ContentType type) {
        return this.together$editingFilm() ? new FilmRepository() : type.getRepository();
    }

    @Inject(method = "renameFolder", at = @At("HEAD"), cancellable = true, remap = false)
    private void together$renameFolder(String name, CallbackInfo ci) {
        if (!this.together$editingFilm()) return;
        ci.cancel();
        TogetherClientConsent.Session session = TogetherClientConsent.session();
        DataPath selected = ((UICRUDOverlayPanel) (Object) this).namesList.getCurrentFirst();
        if (session == null || selected == null || !selected.folder || name.isBlank()) return;
        String from = selected.toString();
        String prefix = from.endsWith("/") ? from : from + "/";
        String destination = name.endsWith("/") ? name : name + "/";
        new FilmRepository().renameFolder(from, name, success -> {
            if (!session.active()) return;
            if (success) {
                ValueGroup current = this.panel.getData();
                if (current != null && current.getId().startsWith(prefix)) {
                    current.setId(destination + current.getId().substring(prefix.length()));
                }
                this.panel.onDataFolderRenamed(from, name);
            }
            this.panel.requestNames();
        });
    }

    @Inject(method = "renameData", at = @At("HEAD"), cancellable = true, remap = false)
    private void together$renameFilm(String name, CallbackInfo ci) {
        if (!this.together$editingFilm() || this.panel.getData() == null || name.isBlank()) return;
        ci.cancel();
        UIDataPathList names = ((UICRUDOverlayPanel) (Object) this).namesList;
        if (names.hasInHierarchy(name)) return;
        String id = this.panel.getData().getId();
        MapType request = new MapType();
        request.putString("from", id);
        request.putString("to", name);
        this.together$changeFilm(RepositoryOperation.RENAME, request, id, name);
    }

    @Inject(method = "removeData", at = @At("HEAD"), cancellable = true, remap = false)
    private void together$deleteFilm(CallbackInfo ci) {
        if (!this.together$editingFilm() || this.panel.getData() == null) return;
        ci.cancel();
        String id = this.panel.getData().getId();
        MapType request = new MapType();
        request.putString("id", id);
        this.together$changeFilm(RepositoryOperation.DELETE, request, id, null);
    }

    @Unique
    private void together$changeFilm(RepositoryOperation op, MapType request, String id, String name) {
        TogetherClientConsent.Session session = TogetherClientConsent.session();
        if (session == null) return;
        ClientNetwork.sendManagerData(op, request, result -> {
            if (!session.active()) return;
            if (result.isNumeric() && result.asNumeric().boolValue()) {
                if (op == RepositoryOperation.DELETE) {
                    this.panel.onDataRemoved(id);
                } else {
                    if (this.panel.getData() != null && id.equals(this.panel.getData().getId())) {
                        this.panel.getData().setId(name);
                    }
                    TogetherClientNetwork.renameFilmState(id, name);
                    this.panel.onDataRenamed(id, name);
                }
            }
            this.panel.requestNames();
        });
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
