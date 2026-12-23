package local.jiege.hook.filters;

/**
 * One LUT registration in a filter scope. FilterChoice supplies selectable identity and the
 * camera parameter key; custom presets can share this resource without sharing adjustments.
 */
public final class FilterEntry {
    /** Where the LUT comes from. */
    public enum Source {
        /** Stock camera LUT that older lists showed (/odm/etc/camera/filters_lut). */
        STOCK_RESTORED,
        /** LUT shipped in the KSU module payload (meishe_lut). */
        MODULE_LUT,
        /** X10 filter (清透/琥珀): module LUT with its own X10 capture filter ID and palette. */
        X10_PORT,
        /** LUT the user imported in the settings app (MasterConfig), synced to the camera's data. */
        IMPORTED,
        ENGINE,
    }

    /**
     * Series shown with the filter ("类别-名称" in the settings app) and on its white label card.
     * Stock filters are PRESET and get no label card.
     */
    public enum Category {
        SIGMA_FP("Adobe", "SIGMA"),
        OM_1_II("Adobe", "OM SYSTEM"),
        SONY_A7_IV("Adobe", "SONY"),
        NIKON_Z8("尼康云创", "Nikon"),
        ARRI_C3("ARRI LogC3", "ARRI"),
        ARRI_C4("ARRI LogC4", "ARRI"),
        APPLE_LOG("Apple Log", "Apple"),
        APPLE_LOG_2("Apple Log 2", "Apple"),
        D_LOG("DJI D-Log", "DJI"),
        L_LOG("Leica L-Log", "Leica"),
        PRESET("预置滤镜", null),
        CLASSIC("旧版经典", "旧版经典"),
        FUJI("富士滤镜", "富士滤镜"),
        LEICA("徕卡风格", "徕卡风格"),
        RICOH("理光滤镜", "理光滤镜"),
        FILM("胶片模拟", "胶片模拟"),
        IMPORTED("导入滤镜", "导入滤镜");

        public final String displayName;
        /** White label card text, or null for the camera's own card. */
        public final String label;

        Category(String displayName, String label) {
            this.displayName = displayName;
            this.label = label;
        }
    }

    /** Where the entry goes in each filter group of its scope. */
    public enum Placement {
        /** Right after 标准, in catalog order. */
        HEAD,
        /** At the end of the group, in catalog order. */
        TAIL,
    }

    /** Filter type (the LUT file name the camera uses as the type); the stable ID. */
    public final String id;
    /** Camera string resource the filter group is given for the name. */
    public final String nameResource;
    /** Display name that replaces the resource text in lists and cards, or null to keep it. */
    public final String title;
    public final Category category;
    /** White label card text (the category's), or null for the camera's own card. */
    public final String label;
    public final Source source;
    public final Placement placement;
    /**
     * Filter type whose capture filter ID this entry uses, or null when the camera's capture ID
     * map already has one. The camera sends the filter type (LUT file) and this ID with every
     * capture; an entry without an ID borrows one of the same LUT kind. The ID map is global, so
     * every scope listing a type must agree on this.
     */
    public final String captureIdFrom;
    /** Shown by default; the user's layout may override it. */
    public final boolean enabled;
    /** Listed in the master mode only: not mirrored into the photo and portrait lists, not added to the gallery editor. */
    public final boolean masterOnly;

    public FilterEntry(String id, String nameResource, String title, Category category, Source source,
                       Placement placement, String captureIdFrom, boolean enabled) {
        this(id, nameResource, title, category, source, placement, captureIdFrom, enabled, false);
    }

    public FilterEntry(String id, String nameResource, String title, Category category, Source source,
                       Placement placement, String captureIdFrom, boolean enabled, boolean masterOnly) {
        this.id = id;
        this.nameResource = nameResource;
        this.title = title;
        this.category = category;
        this.label = category.label;
        this.source = source;
        this.placement = placement;
        this.captureIdFrom = captureIdFrom;
        this.enabled = enabled;
        this.masterOnly = masterOnly;
    }
}
