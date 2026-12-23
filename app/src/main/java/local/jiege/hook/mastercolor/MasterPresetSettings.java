package local.jiege.hook.mastercolor;

import java.io.ByteArrayOutputStream;
import java.util.Map;
import java.nio.ByteBuffer;
import java.util.LinkedHashMap;

import local.jiege.settings.MasterStyle;
import local.jiege.settings.ModuleSettings;

/** One preferences read supplies both the renderer and the full, unscaled settings in the photo. */
final class MasterPresetSettings implements MasterStyle.IntLookup {
    private final Map<String, ?> values;

    MasterPresetSettings(Map<String, ?> values) {
        this.values = values;
    }

    @Override public int get(String key) {
        Object value = values.get(key);
        return value == null ? ModuleSettings.defaultInt(key) : (Integer) value;
    }

    // The first byte identifies the engine. Store raw UI values in declaration order,
    // including defaults and controls that are currently hidden within this engine.
    byte[] encode(MasterStyle style) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int i = style.index;
        out.write(i);
        fields(i, this, keys -> put(out, keys));
        return out.toByteArray();
    }

    private interface Fields {
        void accept(String... keys);
    }

    /**
     * The version 2 positional layout is frozen. It is not the settings screen's display order.
     * Snapshot recovered from the last published 3.8.1 APK's matching Java classes.
     */
    private static void fields(int id, MasterStyle.IntLookup lookup, Fields keys) {
        keys.accept("master_look_mode", "master_blend_tone", "master_blend_colour", "master_look_vignette", "master_vignette_luma_comp", "master_vignette_style", "master_vignette_strength", "master_vignette_shape");
        keys.accept("master_exposure_mode_" + id, "master_look_exposure_" + id, "master_align_" + id, "master_wb_temp_" + id, "master_wb_tint_" + id, "master_look_vignette_" + id, "master_vignette_luma_comp_" + id);
        switch (id) {
            case 0 -> keys.accept("master_look_oppo");
            case 10 -> keys.accept("master_look_basic", "master_basic_gamma");
            case 1 -> keys.accept("master_hncs_look", "master_hncs_grain_preset", "master_hncs_grain_type", "master_hncs_grain_amount", "master_hncs_grain_size", "master_hncs_grain_roughness", "master_hncs_grain_color");
            case 2 -> keys.accept("master_look_lumix");
            case 3 -> keys.accept("master_look_film", "master_look_push", "master_look_finish", "master_look_filter", "master_look_style", "master_look_grade", "master_look_light", "master_look_flash", "master_look_grain", "master_look_halation", "master_look_frame", "master_look_boost", "master_film_age", "master_film_preflash", "master_film_bleach", "master_film_dir", "master_film_head_y", "master_film_head_m", "master_film_light_r", "master_film_light_g", "master_film_light_b", "master_film_shadow", "master_film_highlight");
            case 4 -> keys.accept("master_look_canon");
            case 7 -> keys.accept("master_look_darktable", "master_sigmoid_contrast", "master_sigmoid_hue", "master_filmic_black", "master_filmic_white", "master_agx_black", "master_agx_white", "master_agx_toe", "master_agx_shoulder");
            case 8 -> keys.accept("master_m9_wb", "master_m9_colour", "master_m9_wb_preset", "master_m9_enhance", "master_m9_contrast", "master_m9_saturation", "master_m9_wb_kelvin");
            case 17 -> keys.accept("master_look_leica_m240", "master_m240_wb", "master_m240_wb_preset", "master_m240_enhance", "master_m240_contrast", "master_m240_saturation", "master_m240_wb_kelvin");
            case 18 -> keys.accept("master_look_leica_m10r", "master_m10r_wb", "master_m10r_wb_preset", "master_m10r_contrast", "master_m10r_saturation", "master_m10r_wb_kelvin");
            case 11 -> keys.accept("master_look_x100vi", "master_x100vi_grain_strength", "master_x100vi_grain_size", "master_x100vi_highlight", "master_x100vi_shadow", "master_x100vi_wb_r", "master_x100vi_wb_b", "master_x100vi_color", "master_x100vi_color_chrome", "master_x100vi_color_chrome_blue", "master_x100vi_dr");
            case 13 -> keys.accept("master_look_adobe_sigma");
            case 14 -> keys.accept("master_look_adobe_om");
            case 15 -> keys.accept("master_look_adobe_sony");
            case 20 -> keys.accept("master_leica_level", "master_log_pick_llog");
            case 21 -> keys.accept("master_nikon_pc");
            case 19 -> {
                keys.accept("master_log_family", "master_log_level");
                int family = lookup.get("master_log_family");
                if (family == 0) keys.accept("master_log_arri");
                if (family == 1) keys.accept("master_log_apple");
                String pick = switch (family) {
                    case 1 -> lookup.get("master_log_apple") == 1 ? "applelog2" : "applelog";
                    case 2 -> "dlog";
                    case 3 -> "llog";
                    default -> lookup.get("master_log_arri") == 1 ? "arri_c4" : "arri_c3";
                };
                keys.accept("master_log_pick_" + pick);
            }
            default -> throw new IllegalArgumentException("Unknown version 2 photo preset style: " + id);
        }
    }

    static Map<String, Integer> decode(ByteBuffer raw) {
        int index = raw.get() & 255;
        Map<String, Integer> values = new LinkedHashMap<>();
        values.put(ModuleSettings.MASTER_LOOK, index);
        fields(index, key -> values.getOrDefault(key, 0), keys -> {
            for (String key : keys) {
                int bits = 0;
                for (int shift = 0; ; shift += 7) {
                    int b = raw.get() & 255;
                    if (shift == 28 && b > 15) throw new IllegalArgumentException("Invalid setting");
                    bits |= (b & 127) << shift;
                    if (b < 128) break;
                }
                values.put(key, (bits >>> 1) ^ -(bits & 1));
            }
        });
        return values;
    }

    private void put(ByteArrayOutputStream out, String... keys) {
        for (String key : keys) {
            int value = get(key);
            writeVarint(out, Integer.toUnsignedLong((value << 1) ^ (value >> 31)));
        }
    }

    private static void writeVarint(ByteArrayOutputStream out, long value) {
        while (value >= 128) {
            out.write((int) (value & 127) | 128);
            value >>>= 7;
        }
        out.write((int) value);
    }
}
