package local.jiege.ui

import android.content.Context
import android.content.res.AssetManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.itos.coui.chip.CouiChipTabItem
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.theme.CouiTheme
import local.jiege.settings.FilmChartNative
import local.jiege.settings.FilmStyle
import local.jiege.settings.HncsStyle
import local.jiege.settings.LeicaWb
import local.jiege.settings.MasterAlign
import local.jiege.settings.LogStyle
import local.jiege.settings.NikonStyle
import local.jiege.settings.NikonRecipes
import local.jiege.settings.MasterStyle
import local.jiege.settings.MasterStyles
import local.jiege.settings.ModuleSettings
import java.util.Locale
import kotlin.math.roundToInt

internal fun initialCameraBrand(context: Context, store: SettingsStore): Int {
    val active = store.getInt(ModuleSettings.MASTER_LOOK)
    if (active in CAMERA_INDICES) return active
    val last = context.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE).getInt(PREF_LAST_CAMERA_STYLE, STYLE_HNCS)
    return if (last in CAMERA_INDICES) last else STYLE_HNCS
}

/** Sub-page for Digital Cameras (Hasselblad X2D HNCS / Leica M9 / Leica M240 / Leica M10-R / Fujifilm X100VI). */
@Composable
internal fun CameraLookScreen(
    contentPadding: PaddingValues,
    nestedScroll: NestedScrollConnection,
    overscrollEffect: OverscrollEffect,
    listState: LazyListState = rememberLazyListState(),
    store: SettingsStore,
    tabBrand: Int,
    onTabBrandChange: (Int) -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE) }
    var activeLook by remember { mutableIntStateOf(store.getInt(ModuleSettings.MASTER_LOOK)) }
    var choiceRevision by remember { mutableIntStateOf(0) }
    var resetRevision by remember { mutableIntStateOf(0) }
    val selections = remember(store) { MasterStyle.IntLookup { key -> store.getInt(key) } }

    fun activateBrand(brandIndex: Int) {
        onTabBrandChange(brandIndex)
        activeLook = brandIndex
        store.setInt(ModuleSettings.MASTER_LOOK, brandIndex)
        prefs.edit().putInt(PREF_LAST_CAMERA_STYLE, brandIndex).apply()
        choiceRevision++
    }

    val style = MasterStyles.byStoredId(tabBrand)
    val parameters = remember(tabBrand, choiceRevision) { style.params(selections).filter { it.id != "wb_kelvin" } }
    val segLabels = listOf("X2D", "M9", "M240-P", "M10-R", "X100VI")
    val segSelected = CAMERA_INDICES.indexOf(tabBrand).coerceAtLeast(0)

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().nestedScroll(nestedScroll),
        contentPadding = contentPadding,
        overscrollEffect = overscrollEffect,
    ) {
        item(key = "brand_bar") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = CouiPageDefaults.horizontalMargin)
                    .padding(top = 12.dp, bottom = 4.dp),
            ) {
                CouiSegmentedBar(
                    labels = segLabels,
                    selectedIndex = segSelected,
                    onSelected = { idx -> activateBrand(CAMERA_INDICES[idx]) },
                )
            }
        }
        if (activeLook != tabBrand) {
            item(key = "activate_hint") {
                InactiveCategoryBanner(
                    label = "当前大师引擎未选中${segLabels[segSelected]}",
                    onActivate = { activateBrand(tabBrand) },
                )
            }
        }
        // A camera's option cards: mode/colour first, then WB and params, enhancement right above exposure compensation.
        fun choiceCard(brand: Int, itemKey: String, predicate: (MasterStyle.Choice) -> Boolean) {
            val presetChoice = style.choices().firstOrNull { it.key.endsWith("_wb_preset") }
            val kelvinParam = style.allParams().firstOrNull { it.id == "wb_kelvin" }
            for (choice in style.choices()) {
                if (choice.key.endsWith("_wb_preset") || !predicate(choice)) continue
                item(key = itemKey + "_" + choice.key) {
                    var selected by remember(choice.key, choiceRevision) { mutableIntStateOf(store.getInt(choice.key)) }
                    val isWb = choice.key.endsWith("_wb")
                    val wbId = if (isWb) choice.ids.getOrNull(selected) ?: choice.ids.firstOrNull() else null
                    UiGroup(title = choice.title) {
                        choice.labels.indices.forEachIndexed { idx, optIdx ->
                            CouiRadioRow(
                                title = choice.label(optIdx, selections),
                                summary = choice.summaries?.getOrNull(optIdx)?.takeIf { it.isNotBlank() },
                                selected = selected == optIdx && activeLook == brand,
                                onClick = {
                                    activateBrand(brand)
                                    selected = optIdx
                                    store.setInt(choice.key, optIdx)
                                    choiceRevision++
                                },
                            )
                            if (idx < choice.labels.lastIndex) UiDivider()
                        }
                        if (isWb && wbId == "preset" && presetChoice != null) {
                            val presetSelected = store.getInt(presetChoice.key).coerceIn(0, presetChoice.labels.lastIndex)
                            UiDivider()
                            CouiMenuRow(
                                title = presetChoice.title,
                                summary = presetChoice.summaries?.getOrNull(presetSelected)?.takeIf { it.isNotBlank() },
                                items = presetChoice.labels.toList(),
                                selectedIndex = presetSelected,
                                onSelect = { nextPreset ->
                                    activateBrand(brand)
                                    store.setInt(presetChoice.key, nextPreset)
                                    choiceRevision++
                                },
                            )
                        }
                        if (isWb && wbId == "kelvin" && kelvinParam != null) {
                            UiDivider()
                            LeicaKelvinSliderRow(
                                store = store,
                                param = kelvinParam,
                                revision = resetRevision + choiceRevision,
                                onInteract = { activateBrand(brand) },
                            )
                        }
                    }
                }
            }
        }
        when (tabBrand) {
            STYLE_HNCS -> {
                val choice = style.choices().firstOrNull()
                if (choice != null) {
                    item(key = "hncs_groups") {
                        var selected by remember(choice.key) { mutableIntStateOf(store.getInt(choice.key)) }
                        val total = choice.labels.size
                        UiGroup(title = "色彩选项") {
                            for (optIdx in 0 until total) {
                                CouiRadioRow(
                                    title = choice.label(optIdx, selections),
                                    summary = choice.summaries?.getOrNull(optIdx)?.takeIf { it.isNotBlank() },
                                    selected = selected == optIdx && activeLook == STYLE_HNCS,
                                    onClick = {
                                        activateBrand(STYLE_HNCS)
                                        selected = optIdx
                                        store.setInt(choice.key, optIdx)
                                        choiceRevision++
                                    },
                                )
                                if (optIdx < total - 1) UiDivider()
                            }
                        }
                    }
                }
                item(key = "hncs_grain") {
                    var grainRevision by remember { mutableIntStateOf(0) }
                    val presetChoice = HncsStyle.GRAIN_PRESET
                    val typeChoice = HncsStyle.GRAIN_TYPE
                    val preset = remember(choiceRevision, grainRevision) {
                        store.getInt(presetChoice.key).coerceIn(0, presetChoice.ids.lastIndex)
                    }
                    val typeIdx = remember(choiceRevision, grainRevision) {
                        store.getInt(typeChoice.key).coerceIn(0, typeChoice.ids.lastIndex)
                    }
                    UiGroup(
                        title = "Phocus 胶片颗粒",
                        headerActions = {
                            if (preset != HncsStyle.GRAIN_PRESET_OFF) {
                                UiInfoActionPill(text = "关闭") {
                                    store.setInt(presetChoice.key, HncsStyle.GRAIN_PRESET_OFF)
                                    grainRevision++
                                    choiceRevision++
                                }
                            }
                        },
                        footer = "仅拍照成片叠加颗粒（取景预览不加颗粒），复刻 Phocus 4.1.1 CFilmGrainFilter。",
                    ) {
                        CouiMenuRow(
                            title = presetChoice.title,
                            summary = presetChoice.summaries?.getOrNull(preset)?.takeIf { it.isNotBlank() },
                            items = presetChoice.labels.toList(),
                            selectedIndex = preset,
                            onSelect = { nextIdx ->
                                activateBrand(STYLE_HNCS)
                                store.setInt(presetChoice.key, nextIdx)
                                if (nextIdx > 0 && nextIdx < HncsStyle.GRAIN_PRESET_VALUES.size) {
                                    val v = HncsStyle.GRAIN_PRESET_VALUES[nextIdx]
                                    store.setInt(typeChoice.key, v[0])
                                    HncsStyle.GRAIN_PARAMS.forEachIndexed { idx, p ->
                                        store.setInt(p.key, v[idx + 1])
                                    }
                                }
                                grainRevision++
                                choiceRevision++
                            },
                        )
                        if (preset != HncsStyle.GRAIN_PRESET_OFF) {
                            UiDivider()
                            CouiMenuRow(
                                title = typeChoice.title,
                                summary = typeChoice.summaries?.getOrNull(typeIdx)?.takeIf { it.isNotBlank() },
                                items = typeChoice.labels.toList(),
                                selectedIndex = typeIdx,
                                onSelect = { nextType ->
                                    activateBrand(STYLE_HNCS)
                                    store.setInt(typeChoice.key, nextType)
                                    store.setInt(presetChoice.key, HncsStyle.GRAIN_PRESET_CUSTOM)
                                    grainRevision++
                                    choiceRevision++
                                },
                            )
                            HncsStyle.GRAIN_PARAMS.forEach { param ->
                                UiDivider()
                                CouiSettingParam(
                                    store = store,
                                    param = param,
                                    revision = grainRevision,
                                    onChanged = {
                                        activateBrand(STYLE_HNCS)
                                        store.setInt(presetChoice.key, HncsStyle.GRAIN_PRESET_CUSTOM)
                                        choiceRevision++
                                    },
                                )
                            }
                        }
                    }
                }
            }
            STYLE_LUMIX -> {
                val choice = style.choices().firstOrNull()
                if (choice != null) {
                    item(key = "lumix_groups") {
                        var selected by remember(choice.key) { mutableIntStateOf(store.getInt(choice.key)) }
                        val total = choice.labels.size
                        val groups = listOf(
                            "彩色风格" to (0 until minOf(7, total)),
                            "黑白单色" to (7 until minOf(12, total)),
                            "电影曲线" to (12 until total),
                        ).filter { !it.second.isEmpty() }
                        Column {
                            groups.forEach { (groupTitle, range) ->
                                UiGroup(title = groupTitle) {
                                    val list = range.toList()
                                    list.forEachIndexed { idx, optIdx ->
                                        CouiRadioRow(
                                            title = choice.label(optIdx, selections),
                                            summary = choice.summaries?.getOrNull(optIdx)?.takeIf { it.isNotBlank() },
                                            selected = selected == optIdx && activeLook == STYLE_LUMIX,
                                            onClick = {
                                                activateBrand(STYLE_LUMIX)
                                                selected = optIdx
                                                store.setInt(choice.key, optIdx)
                                                choiceRevision++
                                            },
                                        )
                                        if (idx < list.lastIndex) UiDivider()
                                    }
                                }
                            }
                        }
                    }
                }
            }
            STYLE_CANON -> choiceCard(STYLE_CANON, "canon_choices") { true }
            STYLE_LEICA -> {
                choiceCard(STYLE_LEICA, "leica_m9_wb") { !it.key.endsWith("_wb") && !it.key.endsWith("_enhance") }
                choiceCard(STYLE_LEICA, "leica_m9_wb") { it.key.endsWith("_wb") }
            }
            STYLE_LEICA_M240 -> {
                choiceCard(STYLE_LEICA_M240, "leica_m240_modes") { !it.key.endsWith("_wb") && !it.key.endsWith("_enhance") }
                choiceCard(STYLE_LEICA_M240, "leica_m240_modes") { it.key.endsWith("_wb") }
            }
            STYLE_LEICA_M10R -> {
                choiceCard(STYLE_LEICA_M10R, "leica_m10r_modes") { !it.key.endsWith("_wb") && !it.key.endsWith("_enhance") }
                choiceCard(STYLE_LEICA_M10R, "leica_m10r_modes") { it.key.endsWith("_wb") }
            }
            STYLE_X100VI -> {
                val choice = style.choices().firstOrNull()
                if (choice != null) {
                    item(key = "x100vi_groups") {
                        var selected by remember(choice.key) { mutableIntStateOf(store.getInt(choice.key)) }
                        val total = choice.labels.size
                        val groups = listOf(
                            "彩色胶片模拟" to (0 until minOf(11, total)),
                            "黑白与单色" to (11 until total),
                        ).filter { !it.second.isEmpty() }
                        Column {
                            groups.forEach { (groupTitle, range) ->
                                UiGroup(title = groupTitle) {
                                    val list = range.toList()
                                    list.forEachIndexed { idx, optIdx ->
                                        CouiRadioRow(
                                            title = choice.label(optIdx, selections),
                                            summary = choice.summaries?.getOrNull(optIdx)?.takeIf { it.isNotBlank() },
                                            selected = selected == optIdx && activeLook == STYLE_X100VI,
                                            onClick = {
                                                activateBrand(STYLE_X100VI)
                                                if (selected != optIdx) {
                                                    // Switching simulation by hand starts the parameters from default;
                                                    // a recipe overwrites them itself (LookRecipes.apply).
                                                    style.allParams().forEach { store.setInt(it.key, it.def) }
                                                    resetRevision++
                                                }
                                                selected = optIdx
                                                store.setInt(choice.key, optIdx)
                                                choiceRevision++
                                            },
                                        )
                                        if (idx < list.lastIndex) UiDivider()
                                    }
                                }
                            }
                        }
                    }
                }
                item(key = "x100vi_grain") {
                    var grainRevision by remember { mutableIntStateOf(0) }
                    val strengthChoice = local.jiege.settings.X100viStyle.GRAIN_STRENGTH
                    val sizeChoice = local.jiege.settings.X100viStyle.GRAIN_SIZE
                    val strength = remember(choiceRevision, grainRevision) {
                        store.getInt(strengthChoice.key).coerceIn(0, strengthChoice.ids.lastIndex)
                    }
                    val sizeIdx = remember(choiceRevision, grainRevision) {
                        store.getInt(sizeChoice.key).coerceIn(0, sizeChoice.ids.lastIndex)
                    }
                    UiGroup(
                        title = "X100VI 胶片颗粒",
                        headerActions = {
                            if (strength != local.jiege.settings.X100viStyle.GRAIN_OFF) {
                                UiInfoActionPill(text = "关闭") {
                                    store.setInt(strengthChoice.key, local.jiege.settings.X100viStyle.GRAIN_OFF)
                                    grainRevision++
                                    choiceRevision++
                                }
                            }
                        },
                        footer = "仅拍照成片叠加颗粒（取景预览不加颗粒），按 48µm 等效传感器孔径与输出亮度包络复刻富士 X100VI 原厂颗粒。",
                    ) {
                        CouiMenuRow(
                            title = strengthChoice.title,
                            summary = strengthChoice.summaries?.getOrNull(strength)?.takeIf { it.isNotBlank() },
                            items = strengthChoice.labels.toList(),
                            selectedIndex = strength,
                            onSelect = { nextIdx ->
                                activateBrand(STYLE_X100VI)
                                store.setInt(strengthChoice.key, nextIdx)
                                grainRevision++
                                choiceRevision++
                            },
                        )
                        if (strength != local.jiege.settings.X100viStyle.GRAIN_OFF) {
                            UiDivider()
                            CouiMenuRow(
                                title = sizeChoice.title,
                                summary = sizeChoice.summaries?.getOrNull(sizeIdx)?.takeIf { it.isNotBlank() },
                                items = sizeChoice.labels.toList(),
                                selectedIndex = sizeIdx,
                                onSelect = { nextSize ->
                                    activateBrand(STYLE_X100VI)
                                    store.setInt(sizeChoice.key, nextSize)
                                    grainRevision++
                                    choiceRevision++
                                },
                            )
                        }
                    }
                }
            }
        }
        if (parameters.isNotEmpty()) {
            item(key = "camera_params") {
                UiGroup(
                    title = "参数调节",
                    headerActions = {
                        UiInfoActionPill(text = "恢复默认") {
                            parameters.forEach { store.setInt(it.key, it.def) }
                            resetRevision++
                        }
                    },
                ) {
                    parameters.forEachIndexed { idx, param ->
                        CouiSettingParam(store = store, param = param, revision = resetRevision)
                        if (idx < parameters.lastIndex) UiDivider()
                    }
                }
            }
        }
        when (tabBrand) {
            STYLE_LEICA -> choiceCard(STYLE_LEICA, "leica_m9_wb") { it.key.endsWith("_enhance") }
            STYLE_LEICA_M240 -> choiceCard(STYLE_LEICA_M240, "leica_m240_modes") { it.key.endsWith("_enhance") }
            STYLE_LEICA_M10R -> choiceCard(STYLE_LEICA_M10R, "leica_m10r_modes") { it.key.endsWith("_enhance") }
        }
        item(key = "camera_exposure") {
            val lookId = remember(tabBrand, choiceRevision) { style.lookId(selections) }
            ExposureCompensationGroup(
                store = store,
                styleIndex = tabBrand,
                lookId = lookId,
                revision = choiceRevision,
                onInteract = { activateBrand(tabBrand) },
            )
        }
        item(key = "camera_white_point") {
            WhitePointOffsetGroup(
                store = store,
                styleIndex = tabBrand,
                revision = choiceRevision,
                onInteract = { activateBrand(tabBrand) },
            )
        }
        item(key = "camera_optical_vignette") {
            OpticalVignetteEngineGroup(
                store = store,
                styleIndex = tabBrand,
                onInteract = { activateBrand(tabBrand) },
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}
