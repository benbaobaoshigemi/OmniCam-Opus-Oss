package local.jiege.hook.mastercolor;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import local.jiege.settings.LogStyle;
import local.jiege.settings.MasterAlign;
import local.jiege.settings.MasterStyle;
import local.jiege.settings.MasterStyles;
import local.jiege.settings.ModuleSettings;
import local.jiege.settings.NikonStyle;

/** Pure settings-to-colour selection, shared by capture, preview and filter thumbnails. */
final class MasterPreviewSelection {
    /** Whether two settings maps name the same LUT table selection: equal in everything except exposure and the optical vignette. */
    static boolean sameSelection(Map<String, Float> a, Map<String, Float> b) {
        if (a.size() != b.size()) return false;
        for (Map.Entry<String, Float> entry : a.entrySet()) {
            String key = entry.getKey();
            if ("exposure".equals(key) || "vignette".equals(key) || "vig_k".equals(key) || "vig_f".equals(key)) continue;
            if (!entry.getValue().equals(b.get(key))) return false;
        }
        return true;
    }

    static boolean sameExposure(Map<String, Float> a, Map<String, Float> b) {
        Float ea = a.get("exposure");
        Float eb = b.get("exposure");
        return ea == null ? eb == null : ea.equals(eb);
    }

    final MasterStyle style;
    final String id;
    final int tone, colour;
    final boolean blend;
    final Map<String, Float> params;

    private MasterPreviewSelection(MasterStyle style, String id, int tone, int colour, boolean blend, Map<String, Float> params) {
        this.style = style;
        this.id = id;
        this.tone = tone;
        this.colour = colour;
        this.blend = blend;
        this.params = Collections.unmodifiableMap(new TreeMap<>(params));
    }

    boolean sameStyle(MasterPreviewSelection other) {
        return other != null && id.equals(other.id) && tone == other.tone && colour == other.colour;
    }

    static MasterPreviewSelection render(MasterPresetSettings selections) {
        boolean blend = selections.get(ModuleSettings.MASTER_LOOK_MODE) == MasterStyles.MODE_BLEND;
        MasterStyle style = MasterStyles.byStoredId(selections.get(ModuleSettings.MASTER_LOOK));
        if (blend && !style.blendable()) style = MasterStyles.DEFAULT;
        String id = style.lookId(selections);
        int tone = blend ? clampPercent(selections.get(ModuleSettings.MASTER_BLEND_TONE)) : 100;
        int colour = blend ? clampPercent(selections.get(ModuleSettings.MASTER_BLEND_COLOUR)) : 100;
        if (tone == 0 && colour == 0) id = "oppo";
        int exposureMode = selections.get(MasterAlign.exposureModeKey(style.index));
        int offsetCentiEv = selections.get(MasterAlign.exposureKey(style.index));
        int alignMode = selections.get(MasterAlign.alignKey(style.index));
        float ev = style.blendable() ? MasterAlign.evFor(id, exposureMode, offsetCentiEv, alignMode) : 0f;
        TreeMap<String, Float> params = new TreeMap<>();
        params.put("exposure", ev);
        if (style.blendable()) {
            int wbTemp = Math.max(-800, Math.min(800, selections.get(MasterAlign.wbTempKey(style.index))));
            int wbTint = Math.max(-50, Math.min(50, selections.get(MasterAlign.wbTintKey(style.index))));
            if (wbTemp != 0) params.put("wb_temp", (float) wbTemp);
            if (wbTint != 0) params.put("wb_tint", (float) wbTint);
        }
        addParams(params, style.params(selections), selections);
        params.putAll(style.settings(selections));
        int vigMode = selections.get(ModuleSettings.MASTER_FILM_VIGNETTE);
        boolean vigOn;
        int vigCompInt;
        if (vigMode == ModuleSettings.VIGNETTE_FOLLOW_ENGINE) {
            vigOn = selections.get(ModuleSettings.vignetteKey(style.index)) > 0;
            vigCompInt = vigOn ? selections.get(ModuleSettings.vignetteCompKey(style.index)) : 0;
        } else {
            vigOn = vigMode == ModuleSettings.VIGNETTE_ON;
            vigCompInt = vigOn ? selections.get(ModuleSettings.MASTER_VIGNETTE_LUMA_COMP) : 0;
        }
        params.put("vignette", vigOn ? 1f : 0f);
        float vigComp = (vigOn && style.index != 0 && !"oppo".equals(id))
            ? Math.max(0f, Math.min(1f, vigCompInt / 100f))
            : 0f;
        params.put("vig_comp", vigComp);
        float[] model = ModuleSettings.vignetteModel(selections.get(ModuleSettings.MASTER_VIGNETTE_STYLE),
            selections.get(ModuleSettings.MASTER_VIGNETTE_STRENGTH), selections.get(ModuleSettings.MASTER_VIGNETTE_SHAPE));
        params.put("vig_k", model[0]);
        params.put("vig_f", model[1]);
        return new MasterPreviewSelection(style, id, tone, colour, blend, params);
    }

    static MasterPreviewSelection baseRender(MasterPresetSettings values, boolean split) {
        MasterPreviewSelection r = render(values);
        if (!split) return r;
        String base;
        if (LogStyle.isLog(r.style.index)) {
            base = "log_" + LogStyle.baseFor(r.style.index, values);
        } else {
            MasterStyle.Choice choice = r.style.choices()[0];
            base = r.style.lookId(key -> key.equals(choice.key) ? 0 : values.get(key));
        }
        Map<String, Float> params = new TreeMap<>(r.params);
        params.remove("user_lut");
        params.remove("nikon_pc");
        params.remove("native");
        // Z8 recipes share one sensor exposure, applied before the raw range is clipped.
        if (r.style.index != NikonStyle.INDEX && values.get(MasterAlign.exposureModeKey(r.style.index)) == MasterAlign.MODE_ALIGN)
            params.put("exposure", 0f);
        params.put("filter_base", 1f);
        return new MasterPreviewSelection(r.style, base, 100, 100, false, params);
    }

    /** The settings of `parameters` in the style's units (setting / scale), clamped to the range the UI offers. */
    private static void addParams(Map<String, Float> params, MasterStyle.Param[] parameters, MasterStyle.IntLookup selections) {
        for (MasterStyle.Param p : parameters)
            params.put(p.id, Math.max(p.min, Math.min(p.max, selections.get(p.key))) / (float) p.scale);
    }

    private static int clampPercent(int percent) {
        return Math.max(0, Math.min(100, percent));
    }

}
