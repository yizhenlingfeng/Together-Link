package mchorse.bbs_together;

import java.util.List;
import mchorse.bbs_mod.ui.framework.elements.input.keyframes.UIKeyframeSheet;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

@Environment(value=EnvType.CLIENT)
public interface ITogetherReplaysEditor {
    List<String> together_getAllSheetIds();

    static String sheetKey(UIKeyframeSheet sheet) {
        if (sheet == null) return "";
        String title;
        try {
            title = sheet.title == null ? "" : sheet.title.get();
        } catch (Exception unavailable) {
            title = "";
        }
        return sheet.id + "\u0002" + title + "\u0002" + sheet.isBoneTrack;
    }
}

