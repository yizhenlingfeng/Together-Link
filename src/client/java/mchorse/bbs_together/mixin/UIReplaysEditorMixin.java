package mchorse.bbs_together.mixin;

import java.util.ArrayList;
import java.util.List;
import mchorse.bbs_mod.film.Film;
import mchorse.bbs_mod.film.replays.Replay;
import mchorse.bbs_mod.ui.film.replays.UIReplaysEditor;
import mchorse.bbs_mod.ui.framework.elements.input.keyframes.UIKeyframeSheet;
import mchorse.bbs_together.RemoteSyncApplyDepth;
import mchorse.bbs_together.ReplayIndexes;
import mchorse.bbs_together.ITogetherReplaysEditor;
import mchorse.bbs_together.network.TogetherClientNetwork;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Environment(value=EnvType.CLIENT)
@Mixin(value={UIReplaysEditor.class}, remap=false)
public class UIReplaysEditorMixin
implements ITogetherReplaysEditor {
    @Shadow(remap=false)
    public Film film;
    @Unique
    private final List<String> together_allSheetIds = new ArrayList<>();

    @Override
    public List<String> together_getAllSheetIds() {
        return this.together_allSheetIds;
    }

    // Capture all rows before the first filter so clients can select different categories.
    @ModifyVariable(method={"updateChannelsList"}, at=@At(value="INVOKE", target="Ljava/util/List;removeIf(Ljava/util/function/Predicate;)Z", ordinal=0, remap=false), ordinal=1, remap=false)
    private List<UIKeyframeSheet> captureAllSheets(List<UIKeyframeSheet> list) {
        this.together_allSheetIds.clear();
        for (UIKeyframeSheet sheet : list) {
            this.together_allSheetIds.add(ITogetherReplaysEditor.sheetKey(sheet));
        }
        return list;
    }

    @Inject(method={"setReplay(Lmchorse/bbs_mod/film/replays/Replay;ZLmchorse/bbs_mod/ui/film/replays/UIReplaysEditor$OrbitReaction;)V"}, at={@At(value="TAIL")}, remap=false)
    private void onSetReplay(Replay replay, boolean bl, UIReplaysEditor.OrbitReaction orbitReaction, CallbackInfo callbackInfo) {
        if (!TogetherClientNetwork.isConnected() || this.film == null || RemoteSyncApplyDepth.isApplyingRemoteSync()) {
            return;
        }
        int n = ReplayIndexes.identityReplayIndex(this.film.replays.getList(), replay);
        TogetherClientNetwork.sendReplaySelection(this.film.getId(), n);
    }
}

