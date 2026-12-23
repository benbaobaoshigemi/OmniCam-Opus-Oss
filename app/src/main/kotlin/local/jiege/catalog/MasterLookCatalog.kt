package local.jiege.catalog

import java.io.File
import local.jiege.hook.filters.FilterEntry
import local.jiege.settings.LogLutStore
import local.jiege.settings.LogStyle
import local.jiege.settings.MasterFilterContract
import local.jiege.settings.MasterStyle
import local.jiege.settings.MasterStyles
import local.jiege.settings.ModuleSettings
import local.jiege.settings.NikonRecipes
import local.jiege.settings.NikonStyle
import local.jiege.ui.LookRecipes

// UI order is independent of the persisted indices and the native profile IDs.
internal fun MasterStyle.Choice.cardOrder(values: MasterStyle.IntLookup): List<Int> {
    val offered = labels.indices.filter { offered(it, values) }
    if (!key.startsWith("master_look_adobe_")) return offered
    return offered.sortedWith(compareBy<Int> {
        when (ids[it]) {
            "standard", "natural", "st" -> 0
            "bw", "monochrome" -> 2
            else -> if (ids[it].startsWith("monotone")) 2 else 1
        }
    }.thenBy { if (ids[it].startsWith("monotone")) ids[it] else labels[it].substringBefore('（').lowercase() })
}

internal fun logCategory(base: String): FilterEntry.Category = when (base) {
    "arri_c3" -> FilterEntry.Category.ARRI_C3
    "arri_c4" -> FilterEntry.Category.ARRI_C4
    "applelog" -> FilterEntry.Category.APPLE_LOG
    "applelog2" -> FilterEntry.Category.APPLE_LOG_2
    "dlog" -> FilterEntry.Category.D_LOG
    "llog" -> FilterEntry.Category.L_LOG
    else -> error("Unknown Log curve $base")
}

// The maker's base transform stays at the head of the strip.
internal fun logPickOrder(base: String): List<Int> {
    val labels = LogStyle.pickLabels(base)
    return listOf(0) + (1 until labels.size).sortedWith(compareBy<Int> {
        when (base) {
            "llog" -> when (val code = LogStyle.LEICA_LOOK_CODES[it - 1]) {
                "blue", "gregwilliams", "selenium", "sepia" -> true
                else -> code.startsWith("mono_")
            }
            else -> base.startsWith("arri") && LogStyle.ARRI_LOOK_CODES[it - 1] == "1111"
        }
    }.thenBy { labels[it].lowercase() })
}

// Shared by the settings app and the camera process. Each page changes only the owning keys.
class MasterLookCatalog(private val base: Map<String, *>, directory: File) {
    companion object {
        @JvmStatic fun splitEngine(engine: Int) = MasterStyles.supportsSplitLookup(engine)

        @JvmStatic fun usesFilterBase(base: Map<String, *>): Boolean =
            splitEngine(base[ModuleSettings.MASTER_LOOK] as? Int ?: 0) &&
                base[ModuleSettings.MASTER_LOOK_MODE] != MasterStyles.MODE_BLEND &&
                (base[ModuleSettings.MASTER_IMMERSIVE] as? Boolean ?: ModuleSettings.defaultValue(ModuleSettings.MASTER_IMMERSIVE))

        @JvmStatic fun nativeFilters(base: Map<String, *>, directory: File): MasterLookCatalog? =
            if (usesFilterBase(base)) MasterLookCatalog(base, directory) else null
    }

    val revision = base[MasterFilterContract.REVISION] as? Long ?: 0L
    private val values = MasterStyle.IntLookup { base[it] as? Int ?: ModuleSettings.defaultInt(it) }
    val engine = values.get(ModuleSettings.MASTER_LOOK)
    private val style = MasterStyles.byStoredId(engine)
    val category = when (engine) {
        MasterStyles.STYLE_LEICA, MasterStyles.STYLE_LEICA_M240, MasterStyles.STYLE_LEICA_M10R -> FilterEntry.Category.LEICA
        MasterStyles.STYLE_ADOBE_SIGMA -> FilterEntry.Category.SIGMA_FP
        MasterStyles.STYLE_ADOBE_OM -> FilterEntry.Category.OM_1_II
        MasterStyles.STYLE_ADOBE_SONY -> FilterEntry.Category.SONY_A7_IV
        NikonStyle.INDEX -> FilterEntry.Category.NIKON_Z8
        LogStyle.LEICA -> FilterEntry.Category.L_LOG
        LogStyle.INDEX -> logCategory(LogStyle.base(values))
        else -> FilterEntry.Category.PRESET
    }
    val engineName: String = if (splitEngine(engine)) category.label else style.label
    private val recipes = LookRecipes.of(engine)
    private val options = linkedMapOf<String, Pair<String, Map<String, Int>>>()
    private val selected: String

    init {
        if (recipes != null) {
            selected = base[recipes.selectedKey] as? String ?: "draft"
            val draft = recipes.keys.associateWith { key ->
                if (selected == "draft") values.get(key)
                else base[recipes.draftKey(key)] as? Int ?: ModuleSettings.defaultInt(key)
            }
            options["draft"] = "暂存" to draft
            for (recipe in recipes.parse(base[recipes.sharedKey] as? String ?: "[]"))
                options[recipe.id] = recipe.name to recipes.resolve(recipe)
        } else if (engine == NikonStyle.INDEX) {
            val key = NikonStyle.PICK
            NikonStyle.LABELS.forEachIndexed { i, label -> add(key, i, label) }
            for ((id, name) in NikonRecipes(directory).items()) add(key, -id, name)
            selected = "$key:${values.get(key)}"
        } else if (LogStyle.isLog(engine)) {
            val curve = LogStyle.baseFor(engine, values)
            val key = LogStyle.pickKey(curve)
            val names = LogStyle.pickLabels(curve)
            for (i in logPickOrder(curve)) add(key, i, names[i])
            for (lut in LogLutStore(directory).items(curve)) add(key, -lut.id, lut.title)
            selected = "$key:${values.get(key)}"
        } else if (!MasterStyles.usesStockFilterList(engine)) {
            val choice = style.choices().first { !it.key.endsWith("_wb") }
            val key = choice.key
            for (i in choice.cardOrder(values)) {
                val label = choice.label(i, values)
                add(key, i, label.substringAfter('（').removeSuffix("）"))
            }
            selected = "$key:${values.get(key)}"
        } else selected = ""
    }

    private fun add(key: String, value: Int, name: String) {
        options["$key:$value"] = name to mapOf(key to value)
    }

    val tokens = options.keys.toTypedArray()
    val labels = options.values.map { it.first }.toTypedArray()
    fun filterId(page: Int): String {
        val changes = changes(page)
        if (engine == NikonStyle.INDEX) {
            return NikonStyle.filterId(changes.getValue(NikonStyle.PICK))
        }
        val lookup = MasterStyle.IntLookup { changes[it] ?: values.get(it) }
        val user = changes.values.single().takeIf { it < 0 }?.let { "_user_${-it}" }.orEmpty()
        return "mc_${style.lookId(lookup)}$user.cube.rgb.bin"
    }

    val filters by lazy {
        tokens.indices.map { i ->
            FilterEntry(filterId(i), "camera_filter_oplus_master_radiance_new", labels[i],
                category,
                FilterEntry.Source.ENGINE, FilterEntry.Placement.TAIL, "Radiance.cube.rgb.bin", true, true)
        }
    }

    fun filterIndex(id: String?) = filters.indexOfFirst { it.id == id }
    fun index(token: String?) = tokens.indexOf(token).takeIf { it >= 0 } ?: tokens.indexOf(selected).coerceAtLeast(0)
    fun changes(page: Int) = options.getValue(tokens[page]).second
    fun snapshot(page: Int): Map<String, *> = base + changes(page)
}

