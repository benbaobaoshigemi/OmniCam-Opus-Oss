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

/** Sub-page for Tone Mapping (Darktable Sigmoid / Filmic / AgX). */
@Composable
internal fun ToneMapLookScreen(
    contentPadding: PaddingValues,
    nestedScroll: NestedScrollConnection,
    overscrollEffect: OverscrollEffect,
    listState: LazyListState = rememberLazyListState(),
    store: SettingsStore,
) {
    var activeLook by remember { mutableIntStateOf(store.getInt(ModuleSettings.MASTER_LOOK)) }
    var choiceRevision by remember { mutableIntStateOf(0) }
    var resetRevision by remember { mutableIntStateOf(0) }
    val selections = remember(store) { MasterStyle.IntLookup { key -> store.getInt(key) } }
    val style = MasterStyles.byStoredId(STYLE_DARKTABLE)
    val parameters = remember(choiceRevision) { style.params(selections) }

    fun activateToneMap() {
        activeLook = STYLE_DARKTABLE
        store.setInt(ModuleSettings.MASTER_LOOK, STYLE_DARKTABLE)
        choiceRevision++
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().nestedScroll(nestedScroll),
        contentPadding = contentPadding,
        overscrollEffect = overscrollEffect,
    ) {
        if (activeLook != STYLE_DARKTABLE) {
            item(key = "activate_hint") {
                InactiveCategoryBanner(
                    label = "当前大师引擎未选中色调映射",
                    onActivate = { activateToneMap() },
                )
            }
        }
        style.choices().forEachIndexed { pos, choice ->
            item(key = "tonemap_choice_$pos") {
                var selected by remember(choice.key) { mutableIntStateOf(store.getInt(choice.key)) }
                val effective = if (choice.offered(selected, selections)) selected else 0
                UiGroup(title = choice.title) {
                    choice.labels.indices.forEachIndexed { idx, optIdx ->
                        CouiRadioRow(
                            title = choice.label(optIdx, selections),
                            summary = choice.summaries?.getOrNull(optIdx)?.takeIf { it.isNotBlank() },
                            selected = effective == optIdx && activeLook == STYLE_DARKTABLE,
                            onClick = {
                                activateToneMap()
                                selected = optIdx
                                store.setInt(choice.key, optIdx)
                                choiceRevision++
                            },
                        )
                        if (idx < choice.labels.lastIndex) UiDivider()
                    }
                }
            }
        }
        if (parameters.isNotEmpty()) {
            item(key = "tonemap_params") {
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
        item(key = "tonemap_exposure") {
            val lookId = remember(choiceRevision) { style.lookId(selections) }
            ExposureCompensationGroup(
                store = store,
                styleIndex = STYLE_DARKTABLE,
                lookId = lookId,
                revision = choiceRevision,
                onInteract = { activateToneMap() },
            )
        }
        item(key = "tonemap_white_point") {
            WhitePointOffsetGroup(
                store = store,
                styleIndex = STYLE_DARKTABLE,
                revision = choiceRevision,
                onInteract = { activateToneMap() },
            )
        }
        item(key = "tonemap_optical_vignette") {
            OpticalVignetteEngineGroup(
                store = store,
                styleIndex = STYLE_DARKTABLE,
                onInteract = { activateToneMap() },
            )
        }
        item(key = "bottom_space") {
            Spacer(Modifier.height(16.dp))
        }
    }
}
