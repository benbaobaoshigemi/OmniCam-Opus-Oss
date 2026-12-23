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

@Composable
internal fun OpticalVignetteEngineGroup(
    store: SettingsStore,
    styleIndex: Int,
    onInteract: () -> Unit,
) {
    if (store.getInt(ModuleSettings.MASTER_FILM_VIGNETTE) != ModuleSettings.VIGNETTE_FOLLOW_ENGINE) return
    val vigKey = remember(styleIndex) { ModuleSettings.vignetteKey(styleIndex) }
    val compKey = remember(styleIndex) { ModuleSettings.vignetteCompKey(styleIndex) }
    var vigOn by remember(vigKey) { mutableStateOf(store.getInt(vigKey) > 0) }
    UiGroup(title = "光学暗角") {
        CouiSwitchRow(
            title = "光学暗角模拟",
            summary = "在线性光上加光学暗角并关闭原生暗角，风格在光学暗角页设置",
            checked = vigOn,
            onCheckedChange = { next ->
                onInteract()
                vigOn = next
                store.setInt(vigKey, if (next) 1 else 0)
            },
        )
        if (styleIndex != STYLE_OPPO && vigOn) {
            UiDivider()
            OpticalVignetteCompSlider(
                store = store,
                compKey = compKey,
                enabled = true,
            )
        }
        if (vigOn) {
            UiDivider()
            VignetteStyleRows(store = store, onInteract = onInteract)
        }
    }
}

@Composable
internal fun ExposureCompensationGroup(
    store: SettingsStore,
    styleIndex: Int,
    lookId: String,
    revision: Int,
    onInteract: () -> Unit,
) {
    val modeKey = remember(styleIndex) { MasterAlign.exposureModeKey(styleIndex) }
    val alignKey = remember(styleIndex) { MasterAlign.alignKey(styleIndex) }
    val offsetParam = remember(styleIndex) { MasterAlign.offsetParam(styleIndex) }
    val canAlign = remember(lookId) { MasterAlign.covered(lookId) }
    var storedExpMode by remember(modeKey) { mutableIntStateOf(store.getInt(modeKey)) }
    val effectiveExpMode = if (canAlign) storedExpMode else MasterAlign.MODE_OFFSET
    UiGroup(
        title = "曝光补偿",
        footer = if (!canAlign) "当前风格未收录对齐数据，仅支持手动偏移。" else null,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            CouiSegmentedBar(
                labels = listOf("偏移量", "对齐原厂"),
                selectedIndex = if (effectiveExpMode == MasterAlign.MODE_ALIGN) 1 else 0,
                enabled = canAlign,
                onSelected = { idx ->
                    val next = if (idx == 1) MasterAlign.MODE_ALIGN else MasterAlign.MODE_OFFSET
                    storedExpMode = next
                    store.setInt(modeKey, next)
                    onInteract()
                },
            )
        }
        UiDivider()
        if (effectiveExpMode == MasterAlign.MODE_OFFSET) {
            CouiSettingParam(
                store = store,
                param = offsetParam,
                revision = revision,
                enabled = true,
                onChanged = onInteract,
            )
        } else {
            val availableIndices = remember(lookId) {
                MasterAlign.LABELS.indices.filter { MasterAlign.available(lookId, it) }
            }
            var align by remember(alignKey, lookId) {
                val stored = store.getInt(alignKey)
                mutableIntStateOf(if (MasterAlign.available(lookId, stored)) stored else MasterAlign.NONE)
            }
            val menuLabels = remember(lookId) {
                availableIndices.map { MasterAlign.LABELS[it] }
            }
            val selectedPos = availableIndices.indexOf(align).coerceAtLeast(0)
            CouiMenuRow(
                title = "对齐目标",
                summary = MasterAlign.SUMMARIES.getOrNull(align),
                items = menuLabels,
                selectedIndex = selectedPos,
                onSelect = { pos ->
                    val target = availableIndices[pos]
                    align = target
                    store.setInt(alignKey, target)
                    onInteract()
                },
            )
        }
    }
}

@Composable
internal fun LeicaKelvinSliderRow(
    store: SettingsStore,
    param: MasterStyle.Param,
    revision: Int,
    onInteract: () -> Unit,
) {
    val maxIdx = LeicaWb.KELVIN_STEPS.lastIndex
    var rawValue by remember(param.key, revision) {
        mutableFloatStateOf(store.getInt(param.key).coerceIn(0, maxIdx).toFloat())
    }
    var dirty by remember(param.key, revision) { mutableStateOf(false) }
    val intIdx = rawValue.roundToInt().coerceIn(0, maxIdx)
    val latestIdx by rememberUpdatedState(intIdx)
    val latestDirty by rememberUpdatedState(dirty)
    DisposableEffect(store, param.key, revision) {
        onDispose {
            if (latestDirty) store.setInt(param.key, latestIdx)
        }
    }
    CouiSliderRow(
        title = param.title,
        valueLabel = param.display(intIdx),
        value = rawValue,
        valueRange = 0f..maxIdx.toFloat(),
        steps = maxIdx - 1,
        showTickMarks = false,
        summary = param.hint.takeIf { it.isNotEmpty() },
        resetLabel = if (intIdx != param.def) "恢复默认" else null,
        onReset = if (intIdx != param.def) {
            {
                dirty = false
                rawValue = param.def.toFloat()
                store.setInt(param.key, param.def)
                onInteract()
            }
        } else null,
        onValueChange = {
            rawValue = it.coerceIn(0f, maxIdx.toFloat())
            dirty = true
        },
        onValueChangeFinished = {
            dirty = false
            store.setInt(param.key, latestIdx)
            onInteract()
        },
    )
}

@Composable
internal fun WhitePointOffsetGroup(
    store: SettingsStore,
    styleIndex: Int,
    revision: Int,
    onInteract: () -> Unit,
) {
    val tempParam = remember(styleIndex) { MasterAlign.wbTempParam(styleIndex) }
    val tintParam = remember(styleIndex) { MasterAlign.wbTintParam(styleIndex) }
    var resetRev by remember(styleIndex) { mutableIntStateOf(0) }
    UiGroup(
        title = "白点偏移",
        headerActions = {
            UiInfoActionPill(text = "归零") {
                store.setInt(tempParam.key, 0)
                store.setInt(tintParam.key, 0)
                resetRev++
                onInteract()
            }
        },
        footer = "在色彩引擎内部做 Bradford 色度适应（±800 K 与青品偏移），不改变手机原生 AWB。",
    ) {
        CouiSettingParam(
            store = store,
            param = tempParam,
            revision = revision + resetRev,
            enabled = true,
            onChanged = onInteract,
        )
        UiDivider()
        CouiSettingParam(
            store = store,
            param = tintParam,
            revision = revision + resetRev,
            enabled = true,
            onChanged = onInteract,
        )
    }
}

@Composable
internal fun InactiveCategoryBanner(label: String, onActivate: () -> Unit) {
    UiGroup {
        UiInfoRow(
            title = label,
            summary = "点按下方任意项即自动启用",
            value = "立即启用",
            valueColor = CouiTheme.colorScheme.accentOnSurface,
            onClick = onActivate,
        )
    }
}

/** "ARRI LOG · LogC3 · Film A", the imported LUT's name when one is chosen. */
