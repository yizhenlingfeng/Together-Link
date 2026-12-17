package mchorse.bbs_together.values;

import mchorse.bbs_mod.settings.values.numeric.ValueBoolean;

/** A sync preference shared by the settings and utilities panels. */
public final class ValueAssetSync extends ValueBoolean {
    public ValueAssetSync(String id, boolean defaultValue) {
        super(id, defaultValue);
    }
}
