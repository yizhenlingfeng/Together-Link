package mchorse.bbs_together.values;

import mchorse.bbs_mod.settings.values.numeric.ValueBoolean;

public final class ValueConsent extends ValueBoolean {
    private final boolean required;

    public ValueConsent(String id, boolean required) {
        super(id, false);
        this.required = required;
    }

    public boolean isSatisfied() {
        return !this.required || this.get();
    }
}
