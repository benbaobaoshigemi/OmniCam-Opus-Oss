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

internal const val UI_PREFS_NAME = "ui_prefs"
internal const val PREF_LAST_CAMERA_STYLE = "last_camera_style"
internal const val PREF_LAST_ADOBE_STYLE = "last_adobe_style"

internal const val STYLE_OPPO = MasterStyles.STYLE_OPPO
internal const val STYLE_HNCS = MasterStyles.STYLE_HNCS
internal const val STYLE_LUMIX = MasterStyles.STYLE_LUMIX
internal const val STYLE_FILM = MasterStyles.STYLE_FILM
internal const val STYLE_CANON = MasterStyles.STYLE_CANON
internal const val STYLE_DARKTABLE = MasterStyles.STYLE_DARKTABLE
internal const val STYLE_LEICA = MasterStyles.STYLE_LEICA
internal const val STYLE_LEICA_M240 = MasterStyles.STYLE_LEICA_M240
internal const val STYLE_LEICA_M10R = MasterStyles.STYLE_LEICA_M10R
internal const val STYLE_BASIC = MasterStyles.STYLE_BASIC
internal const val STYLE_X100VI = MasterStyles.STYLE_X100VI
internal const val STYLE_ADOBE_SIGMA = MasterStyles.STYLE_ADOBE_SIGMA
internal const val STYLE_ADOBE_OM = MasterStyles.STYLE_ADOBE_OM
internal const val STYLE_ADOBE_SONY = MasterStyles.STYLE_ADOBE_SONY

internal typealias LookCategory = MasterStyles.Category
internal val CAMERA_INDICES = MasterStyles.choicesFor(LookCategory.CAMERA)
internal val ADOBE_INDICES = MasterStyles.choicesFor(LookCategory.ADOBE)

/** Tab 2 (色彩引擎): 2-level Master Color Engine overview + blend/exposure cards. */
@Composable
internal fun MasterLookScreen(
    contentPadding: PaddingValues,
    nestedScroll: NestedScrollConnection,
    overscrollEffect: OverscrollEffect,
    listState: LazyListState = rememberLazyListState(),
    store: SettingsStore,
    onOpenCategory: (LookCategory) -> Unit,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val prefs = remember(context) { context.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE) }

    var acceleration by remember { mutableStateOf(store.get(ModuleSettings.MASTER_CAPTURE_ACCELERATION)) }
    var quality by remember { mutableIntStateOf(store.getInt(ModuleSettings.MASTER_IMAGE_QUALITY)) }
    var immersive by remember { mutableStateOf(store.get(ModuleSettings.MASTER_IMMERSIVE)) }
    var styleIndex by remember { mutableIntStateOf(MasterStyles.byStoredId(store.getInt(ModuleSettings.MASTER_LOOK)).index) }
    var mode by remember { mutableIntStateOf(store.getInt(ModuleSettings.MASTER_LOOK_MODE)) }
    var revision by remember { mutableIntStateOf(0) }

    val storedCam = prefs.getInt(PREF_LAST_CAMERA_STYLE, STYLE_HNCS).let { if (it in CAMERA_INDICES) it else STYLE_HNCS }
    val storedAdobe = prefs.getInt(PREF_LAST_ADOBE_STYLE, STYLE_BASIC).let { if (it in ADOBE_INDICES) it else STYLE_BASIC }
    var lastCameraStyle by remember { mutableIntStateOf(if (styleIndex in CAMERA_INDICES) styleIndex else storedCam) }
    var lastAdobeStyle by remember { mutableIntStateOf(if (styleIndex in ADOBE_INDICES) styleIndex else storedAdobe) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val current = MasterStyles.byStoredId(store.getInt(ModuleSettings.MASTER_LOOK)).index
                styleIndex = current
                mode = store.getInt(ModuleSettings.MASTER_LOOK_MODE)
                if (current in CAMERA_INDICES) {
                    lastCameraStyle = current
                    prefs.edit().putInt(PREF_LAST_CAMERA_STYLE, current).apply()
                } else if (current in ADOBE_INDICES) {
                    lastAdobeStyle = current
                    prefs.edit().putInt(PREF_LAST_ADOBE_STYLE, current).apply()
                }
                revision++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val selections = remember(store) { MasterStyle.IntLookup { key -> store.getInt(key) } }
    val activeCategory = MasterStyles.categoryOf(styleIndex)
    val style = MasterStyles.byStoredId(styleIndex)
    val blend = mode == MasterStyles.MODE_BLEND

    fun activateStyle(nextIndex: Int) {
        val target = MasterStyles.byStoredId(nextIndex)
        styleIndex = target.index
        store.setInt(ModuleSettings.MASTER_LOOK, target.index)
        if (!target.blendable() && mode == MasterStyles.MODE_BLEND) {
            mode = MasterStyles.MODE_REPLACE
            store.setInt(ModuleSettings.MASTER_LOOK_MODE, mode)
        }
        if (target.index in CAMERA_INDICES) {
            lastCameraStyle = target.index
            prefs.edit().putInt(PREF_LAST_CAMERA_STYLE, target.index).apply()
        } else if (target.index in ADOBE_INDICES) {
            lastAdobeStyle = target.index
            prefs.edit().putInt(PREF_LAST_ADOBE_STYLE, target.index).apply()
        }
        revision++
    }

    val oppoSummary = remember(revision) { styleOptionSummary(STYLE_OPPO, store, selections) }
    val cameraSummary = remember(lastCameraStyle, revision) { styleOptionSummary(lastCameraStyle, store, selections) }
    val filmSummary = remember(revision) { styleOptionSummary(STYLE_FILM, store, selections) }
    val adobeSummary = remember(lastAdobeStyle, revision) { styleOptionSummary(lastAdobeStyle, store, selections) }
    val toneMapSummary = remember(revision) { styleOptionSummary(STYLE_DARKTABLE, store, selections) }
    val logSummary = remember(revision) { logOptionSummary(store, selections) }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(nestedScroll),
        contentPadding = contentPadding,
        overscrollEffect = overscrollEffect,
    ) {
        item(key = "immersive") {
            UiGroup {
                CouiSwitchRow(
                    title = "沉浸模式",
                    summary = "大师模式的滤镜卡片和上滑面板随当前色彩引擎切换",
                    checked = immersive,
                    onCheckedChange = { enabled ->
                        immersive = enabled
                        store.set(ModuleSettings.MASTER_IMMERSIVE, enabled)
                    },
                )
            }
        }
        item(key = "categories") {
            UiGroup(title = "色彩体系") {
                CouiCategoryEntryRow(
                    title = "OPPO",
                    summary = oppoSummary,
                    selected = activeCategory == LookCategory.OPPO,
                    onSelectRadio = { activateStyle(STYLE_OPPO) },
                    onOpen = { onOpenCategory(LookCategory.OPPO) },
                )
                UiDivider()
                CouiCategoryEntryRow(
                    title = "数码相机",
                    summary = cameraSummary,
                    selected = activeCategory == LookCategory.CAMERA,
                    onSelectRadio = { activateStyle(lastCameraStyle) },
                    onOpen = { onOpenCategory(LookCategory.CAMERA) },
                )
                UiDivider()
                CouiCategoryEntryRow(
                    title = "胶片",
                    summary = filmSummary,
                    selected = activeCategory == LookCategory.FILM,
                    onSelectRadio = { activateStyle(STYLE_FILM) },
                    onOpen = { onOpenCategory(LookCategory.FILM) },
                )
                UiDivider()
                CouiCategoryEntryRow(
                    title = "Adobe",
                    summary = adobeSummary,
                    selected = activeCategory == LookCategory.ADOBE,
                    onSelectRadio = { activateStyle(lastAdobeStyle) },
                    onOpen = { onOpenCategory(LookCategory.ADOBE) },
                )
                UiDivider()
                CouiCategoryEntryRow(
                    title = "色调映射",
                    summary = toneMapSummary,
                    selected = activeCategory == LookCategory.TONEMAP,
                    onSelectRadio = { activateStyle(STYLE_DARKTABLE) },
                    onOpen = { onOpenCategory(LookCategory.TONEMAP) },
                )
                UiDivider()
                CouiCategoryEntryRow(
                    title = "LeicaLooks",
                    summary = LogStyle.pickLabels("llog").getOrNull(store.getInt(LogStyle.pickKey("llog"))) ?: "导入 LUT",
                    selected = activeCategory == LookCategory.LEICA_LOOKS,
                    onSelectRadio = { activateStyle(LogStyle.LEICA) },
                    onOpen = { onOpenCategory(LookCategory.LEICA_LOOKS) },
                )
                UiDivider()
                CouiCategoryEntryRow(
                    title = "尼康云创",
                    summary = remember(revision, store.getInt(NikonStyle.PICK)) {
                        val pick = store.getInt(NikonStyle.PICK)
                        NikonStyle.LABELS.getOrNull(pick)
                            ?: NikonRecipes(MasterFilters.directory(context)).items()[-pick] ?: "导入 NP3"
                    },
                    selected = activeCategory == LookCategory.NIKON,
                    onSelectRadio = { activateStyle(NikonStyle.INDEX) },
                    onOpen = { onOpenCategory(LookCategory.NIKON) },
                )
                UiDivider()
                CouiCategoryEntryRow(
                    title = "LOG",
                    summary = logSummary,
                    selected = activeCategory == LookCategory.LOG,
                    onSelectRadio = { activateStyle(LogStyle.INDEX) },
                    onOpen = { onOpenCategory(LookCategory.LOG) },
                )
            }
        }
        item(key = "capture") {
            UiGroup(title = "照片处理") {
                CouiSwitchRow(
                    title = "计算加速",
                    checked = acceleration,
                    onCheckedChange = { enabled ->
                        acceleration = enabled
                        store.set(ModuleSettings.MASTER_CAPTURE_ACCELERATION, enabled)
                    },
                )
                UiDivider()
                CouiSliderRow(
                    title = "图像质量",
                    valueLabel = when (quality) {
                        0 -> "原生"
                        2 -> "最高"
                        else -> "平衡"
                    },
                    summary = "提高图像质量将增大文件体积",
                    value = quality.toFloat(),
                    valueRange = 0f..2f,
                    steps = 1,
                    showTickMarks = true,
                    onValueChange = { quality = it.roundToInt() },
                    onValueChangeFinished = { store.setInt(ModuleSettings.MASTER_IMAGE_QUALITY, quality) },
                )
            }
        }
        item(key = "blend") {
            val blendEnabled = style.blendable()
            UiGroup(
                title = "色彩混合",
                footer = if (!blendEnabled) "OPPO 原厂基准无需混合。" else null,
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    CouiSegmentedBar(
                        labels = listOf("替换模式", "混合模式"),
                        selectedIndex = if (blend && blendEnabled) 1 else 0,
                        enabled = blendEnabled,
                        onSelected = { idx ->
                            mode = if (idx == 1) MasterStyles.MODE_BLEND else MasterStyles.MODE_REPLACE
                            store.setInt(ModuleSettings.MASTER_LOOK_MODE, mode)
                        },
                    )
                }
                AnimatedVisibility(visible = blend && blendEnabled) {
                    Column {
                        UiDivider()
                        CouiSettingPercent(
                            store = store,
                            key = ModuleSettings.MASTER_BLEND_TONE,
                            title = "影调",
                            summary = "0% 原厂，100% 所选风格",
                            resettable = true,
                        )
                        UiDivider()
                        CouiSettingPercent(
                            store = store,
                            key = ModuleSettings.MASTER_BLEND_COLOUR,
                            title = "色彩",
                            summary = "0% 原厂，100% 所选风格",
                            resettable = true,
                        )
                    }
                }
            }
        }
        item(key = "credits") {
            UiGroup(title = "致谢") {
                CouiNavRow(
                    title = "光子相机 PhotonCamera",
                    summary = "Lumix、胶片、Canon 与 Darktable 管线来源",
                    onClick = { uriHandler.openUri("https://github.com/bjzhou/PhotonCamera") },
                )
                UiDivider()
                CouiNavRow(
                    title = "Fotufilm",
                    summary = "胶片模拟引擎；胶片档案 CC BY-SA 4.0",
                    onClick = { uriHandler.openUri("https://github.com/DhaliwalX/fotufilm-engine") },
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}


private fun logOptionSummary(store: SettingsStore, selections: MasterStyle.IntLookup): String {
    val family = store.getInt(LogStyle.FAMILY).coerceIn(0, LogStyle.FAMILY_LABELS.size - 1)
    val base = LogStyle.base(selections)
    val curve = when (family) {
        0 -> " · " + LogStyle.ARRI_LABELS[store.getInt(LogStyle.ARRI_LOG).coerceIn(0, 1)]
        1 -> " · " + LogStyle.APPLE_LABELS[store.getInt(LogStyle.APPLE_LOG).coerceIn(0, 1)]
        else -> ""
    }
    val pick = store.getInt(LogStyle.pickKey(base))
    val labels = LogStyle.pickLabels(base)
    val lut = if (pick < 0) "导入 LUT" else labels.getOrElse(pick) { labels[0] }
    val level = if (store.getInt(LogStyle.LEVEL) == 1) " · 原生" else ""
    return "${LogStyle.FAMILY_LABELS[family]}$curve · $lut$level"
}

private fun styleOptionSummary(styleIndex: Int, store: SettingsStore, selections: MasterStyle.IntLookup): String {
    val style = MasterStyles.byStoredId(styleIndex)
    val firstChoice = style.choices().firstOrNull { !it.key.endsWith("_wb") && !it.key.endsWith("_wb_preset") }
        ?: style.choices().firstOrNull()
        ?: return style.label
    val raw = store.getInt(firstChoice.key)
    val idx = if (firstChoice.offered(raw, selections)) raw else 0
    val chosenLabel = firstChoice.label(idx, selections)
    return if (styleIndex == STYLE_FILM) {
        val process = style.choices().getOrNull(2)?.takeIf { it.visible.test(selections) }?.let { ch ->
            val pRaw = store.getInt(ch.key)
            val pIdx = if (ch.offered(pRaw, selections)) pRaw else 0
            if (pIdx == 0) " · 默认" else " · " + ch.label(pIdx, selections)
        }.orEmpty()
        "$chosenLabel$process"
    } else {
        "${style.label} · $chosenLabel"
    }
}
