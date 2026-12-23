package local.jiege.settings;

import java.util.Collections;
import java.util.Map;

public final class NikonStyle extends MasterStyle {
    public static final int INDEX = MasterStyles.STYLE_NIKON;
    public static final String PICK = "master_nikon_pc";
    public static final String[] IDS = {
        "standard", "neutral", "vivid", "portrait", "rich_tone_portrait", "landscape", "flat",
        "monochrome", "deep_tone_monochrome", "flat_monochrome", "flexible",
        "dream", "morning", "pop", "sunday", "somber", "dramatic", "silence", "bleach", "melancholic", "pure",
        "denim", "toy", "sepia", "blue", "red", "pink", "charcoal", "graphite", "binary", "carbon"
    };
    public static final String[] LABELS = {
        "标准", "中性", "鲜艳", "人像", "细腻人像", "风景", "平面", "单色", "深色调单色", "平面单色", "灵活色彩",
        "梦幻", "清晨", "流行", "星期日", "沉郁", "戏剧", "静谧", "漂白", "忧郁", "纯净", "牛仔", "玩具",
        "棕褐", "蓝色", "红色", "粉色", "木炭", "石墨", "二值", "碳黑"
    };
    public static String filterId(int pick) {
        return pick < 0 ? NikonRecipes.filterId(-pick) : "mc_nikon_z8_" + IDS[pick] + ".cube.rgb.bin";
    }

    private static final Choice PC = new Choice("优化校准", PICK, IDS, LABELS, null, ALWAYS);

    NikonStyle() {
        super(INDEX, "尼康云创", "Nikon Z8 优化校准与 NP3 配方");
    }

    @Override public Choice[] choices() { return new Choice[]{PC}; }
    @Override public String lookId(IntLookup s) { return "nikon_z8"; }
    @Override public Map<String, Float> settings(IntLookup s) {
        return Collections.singletonMap("nikon_pc", (float) s.get(PICK));
    }
}
