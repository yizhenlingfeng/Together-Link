package mchorse.bbs_together.duck;

import mchorse.bbs_mod.data.types.BaseType;

import java.util.Map;

/**
 * BBS keeps the namespaced unknown keys of a {@code ValueGroup} in a private map.
 * That map is the only way to hang data on a clip: the clip's own fields are
 * fixed, and BBS only round-trips foreign keys that contain a namespace.
 *
 * <p>Implemented by the mixin in the {@code mixin} package, but declared here so that
 * {@code locks}, {@code network} and {@code sync} cast to an interface of their own package
 * instead of reaching back into the mixin package.</p>
 */
public interface ValueGroupForeign
{
    Map<String, BaseType> bbs_together$getForeign();

    void bbs_together$setForeign(Map<String, BaseType> foreign);
}
