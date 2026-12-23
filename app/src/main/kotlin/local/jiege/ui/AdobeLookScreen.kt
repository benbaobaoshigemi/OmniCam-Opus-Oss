package local.jiege.ui

import local.jiege.catalog.cardOrder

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

/** Sub-page for Adobe (Basic + Fujifilm + Sigma + OM System + Sony). */
@Composable
internal fun AdobeLookScreen(
    contentPadding: PaddingValues,
    nestedScroll: NestedScrollConnection,
    overscrollEffect: OverscrollEffect,
    listState: LazyListState = rememberLazyListState(),
    store: SettingsStore,
) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE) }
    var activeLook by remember { mutableIntStateOf(store.getInt(ModuleSettings.MASTER_LOOK)) }
    var tabAdobe by remember {
        mutableIntStateOf(
            if (activeLook in ADOBE_INDICES) activeLook
            else prefs.getInt(PREF_LAST_ADOBE_STYLE, STYLE_BASIC).let { if (it in ADOBE_INDICES) it else STYLE_BASIC },
        )
    }
    var choiceRevision by remember { mutableIntStateOf(0) }
    var resetRevision by remember { mutableIntStateOf(0) }
    val selections = remember(store) { MasterStyle.IntLookup { key -> store.getInt(key) } }

    fun activateAdobe(idx: Int) {
        tabAdobe = idx
        activeLook = idx
        store.setInt(ModuleSettings.MASTER_LOOK, idx)
        prefs.edit().putInt(PREF_LAST_ADOBE_STYLE, idx).apply()
        choiceRevision++
    }

    val style = MasterStyles.byStoredId(tabAdobe)
    val segLabels = listOf("基础", "适马", "奥之心", "索尼")
    val segSelected = ADOBE_INDICES.indexOf(tabAdobe).coerceAtLeast(0)
    val parameters = remember(tabAdobe, choiceRevision) { style.params(selections) }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().nestedScroll(nestedScroll),
        contentPadding = contentPadding,
        overscrollEffect = overscrollEffect,
    ) {
        item(key = "adobe_seg") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = CouiPageDefaults.horizontalMargin)
                    .padding(top = 12.dp, bottom = 4.dp),
            ) {
                CouiSegmentedBar(
                    labels = segLabels,
                    selectedIndex = segSelected,
                    onSelected = { idx -> activateAdobe(ADOBE_INDICES[idx]) },
                )
            }
        }
        if (activeLook != tabAdobe) {
            item(key = "activate_hint") {
                InactiveCategoryBanner(
                    label = "当前大师引擎未选中${segLabels[segSelected]}",
                    onActivate = { activateAdobe(tabAdobe) },
                )
            }
        }
        style.choices().forEachIndexed { pos, choice ->
            val visible = run {
                choiceRevision
                choice.visible.test(selections)
            }
            if (visible) {
                item(key = "adobe_choice_${tabAdobe}_$pos") {
                    var selected by remember(choice.key) { mutableIntStateOf(store.getInt(choice.key)) }
                    val offered = remember(choice.key, choiceRevision) {
                        choice.cardOrder(selections)
                    }
                    val effective = if (choice.offered(selected, selections)) selected else 0
                    UiGroup(title = choice.title) {
                        offered.forEachIndexed { idx, optIdx ->
                            CouiRadioRow(
                                title = choice.label(optIdx, selections),
                                summary = choice.summaries?.getOrNull(optIdx)?.takeIf { it.isNotBlank() },
                                selected = effective == optIdx && activeLook == tabAdobe,
                                onClick = {
                                    activateAdobe(tabAdobe)
                                    selected = optIdx
                                    store.setInt(choice.key, optIdx)
                                    choiceRevision++
                                },
                            )
                            if (idx < offered.lastIndex) UiDivider()
                        }
                    }
                }
            }
        }
        if (parameters.isNotEmpty()) {
            item(key = "adobe_params") {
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
        item(key = "adobe_exposure") {
            val lookId = remember(tabAdobe, choiceRevision) { style.lookId(selections) }
            ExposureCompensationGroup(
                store = store,
                styleIndex = tabAdobe,
                lookId = lookId,
                revision = choiceRevision,
                onInteract = { activateAdobe(tabAdobe) },
            )
        }
        item(key = "adobe_white_point") {
            WhitePointOffsetGroup(
                store = store,
                styleIndex = tabAdobe,
                revision = choiceRevision,
                onInteract = { activateAdobe(tabAdobe) },
            )
        }
        item(key = "adobe_optical_vignette") {
            OpticalVignetteEngineGroup(
                store = store,
                styleIndex = tabAdobe,
                onInteract = { activateAdobe(tabAdobe) },
            )
        }
        item(key = "bottom_space") {
            Spacer(Modifier.height(16.dp))
        }
    }
}
