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

private val SPATIAL_CHOICE_KEYS = setOf(
    "master_look_grain",
    "master_look_halation",
    "master_look_frame",
    "master_look_boost",
)

private val EMULSION_PARAM_KEYS = setOf(
    "master_film_age",
    "master_film_preflash",
    "master_film_bleach",
    "master_film_dir",
)

private const val CC_FILTER_GROUP = "CC补偿"

private data class CcFilterChannel(val suffix: Char, val label: String)

private val CC_FILTER_CHANNELS = listOf(
    CcFilterChannel('r', "红色"),
    CcFilterChannel('g', "绿色"),
    CcFilterChannel('b', "蓝色"),
    CcFilterChannel('c', "青色"),
    CcFilterChannel('m', "品红"),
    CcFilterChannel('y', "黄色"),
)

private val CC_FILTER_DENSITIES = listOf("05", "10", "20", "30", "40", "50")

@Composable
private fun FilmParamGroupCard(
    title: String,
    store: SettingsStore,
    params: List<MasterStyle.Param>,
    revision: Int,
    onReset: () -> Unit,
    onShowInfo: (InfoGuideEntry) -> Unit,
) {
    UiGroup(
        title = title,
        headerActions = {
            UiInfoActionPill(text = "恢复默认", onClick = onReset)
        },
    ) {
        params.forEachIndexed { idx, param ->
            val paramInfo = FilmGuide.param(param.key)
            CouiSettingParam(
                store = store,
                param = param,
                revision = revision,
                onInfoClick = paramInfo?.let { info -> { onShowInfo(info) } },
            )
            if (idx < params.lastIndex) UiDivider()
        }
    }
}

/** Sub-page for Film simulation: inline group chips + film radios + expanded process cards + darkroom sliders. */
@Composable
internal fun FilmLookScreen(
    contentPadding: PaddingValues,
    nestedScroll: NestedScrollConnection,
    overscrollEffect: OverscrollEffect,
    listState: LazyListState = rememberLazyListState(),
    store: SettingsStore,
) {
    val style = MasterStyles.byStoredId(STYLE_FILM)
    val context = LocalContext.current
    val selections = remember(store) { MasterStyle.IntLookup { key -> store.getInt(key) } }
    var activeLook by remember { mutableIntStateOf(store.getInt(ModuleSettings.MASTER_LOOK)) }
    var choiceRevision by remember { mutableIntStateOf(0) }
    var resetRevision by remember { mutableIntStateOf(0) }
    var activeInfo by remember { mutableStateOf<InfoGuideEntry?>(null) }

    val choices = style.choices()
    val filmChoice = choices.firstOrNull()
    val filterChoice = choices.firstOrNull { it.key == "master_look_filter" }
    val spatialChoices = choices.filter { it.key in SPATIAL_CHOICE_KEYS }
    val processChoices = choices.drop(1).filter {
        it.key != "master_look_filter" && it.key !in SPATIAL_CHOICE_KEYS
    }
    var selectedFilm by remember(filmChoice?.key) { mutableIntStateOf(filmChoice?.let { store.getInt(it.key) } ?: 0) }
    val safeFilm = if (filmChoice != null && filmChoice.offered(selectedFilm, selections)) selectedFilm else 0
    val filmGroups = remember(filmChoice?.key) {
        (filmChoice?.summaries?.distinct()?.filter { it.isNotBlank() }).orEmpty()
    }
    var selectedGroup by rememberSaveable(filmChoice?.key) {
        mutableStateOf(filmChoice?.summaries?.getOrNull(safeFilm) ?: filmGroups.firstOrNull().orEmpty())
    }
    val matchingFilmIndices = remember(filmChoice?.key, selectedGroup, choiceRevision) {
        if (filmChoice == null) emptyList()
        else filmChoice.labels.indices.filter { idx ->
            filmChoice.offered(idx, selections) &&
                (selectedGroup.isEmpty() || filmChoice.summaries?.getOrNull(idx) == selectedGroup)
        }
    }

    fun activateFilm() {
        activeLook = STYLE_FILM
        store.setInt(ModuleSettings.MASTER_LOOK, STYLE_FILM)
        choiceRevision++
    }

    val visibleProcesses = remember(choiceRevision) {
        processChoices.filter { it.visible.test(selections) }
    }
    val visibleSpatial = remember(choiceRevision) {
        spatialChoices.filter { it.visible.test(selections) }
    }
    val parameters = remember(choiceRevision) {
        style.params(selections)
    }
    val emulsionParams = remember(parameters) {
        parameters.filter { it.key in EMULSION_PARAM_KEYS }
    }
    val darkroomParams = remember(parameters) {
        parameters.filter { it.key !in EMULSION_PARAM_KEYS }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().nestedScroll(nestedScroll),
        contentPadding = contentPadding,
        overscrollEffect = overscrollEffect,
    ) {
        if (activeLook != STYLE_FILM) {
            item(key = "activate_hint") {
                InactiveCategoryBanner(
                    label = "当前大师引擎未选中胶片",
                    onActivate = { activateFilm() },
                )
            }
        }
        if (filmChoice != null) {
            if (filmGroups.isNotEmpty()) {
                item(key = "film_chips") {
                    Spacer(Modifier.height(10.dp))
                    CouiChipFilterBar(
                        items = filmGroups.map { CouiChipTabItem(key = it, label = it) },
                        selectedKey = selectedGroup,
                        onSelectedKeyChange = { selectedGroup = it as String },
                    )
                }
            }
            item(key = "film_card") {
                val activeFilmName = filmChoice.label(safeFilm, selections)
                UiGroup(
                    title = "胶卷",
                    footer = if (safeFilm !in matchingFilmIndices) "当前使用：$activeFilmName" else null,
                ) {
                    matchingFilmIndices.forEachIndexed { pos, idx ->
                        val filmId = filmChoice.ids[idx]
                        val filmLabel = filmChoice.label(idx, selections)
                        val filmInfo = FilmGuide.film(filmId, filmLabel)
                        CouiRadioRow(
                            title = filmLabel,
                            selected = idx == safeFilm && activeLook == STYLE_FILM,
                            trailingExtra = filmInfo?.let { info ->
                                {
                                    CouiInfoIconButton("了解 $filmLabel") {
                                        val card = buildFilmSwatchCard(
                                            assets = context.assets,
                                            style = style,
                                            filmChoice = filmChoice,
                                            filmIdx = idx,
                                            isSelectedFilm = idx == safeFilm,
                                            selections = selections,
                                            store = store,
                                        )
                                        activeInfo = if (card != null) info.copy(supplement = InfoGuideSupplement("色卡", "简介") { FilmSwatchCard(card) }) else info
                                    }
                                }
                            },
                            onClick = {
                                activateFilm()
                                selectedFilm = idx
                                store.setInt(filmChoice.key, idx)
                                choiceRevision++
                            },
                        )
                        if (pos < matchingFilmIndices.lastIndex) UiDivider()
                    }
                }
            }
        }
        if (filterChoice != null) {
            item(key = "film_filter_card") {
                val storedFilter = run {
                    choiceRevision
                    store.getInt(filterChoice.key)
                }
                val effectiveFilter = if (storedFilter in filterChoice.labels.indices && filterChoice.offered(storedFilter, selections)) storedFilter else 0
                val filterGroups = remember(filterChoice.key) {
                    filterChoice.summaries?.distinct()?.filter { it.isNotBlank() }.orEmpty()
                }
                val activeFilterGroup = filterChoice.summaries?.getOrNull(effectiveFilter) ?: filterGroups.firstOrNull().orEmpty()
                val groupInfo = FilmGuide.choiceGroup(filterChoice.key)
                UiGroup(
                    title = filterChoice.title,
                    headerActions = {
                        if (groupInfo != null) {
                            CouiInfoIconButton("了解 ${filterChoice.title}") { activeInfo = groupInfo }
                        }
                    },
                ) {
                    CouiMenuRow(
                        title = "滤镜分类",
                        items = filterGroups,
                        selectedIndex = filterGroups.indexOf(activeFilterGroup).coerceAtLeast(0),
                        onSelect = { groupPos ->
                            val targetGroup = filterGroups.getOrNull(groupPos) ?: return@CouiMenuRow
                            val nextIdx = filterChoice.labels.indices.firstOrNull {
                                filterChoice.summaries?.getOrNull(it) == targetGroup && filterChoice.offered(it, selections)
                            } ?: 0
                            activateFilm()
                            store.setInt(filterChoice.key, nextIdx)
                            choiceRevision++
                        },
                    )
                    if (activeFilterGroup == CC_FILTER_GROUP) {
                        val currentId = filterChoice.ids.getOrNull(effectiveFilter).orEmpty()
                        val channelIdx = CC_FILTER_CHANNELS
                            .indexOfFirst { currentId.endsWith(it.suffix) }
                            .coerceAtLeast(0)
                        val densityIdx = CC_FILTER_DENSITIES
                            .indexOfFirst { d -> currentId.startsWith("cc$d") }
                            .coerceIn(0, CC_FILTER_DENSITIES.lastIndex)
                        val activeChannel = CC_FILTER_CHANNELS[channelIdx]
                        var sliderStep by remember(effectiveFilter, choiceRevision) {
                            mutableFloatStateOf(densityIdx.toFloat())
                        }
                        var dirty by remember(filterChoice.key) { mutableStateOf(false) }
                        val clampedStep = sliderStep.roundToInt().coerceIn(0, CC_FILTER_DENSITIES.lastIndex)
                        val previewId = "cc${CC_FILTER_DENSITIES[clampedStep]}${activeChannel.suffix}"
                        val previewIdx = filterChoice.ids.indexOf(previewId).let {
                            if (it >= 0) it else effectiveFilter
                        }
                        val latestPreviewIdx by rememberUpdatedState(previewIdx)
                        val latestDirty by rememberUpdatedState(dirty)
                        DisposableEffect(store, filterChoice.key) {
                            onDispose {
                                if (latestDirty) store.setInt(filterChoice.key, latestPreviewIdx)
                            }
                        }
                        UiDivider()
                        CouiMenuRow(
                            title = "补偿色彩",
                            items = CC_FILTER_CHANNELS.map { it.label },
                            selectedIndex = channelIdx,
                            onSelect = { nextCh ->
                                val nextChannel = CC_FILTER_CHANNELS.getOrNull(nextCh) ?: return@CouiMenuRow
                                val targetId = "cc${CC_FILTER_DENSITIES[clampedStep]}${nextChannel.suffix}"
                                val nextIdx = filterChoice.ids.indexOf(targetId).takeIf { it >= 0 } ?: return@CouiMenuRow
                                dirty = false
                                activateFilm()
                                store.setInt(filterChoice.key, nextIdx)
                                choiceRevision++
                            },
                        )
                        UiDivider()
                        CouiSliderRow(
                            title = "补偿浓度",
                            valueLabel = filterChoice.label(previewIdx, selections),
                            value = sliderStep,
                            valueRange = 0f..CC_FILTER_DENSITIES.lastIndex.toFloat(),
                            steps = CC_FILTER_DENSITIES.size - 2,
                            showTickMarks = true,
                            summary = FilmStyle.filterSummary(previewIdx).takeIf { it.isNotBlank() },
                            onValueChange = { next ->
                                sliderStep = next.coerceIn(0f, CC_FILTER_DENSITIES.lastIndex.toFloat())
                                dirty = true
                            },
                            onValueChangeFinished = {
                                dirty = false
                                activateFilm()
                                store.setInt(filterChoice.key, latestPreviewIdx)
                                choiceRevision++
                            },
                        )
                    } else if (effectiveFilter > 0 || activeFilterGroup != filterGroups.firstOrNull()) {
                        val groupIndices = remember(filterChoice.key, activeFilterGroup, choiceRevision) {
                            filterChoice.labels.indices.filter {
                                filterChoice.summaries?.getOrNull(it) == activeFilterGroup && filterChoice.offered(it, selections)
                            }
                        }
                        if (groupIndices.isNotEmpty()) {
                            UiDivider()
                            CouiMenuRow(
                                title = "滤镜型号",
                                summary = FilmStyle.filterSummary(effectiveFilter).takeIf { it.isNotBlank() },
                                items = groupIndices.map { filterChoice.label(it, selections) },
                                selectedIndex = groupIndices.indexOf(effectiveFilter).coerceAtLeast(0),
                                onSelect = { pos ->
                                    val nextIdx = groupIndices.getOrNull(pos) ?: return@CouiMenuRow
                                    activateFilm()
                                    store.setInt(filterChoice.key, nextIdx)
                                    choiceRevision++
                                },
                            )
                        }
                    }
                }
            }
        }
        visibleProcesses.forEach { choice ->
            item(key = "film_process_${choice.key}") {
                var stored by remember(choice.key) { mutableIntStateOf(store.getInt(choice.key)) }
                val offered = remember(choice.key, choiceRevision, safeFilm) {
                    val raw = choice.labels.indices.filter { choice.offered(it, selections) }
                    if (choice.key == "master_look_push") {
                        raw.sortedWith(compareBy<Int> { if (it == 0) 0 else 1 }.thenBy { FilmStyle.pushStopsAt(it) })
                    } else {
                        raw
                    }
                }
                val effective = if (choice.offered(stored, selections)) stored else 0
                val groupInfo = FilmGuide.choiceGroup(choice.key)
                val isFinishChoice = choice.key == "master_look_finish"
                val isPushChoice = choice.key == "master_look_push"
                val isReflectionFilm = isFinishChoice && offered.size == 1
                val isPositiveFinish = isFinishChoice && offered.none { it == 1 }
                val currentFilmId = filmChoice?.ids?.getOrNull(safeFilm).orEmpty()
                val currentFilmIsPositive = filmChoice != null && FilmStyle.isPositive(safeFilm)
                UiGroup(
                    title = choice.title,
                    headerActions = {
                        if (groupInfo != null) {
                            CouiInfoIconButton("了解 ${choice.title}") { activeInfo = groupInfo }
                        }
                    },
                ) {
                    offered.forEachIndexed { idx, optIdx ->
                        val isDefaultFinish = isFinishChoice && optIdx == 0
                        val isDefaultLight = choice.key == "master_look_light" && optIdx == 0
                        val rowTitle = when {
                            isDefaultFinish || isDefaultLight -> "默认"
                            else -> choice.label(optIdx, selections)
                        }
                        val rowSummary = when {
                            isDefaultFinish -> choice.label(0, selections).removeSuffix("（原配）")
                            isPushChoice -> FilmGuide.pushSummary(choice.ids[optIdx], currentFilmIsPositive)
                            else -> choice.summaries?.getOrNull(optIdx)
                        }?.takeIf { it.isNotBlank() }
                        val rowInfo = when {
                            isFinishChoice -> FilmGuide.finishOption(
                                finishId = choice.ids[optIdx],
                                resolvedLabel = choice.label(optIdx, selections),
                                isPositiveFilm = isPositiveFinish,
                                isReflectionFilm = isReflectionFilm,
                            )
                            isPushChoice -> FilmGuide.pushOption(
                                pushId = choice.ids[optIdx],
                                resolvedLabel = rowTitle,
                                filmId = currentFilmId,
                                isPositiveFilm = currentFilmIsPositive,
                            )
                            else -> null
                        }
                        CouiRadioRow(
                            title = rowTitle,
                            summary = rowSummary,
                            selected = effective == optIdx && activeLook == STYLE_FILM,
                            trailingExtra = rowInfo?.let { info ->
                                {
                                    CouiInfoIconButton("了解 $rowTitle") { activeInfo = info }
                                }
                            },
                            onClick = {
                                activateFilm()
                                stored = optIdx
                                store.setInt(choice.key, optIdx)
                                choiceRevision++
                            },
                        )
                        if (idx < offered.lastIndex) UiDivider()
                    }
                }
            }
        }
        if (visibleSpatial.isNotEmpty()) {
            item(key = "spatial_card") {
                UiGroup(
                    title = "颗粒与光晕",
                    headerActions = {
                        CouiInfoIconButton("了解 颗粒与光晕") {
                            activeInfo = FilmGuide.spatialOverview()
                        }
                    },
                ) {
                    visibleSpatial.forEachIndexed { idx, choice ->
                        val stored = remember(choice.key, choiceRevision) { store.getInt(choice.key) }
                        val offered = remember(choice.key, choiceRevision, safeFilm) {
                            choice.labels.indices.filter { choice.offered(it, selections) }
                        }
                        val effective = if (choice.offered(stored, selections)) stored else 0
                        val selectedPos = offered.indexOf(effective).coerceAtLeast(0)
                        val offeredLabels = offered.map { choice.label(it, selections) }
                        val rowSummary = choice.summaries?.getOrNull(effective)?.takeIf { it.isNotBlank() }
                        CouiMenuRow(
                            title = choice.title,
                            summary = rowSummary,
                            items = offeredLabels,
                            selectedIndex = selectedPos,
                            onSelect = { pos ->
                                val nextIdx = offered.getOrNull(pos) ?: return@CouiMenuRow
                                activateFilm()
                                store.setInt(choice.key, nextIdx)
                                choiceRevision++
                            },
                        )
                        if (idx < visibleSpatial.lastIndex) UiDivider()
                    }
                }
            }
        }
        if (emulsionParams.isNotEmpty()) {
            item(key = "emulsion_params_card") {
                FilmParamGroupCard(
                    title = "底片与显影",
                    store = store,
                    params = emulsionParams,
                    revision = resetRevision,
                    onReset = {
                        emulsionParams.forEach { store.setInt(it.key, it.def) }
                        resetRevision++
                    },
                    onShowInfo = { activeInfo = it },
                )
            }
        }
        if (darkroomParams.isNotEmpty()) {
            item(key = "darkroom_params_card") {
                FilmParamGroupCard(
                    title = "印相与暗房",
                    store = store,
                    params = darkroomParams,
                    revision = resetRevision,
                    onReset = {
                        darkroomParams.forEach { store.setInt(it.key, it.def) }
                        resetRevision++
                    },
                    onShowInfo = { activeInfo = it },
                )
            }
        }
        item(key = "film_exposure") {
            val lookId = remember(choiceRevision, safeFilm) { style.lookId(selections) }
            ExposureCompensationGroup(
                store = store,
                styleIndex = STYLE_FILM,
                lookId = lookId,
                revision = choiceRevision,
                onInteract = { activateFilm() },
            )
        }
        item(key = "film_white_point") {
            WhitePointOffsetGroup(
                store = store,
                styleIndex = STYLE_FILM,
                revision = choiceRevision,
                onInteract = { activateFilm() },
            )
        }
        item(key = "film_optical_vignette") {
            OpticalVignetteEngineGroup(
                store = store,
                styleIndex = STYLE_FILM,
                onInteract = { activateFilm() },
            )
        }
        item(key = "bottom_space") {
            Spacer(Modifier.height(16.dp))
        }
    }

    CouiInfoDialog(entry = activeInfo, onDismiss = { activeInfo = null })
}
