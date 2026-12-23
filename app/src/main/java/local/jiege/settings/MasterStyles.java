package local.jiege.settings;

/**
 * The master colour style plugins as the settings page and the camera hook see them (大师色彩). The order is the order
 * shown; each style's index is what the master_look setting stores.
 */
public final class MasterStyles {
    /** 模式选择: the chosen look replaces the stock master LMT, or is blended with it (tone / colour weights). */
    public static final int MODE_REPLACE = 0;
    public static final int MODE_BLEND = 1;

    /** Durable stored identifiers. Never reorder/reuse numbers when changing display order. */
    public static final int STYLE_OPPO = 0;
    public static final int STYLE_BASIC = 10;
    public static final int STYLE_HNCS = 1;
    public static final int STYLE_LUMIX = 2;
    public static final int STYLE_FILM = 3;
    public static final int STYLE_CANON = 4;
    public static final int STYLE_DARKTABLE = 7;
    public static final int STYLE_LEICA = 8;
    public static final int STYLE_LEICA_M240 = 17;
    public static final int STYLE_LEICA_M10R = 18;
    public static final int STYLE_X100VI = 11;
    public static final int STYLE_ADOBE_SIGMA = 13;
    public static final int STYLE_ADOBE_OM = 14;
    public static final int STYLE_ADOBE_SONY = 15;
    public static final int STYLE_LOG = 19;
    public static final int STYLE_LEICA_LOOKS = 20;
    public static final int STYLE_NIKON = 21;

    public enum Category { OPPO, CAMERA, FILM, ADOBE, TONEMAP, LOG, LEICA_LOOKS, NIKON }

    private record Entry(MasterStyle style, Category category, boolean showInCategory) {}

    // Array order is the user-facing catalog order, not the durable identifier.
    private static final Entry[] ENTRIES = {
        new Entry(new StockStyle(), Category.OPPO, true),
        new Entry(new BasicStyle(), Category.ADOBE, true),
        new Entry(new HncsStyle(), Category.CAMERA, true),
        new Entry(new LumixStyle(), Category.CAMERA, false),
        new Entry(new FilmStyle(), Category.FILM, true),
        new Entry(new CanonStyle(), Category.CAMERA, false),
        new Entry(new DarktableStyle(), Category.TONEMAP, true),
        new Entry(new LeicaStyle(), Category.CAMERA, true),
        new Entry(new LeicaM240Style(), Category.CAMERA, true),
        new Entry(new LeicaM10rStyle(), Category.CAMERA, true),
        new Entry(new X100viStyle(), Category.CAMERA, true),
        new Entry(new AdobeSigmaStyle(), Category.ADOBE, true),
        new Entry(new AdobeOmStyle(), Category.ADOBE, true),
        new Entry(new AdobeSonyStyle(), Category.ADOBE, true),
        new Entry(new LogStyle(), Category.LOG, true),
        new Entry(new LogStyle(STYLE_LEICA_LOOKS), Category.LEICA_LOOKS, true),
        new Entry(new NikonStyle(), Category.NIKON, true),
    };

    private static final java.util.Map<Integer, Entry> BY_ID = indexEntries();
    private static final java.util.List<MasterStyle> DISPLAY_ORDER = java.util.Arrays.stream(ENTRIES).map(Entry::style).collect(java.util.stream.Collectors.toUnmodifiableList());
    public static final MasterStyle DEFAULT = BY_ID.get(STYLE_HNCS).style();

    private MasterStyles() {}

    private static java.util.Map<Integer, Entry> indexEntries() {
        java.util.Map<Integer, Entry> index = new java.util.HashMap<>();
        for (Entry entry : ENTRIES) {
            if (index.put(entry.style().index, entry) != null) {
                throw new IllegalStateException("Duplicate master style ID: " + entry.style().index);
            }
        }
        return java.util.Collections.unmodifiableMap(index);
    }

    public static MasterStyle byStoredId(int index) {
        Entry entry = BY_ID.get(index);
        return entry == null ? DEFAULT : entry.style();
    }

    public static java.util.List<MasterStyle> inDisplayOrder() { return DISPLAY_ORDER; }

    public static boolean supportsSplitLookup(int storedId) {
        if (!BY_ID.containsKey(storedId)) return false;
        Category category = BY_ID.get(storedId).category();
        return (category == Category.ADOBE && storedId != STYLE_BASIC)
                || category == Category.LOG || category == Category.LEICA_LOOKS || category == Category.NIKON;
    }

    public static boolean usesStockFilterList(int storedId) {
        return storedId == STYLE_OPPO || storedId == STYLE_HNCS || storedId == STYLE_DARKTABLE;
    }

    public static Category categoryOf(int index) {
        return BY_ID.get(byStoredId(index).index).category();
    }

    /** Legacy Lumix and Canon retain working persisted IDs but are not presets in the current Camera picker. */
    public static java.util.List<Integer> choicesFor(Category category) {
        java.util.List<Integer> ids = new java.util.ArrayList<>();
        for (Entry entry : ENTRIES) {
            if (entry.category() == category && entry.showInCategory()) ids.add(entry.style().index);
        }
        return java.util.Collections.unmodifiableList(ids);
    }

    /** The default of a style's own setting (a choice defaults to its first displayed option), or null if no style owns the key. */
    public static Integer defaultOf(String key) {
        for (MasterStyle style : DISPLAY_ORDER) {
            for (MasterStyle.Choice choice : style.choices())
                if (choice.key.equals(key)) return style instanceof AdobeSigmaStyle
                        ? java.util.Arrays.asList(choice.ids).indexOf("standard") : 0;
            for (MasterStyle.Param param : style.allParams())
                if (param.key.equals(key)) return param.def;
        }
        return null;
    }
}
