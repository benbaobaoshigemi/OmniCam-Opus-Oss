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

/** Sub-page for OPPO stock baseline selection. */
@Composable
internal fun OppoLookScreen(
    contentPadding: PaddingValues,
    nestedScroll: NestedScrollConnection,
    overscrollEffect: OverscrollEffect,
    listState: LazyListState = rememberLazyListState(),
    store: SettingsStore,
) {
    val style = MasterStyles.byStoredId(STYLE_OPPO)
    val selections = remember(store) { MasterStyle.IntLookup { key -> store.getInt(key) } }
    var activeLook by remember { mutableIntStateOf(store.getInt(ModuleSettings.MASTER_LOOK)) }
    val choice = style.choices().firstOrNull()
    var selected by remember(choice?.key) { mutableIntStateOf(choice?.let { store.getInt(it.key) } ?: 0) }

    fun activateOppo() {
        activeLook = STYLE_OPPO
        store.setInt(ModuleSettings.MASTER_LOOK, STYLE_OPPO)
        if (store.getInt(ModuleSettings.MASTER_LOOK_MODE) == MasterStyles.MODE_BLEND) {
            store.setInt(ModuleSettings.MASTER_LOOK_MODE, MasterStyles.MODE_REPLACE)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().nestedScroll(nestedScroll),
        contentPadding = contentPadding,
        overscrollEffect = overscrollEffect,
    ) {
        if (activeLook != STYLE_OPPO) {
            item(key = "activate_hint") {
                InactiveCategoryBanner(
                    label = "当前大师引擎未选中 OPPO",
                    onActivate = { activateOppo() },
                )
            }
        }
        if (choice != null) {
            item(key = "oppo_devices") {
                val offeredIndices = choice.labels.indices.filter { choice.offered(it, selections) }
                UiGroup(title = choice.title) {
                    offeredIndices.forEachIndexed { idx, labelIdx ->
                        CouiRadioRow(
                            title = choice.label(labelIdx, selections),
                            summary = choice.summaries?.getOrNull(labelIdx)?.takeIf { it.isNotBlank() },
                            selected = selected == labelIdx && activeLook == STYLE_OPPO,
                            onClick = {
                                activateOppo()
                                selected = labelIdx
                                store.setInt(choice.key, labelIdx)
                            },
                        )
                        if (idx < offeredIndices.lastIndex) UiDivider()
                    }
                }
            }
        }
        item(key = "oppo_optical_vignette") {
            OpticalVignetteEngineGroup(
                store = store,
                styleIndex = STYLE_OPPO,
                onInteract = { activateOppo() },
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** The camera brand the 数码相机 page opens on: the active engine when it is a camera, else the last one shown. */
