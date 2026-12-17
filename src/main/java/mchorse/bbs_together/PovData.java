package mchorse.bbs_together;

import java.util.Set;
import java.util.regex.Pattern;
import mchorse.bbs_mod.data.types.BaseType;
import mchorse.bbs_mod.data.types.MapType;
import mchorse.bbs_mod.film.replays.Replay;
import mchorse.bbs_mod.film.replays.ReplayKeyframes;
import mchorse.bbs_mod.settings.values.base.BaseValue;
import mchorse.bbs_mod.settings.values.core.ValueGroup;

/** Fields defined by BBS-POV 1.1.1. Keep their serialized form where the client-only
 * factories are unavailable. Real addon values always have priority. */
public final class PovData extends BaseValue {
    private static final Set<String> SETTINGS = Set.of(
        "bbs_pov_enabled", "bbs_pov_camera_shake", "bbs_pov_hardcore_look",
        "bbs_pov_real_view", "bbs_pov_real_view_x", "bbs_pov_real_view_z"
    );
    private static final Pattern SLOT = Pattern.compile("hotbar_inv_(?:[0-9]|1[0-9]|2[0-6])");
    private static final Set<String> TRACKS = Set.of(
        "hotbar_absorption", "hotbar_absorption_container", "hotbar_absorption_flash", "hotbar_air",
        "hotbar_armor", "hotbar_attack_cooldown", "hotbar_crosshair", "hotbar_crosshair_layout",
        "hotbar_cursor_item", "hotbar_cursor_layout", "hotbar_cursor_visible", "hotbar_exp_layout",
        "hotbar_exp_visible", "hotbar_experience", "hotbar_experience_level", "hotbar_food_layout",
        "hotbar_food_visible", "hotbar_hardcore", "hotbar_health", "hotbar_health_container",
        "hotbar_heart_flash", "hotbar_heart_type", "hotbar_hearts_layout", "hotbar_hearts_visible",
        "hotbar_hunger", "hotbar_hunger_container", "hotbar_hunger_effect", "hotbar_inventory_slots",
        "hotbar_layout", "hotbar_mount_health", "hotbar_mount_health_container", "hotbar_perspective",
        "hotbar_previous_health", "hotbar_regeneration", "hotbar_slots", "hotbar_slots_layout",
        "hotbar_slots_visible", "hotbar_status_bars_visible", "hotbar_visible", "hotbar_zoom",
        "pov_actions", "pov_base_form", "pov_bodypart_tracks", "pov_disabled_tracks",
        "pov_hand_active_hand", "pov_hand_active_item", "pov_hand_bob_phase", "pov_hand_bob_strength",
        "pov_hand_camera_offset", "pov_hand_color", "pov_hand_color_overlay", "pov_hand_item_pose",
        "pov_hand_left_hand_visible", "pov_hand_left_item_transform", "pov_hand_left_pose",
        "pov_hand_left_swing_progress", "pov_hand_left_transform", "pov_hand_main_arm",
        "pov_hand_main_equip", "pov_hand_model", "pov_hand_off_equip", "pov_hand_pose",
        "pov_hand_pose_tracks", "pov_hand_render_pitch", "pov_hand_render_yaw",
        "pov_hand_rendered_main_hand", "pov_hand_rendered_off_hand", "pov_hand_replay_interaction",
        "pov_hand_right_hand_visible", "pov_hand_right_item_transform", "pov_hand_right_pose",
        "pov_hand_right_swing_progress", "pov_hand_right_transform", "pov_hand_show_use_particles",
        "pov_hand_texture", "pov_hand_use_time", "pov_hand_visible", "pov_hand_world_interaction"
    );

    // Protocol 11 maps the same channel to the same row regardless of filters and language.
    private static final java.util.List<String> TIMELINE = timelineTracks();

    private static java.util.List<String> timelineTracks() {
        var ids = new java.util.TreeSet<>(TRACKS);
        for (int i = 0; i < 27; i++) ids.add("hotbar_inv_" + i);
        // The HUD and hand editors also show these native BBS channels.
        for (int i = 0; i < 9; i++) ids.add("item_slot_" + i);
        ids.add("selected_slot");
        ids.add("item_off_hand");
        ids.add("pose_overlay");
        return java.util.List.copyOf(ids);
    }

    public static int trackIndex(String id) {
        if (id == null) return -1;
        int index = java.util.Collections.binarySearch(TIMELINE, id);
        return index < 0 ? -1 : index;
    }

    private final ValueGroup owner;
    private BaseType data;

    private PovData(ValueGroup owner, String key) {
        super(key);
        this.owner = owner;
        invisible();
    }

    public static boolean containsPov(MapType film) {
        for (BaseType entry : film.getList("camera")) {
            if (entry.isMap() && "bbs_pov:pov".equals(entry.asMap().getString("type"))) return true;
        }
        for (BaseType entry : film.getList("replays")) {
            if (!entry.isMap()) continue;
            MapType actor = entry.asMap();
            if (actor.keys().stream().anyMatch(PovData::setting)
                || actor.getMap("keyframes").keys().stream().anyMatch(PovData::track)) return true;
        }
        return false;
    }

    public static boolean setting(String key) {
        return SETTINGS.contains(key);
    }

    public static boolean track(String key) {
        return TRACKS.contains(key) || SLOT.matcher(key).matches();
    }

    public static BaseValue resolve(ValueGroup owner, String key) {
        BaseValue value = owner.get(key);
        if (value == null && (owner instanceof Replay && setting(key)
            || owner instanceof ReplayKeyframes && track(key))) {
            return new PovData(owner, key);
        }
        return value;
    }

    public static void registerMissing(ValueGroup owner, MapType input) {
        if (!(owner instanceof Replay || owner instanceof ReplayKeyframes)) return;
        for (String key : input.keys()) {
            if (owner.get(key) == null && resolve(owner, key) instanceof PovData field) {
                owner.add(field);
            }
        }
    }

    @Override
    public BaseType toData() {
        return data == null ? null : data.copy();
    }

    @Override
    public void fromData(BaseType value) {
        data = value.copy();
        if (owner.get(id) == null) owner.add(this);
    }
}
