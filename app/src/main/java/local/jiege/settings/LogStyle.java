package local.jiege.settings;

import java.util.HashMap;
import java.util.Map;

/**
 * LOG (native style "log", cpp/style_log.cpp): the scene in a camera maker's log, then that maker's LUTs. A family
 * (ARRI / Apple / DJI / Leica) and its log (LogC3 / LogC4, Apple Log / Apple Log 2, D-Log, L-Log) name a base; per
 * base one pick: 0 the base's own display transform, k > 0 the k-th look the engine ships (ARRI Look Library; the Leica
 * Looks, whose base is Leica Pure), -n the user's imported LUT n (LogLutStore).
 */
public final class LogStyle extends MasterStyle {
    public static final int INDEX = MasterStyles.STYLE_LOG;
    public static final int LEICA = MasterStyles.STYLE_LEICA_LOOKS;
    public static final String LEICA_LEVEL = "master_leica_level";

    public static boolean isLog(int index) { return index == INDEX || index == LEICA; }
    public static String baseFor(int index, IntLookup s) { return index == LEICA ? "llog" : base(s); }
    public static String levelKey(int index) { return index == LEICA ? LEICA_LEVEL : LEVEL; }
    public static final String FAMILY = "master_log_family";
    public static final String ARRI_LOG = "master_log_arri";
    public static final String APPLE_LOG = "master_log_apple";
    /** 0 适配 (default): 18 % grey at sRGB 118 like the other styles; 1 原生: the maker's LUT as published. */
    public static final String LEVEL = "master_log_level";

    /** Bases, as the look files name them (looks/log_<base>.bin). */
    public static final String[] BASES = {"arri_c3", "arri_c4", "applelog", "applelog2", "dlog", "llog"};
    /** The ARRI Look Library looks shipped per ARRI base (HONOR's built-in set). */
    public static final String[] ARRI_LOOK_CODES = {"1111", "2130", "3110", "3220", "3221", "3411", "5121", "5210", "6311"};
    static final String[] ARRI_LOOK_LABELS = {
        "黑白", "Beauty", "Film A", "Analog", "Analog 强", "青橙", "City", "Vibrant", "Pastel",
    };
    /** The Leica Looks of the llog base after Pure (the base itself): append new entries to preserve saved indices. */
    public static final String[] LEICA_LOOK_CODES = {
        "contemporary", "classic", "eternal", "blue", "teal", "brass", "chrome", "bleach", "sepia", "selenium",
        "silver", "cine", "formulaone", "gregwilliams", "stevemccurry",
        "mono_blue", "mono_gregwilliams", "mono_selenium", "mono_sepia", "spectra",
    };
    static final String[] LEICA_LOOK_LABELS = {
        "Contemporary", "Classic", "Eternal", "Blue", "Teal", "Brass", "Chrome", "Bleach", "Sepia", "Selenium",
        "Silver", "Cine", "Formula One", "Greg Williams", "Steve McCurry",
        "Mono Blue", "Mono Greg Williams", "Mono Selenium", "Mono Sepia", "Spectra",
    };

    public static final String[] FAMILY_LABELS = {"ARRI LOG", "Apple LOG", "D LOG"};
    public static final String[] ARRI_LABELS = {"LogC3", "LogC4"};
    public static final String[] APPLE_LABELS = {"Apple Log", "Apple Log 2"};

    static final Choice FAMILY_CHOICE = new Choice("品牌", FAMILY, new String[] {"arri", "apple", "dji"},
        FAMILY_LABELS, null, ALWAYS);
    static final Choice ARRI_CHOICE = new Choice("ARRI 曲线", ARRI_LOG, new String[] {"c3", "c4"},
        ARRI_LABELS, null, ALWAYS);
    static final Choice APPLE_CHOICE = new Choice("Apple 曲线", APPLE_LOG, new String[] {"log", "log2"},
        APPLE_LABELS, null, ALWAYS);
    public static final String[] LEVEL_LABELS = {"适配", "原生"};
    public static final String LEVEL_SUMMARY = "适配：中灰按手机屏对齐，比厂商 LUT 约亮 0.7 档；原生：厂商 LUT 原样";
    static final Choice LEVEL_CHOICE = new Choice("亮度", LEVEL, new String[] {"fit", "native"},
        LEVEL_LABELS, null, ALWAYS);
    private static final Choice[] PICKS = new Choice[BASES.length];

    static {
        for (int i = 0; i < BASES.length; i++) {
            String[] codes = BASES[i].startsWith("arri") ? ARRI_LOOK_CODES : BASES[i].equals("llog") ? LEICA_LOOK_CODES : new String[0];
            String[] names = codes == ARRI_LOOK_CODES ? ARRI_LOOK_LABELS : LEICA_LOOK_LABELS;
            String[] ids = new String[codes.length + 1];
            String[] labels = new String[ids.length];
            ids[0] = "base";
            labels[0] = baseLabel(BASES[i]);
            for (int k = 1; k < ids.length; k++) {
                ids[k] = codes[k - 1];
                labels[k] = names[k - 1];
            }
            PICKS[i] = new Choice("LUT", pickKey(BASES[i]), ids, labels, null, ALWAYS);
        }
    }

    LogStyle() { this(INDEX); }

    LogStyle(int index) {
        super(index, index == LEICA ? "LeicaLooks" : "LOG",
              index == LEICA ? "徕卡 L-Log 与 Leica Looks" : "场景编码进厂商 Log，再套厂商自己的 LUT");
    }

    public static String pickKey(String base) {
        return "master_log_pick_" + base;
    }

    /** What the base shows without a look: its maker's display transform, or the log picture itself. */
    public static String baseLabel(String base) {
        return base.equals("applelog2") ? "Log 原片" : base.equals("llog") ? "Pure" : "基础";
    }

    public static String base(IntLookup s) {
        switch (s.get(FAMILY)) {
            case 1: return s.get(APPLE_LOG) == 1 ? "applelog2" : "applelog";
            case 2: return "dlog";
            case 3: return "llog"; // Camera may read the old selection before SettingsStore migrates it.
            default: return s.get(ARRI_LOG) == 1 ? "arri_c4" : "arri_c3";
        }
    }

    /** The built-in entries of a base, in pick order (0 = the base itself). */
    public static String[] pickLabels(String base) {
        return pickChoice(base).labels;
    }

    /** What the base's own entry does. */
    public static String baseSummary(String base) {
        switch (base) {
            case "arri_c3": return "ARRI 官方 K1S1 显示变换";
            case "arri_c4": return "ARRI 官方 Rec.709 显示变换";
            case "dlog": return "大疆官方 D-Log 转 Rec.709";
            case "llog": return "徕卡 Leica Pure，L-Log 转 Rec.709";
            case "applelog": return "Apple 官方 Log 转 Rec.709";
            default: return "不套 LUT，显示 Log 编码本身";
        }
    }

    static Choice pickChoice(String base) {
        for (int i = 0; i < BASES.length; i++) if (BASES[i].equals(base)) return PICKS[i];
        return PICKS[0];
    }

    @Override public Choice[] choices() {
        if (index == LEICA) return new Choice[] {pickChoice("llog"),
            new Choice("亮度", LEICA_LEVEL, new String[]{"fit", "native"}, LEVEL_LABELS, null, ALWAYS)};
        Choice[] all = new Choice[4 + PICKS.length - 1];
        all[0] = FAMILY_CHOICE;
        all[1] = ARRI_CHOICE;
        all[2] = APPLE_CHOICE;
        all[3] = LEVEL_CHOICE;
        System.arraycopy(PICKS, 0, all, 4, PICKS.length - 1);
        return all;
    }

    @Override public String lookId(IntLookup s) {
        String base = baseFor(index, s);
        int pick = s.get(pickKey(base));
        Choice choice = pickChoice(base);
        return pick > 0 && pick < choice.ids.length ? "log_" + base + "_" + choice.ids[pick] : "log_" + base;
    }

    @Override public Map<String, Float> settings(IntLookup s) {
        int pick = s.get(pickKey(baseFor(index, s)));
        Map<String, Float> map = new HashMap<>();
        if (pick < 0) map.put("user_lut", (float) -pick);
        if (s.get(levelKey(index)) == 1) map.put("native", 1f);
        return map;
    }
}
