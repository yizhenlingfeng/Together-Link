package mchorse.bbs_together.mixin;

import java.lang.reflect.Field;
import java.util.Set;
import mchorse.bbs_mod.settings.values.base.BaseValue;
import mchorse.bbs_mod.ui.film.UIClipsPanel;
import mchorse.bbs_mod.ui.film.UIFilmPanel;
import mchorse.bbs_mod.ui.film.utils.UIFilmUndoHandler;
import mchorse.bbs_mod.ui.forms.editors.UIFormUndoHandler;
import mchorse.bbs_together.RemoteSyncApplyDepth;
import mchorse.bbs_together.network.TogetherClientNetwork;
import mchorse.bbs_together.network.TogetherEditSyncQueue;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Environment(value=EnvType.CLIENT)
@Mixin(value={UIFilmUndoHandler.class}, remap=false)
public class UIFilmUndoHandlerMixin {
    private static final Logger LOGGER = LoggerFactory.getLogger("bbs_together/mixin/UIFilmUndoHandlerMixin");
    @Shadow
    private Set<BaseValue> syncData;
    @Unique
    private static Field together_uiElementField;

    @Inject(method={"handleValue"}, at={@At(value="HEAD")}, cancellable=true, remap=false)
    private void cancelRemoteHandleValue(BaseValue baseValue, CallbackInfo callbackInfo) {
        if (RemoteSyncApplyDepth.isApplyingRemoteSync()) {
            callbackInfo.cancel();
        }
    }

    @Inject(method={"handleValue"}, at={@At(value="TAIL")}, remap=false)
    private void onHandleValue(BaseValue baseValue, CallbackInfo callbackInfo) {
        if (!TogetherClientNetwork.isConnected() || RemoteSyncApplyDepth.isApplyingRemoteSync()) {
            return;
        }
        UIFilmPanel uIFilmPanel = this.together_getFilmPanel();
        if (uIFilmPanel == null || uIFilmPanel.getData() == null) {
            return;
        }
        TogetherEditSyncQueue.add(baseValue);
    }

    @Inject(method={"handleTimers"}, at={@At(value="HEAD")}, cancellable=true, remap=false)
    private void cancelRemoteHandleTimers(CallbackInfo callbackInfo) {
        if (RemoteSyncApplyDepth.isApplyingRemoteSync()) {
            TogetherEditSyncQueue.clear();
            if (this.syncData != null) {
                this.syncData.clear();
            }
            callbackInfo.cancel();
        }
    }

    @Inject(method={"handleTimers"}, at={@At(value="TAIL")}, remap=false)
    private void onHandleTimers(CallbackInfo callbackInfo) {
        if (!TogetherClientNetwork.isConnected()) {
            return;
        }
        if (RemoteSyncApplyDepth.isApplyingRemoteSync()) {
            return;
        }
        TogetherEditSyncQueue.flushNow(this.together_getFilmPanel());
    }

    @Unique
    private UIFilmPanel together_getFilmPanel() {
        try {
            Field field = UIFilmUndoHandlerMixin.together_getUiElementField();
            if (field == null) {
                return null;
            }
            Object object = field.get(this);
            if (object instanceof UIFilmPanel) {
                UIFilmPanel uIFilmPanel = (UIFilmPanel)object;
                return uIFilmPanel;
            }
            if (object instanceof UIClipsPanel) {
                UIClipsPanel uIClipsPanel = (UIClipsPanel)object;
                return uIClipsPanel.filmPanel;
            }
            return null;
        }
        catch (IllegalAccessException illegalAccessException) {
            return null;
        }
    }

    @Unique
    private static Field together_getUiElementField() {
        if (together_uiElementField != null) {
            return together_uiElementField;
        }
        try {
            Field field = UIFormUndoHandler.class.getDeclaredField("uiElement");
            field.setAccessible(true);
            together_uiElementField = field;
            return field;
        }
        catch (NoSuchFieldException noSuchFieldException) {
            LOGGER.warn("[BBS Together] UIFilmUndoHandlerMixin: could not find UIFormUndoHandler#uiElement via reflection: " + noSuchFieldException.getMessage());
            return null;
        }
    }
}

