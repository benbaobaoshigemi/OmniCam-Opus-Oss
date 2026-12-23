package local.jiege.ui

import local.jiege.catalog.MasterLookCatalog

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.layout.PaddingValues
import local.jiege.settings.MasterFilterStore
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import local.jiege.settings.ModuleSettings
import local.jiege.settings.NikonRecipes
import local.jiege.settings.NikonStyle

@Composable
internal fun NikonScreen(
    padding: PaddingValues,
    scroll: NestedScrollConnection,
    overscroll: OverscrollEffect,
    state: LazyListState,
    store: SettingsStore,
    actions: LogLookActions,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val recipes = remember(context) { NikonRecipes(MasterFilters.directory(context)) }
    var importRevision by remember { mutableIntStateOf(0) }
    var chip by remember { mutableIntStateOf(FilterChip.ALL.ordinal) }
    var segment by remember { mutableIntStateOf(0) }
    val filters = remember(context, importRevision) {
        val dir = MasterFilters.directory(context)
        MasterFilterStore(dir) {
            MasterLookCatalog(mapOf(ModuleSettings.MASTER_LOOK to NikonStyle.INDEX), dir).filters
        }
    }
    var active by remember { mutableStateOf(store.getInt(ModuleSettings.MASTER_LOOK) == NikonStyle.INDEX) }
    var pick by remember { mutableIntStateOf(store.getInt(NikonStyle.PICK)) }
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(store) {
        val stop = store.observe { pick = store.getInt(NikonStyle.PICK) }
        onDispose { stop() }
    }
    fun choose(value: Int) {
        store.setInt(NikonStyle.PICK, value)
        store.setInt(ModuleSettings.MASTER_LOOK, NikonStyle.INDEX)
        active = true
        pick = value
        revision++
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            val results = withContext(Dispatchers.IO) {
                uris.map { uri ->
                    runCatching {
                        val data = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: error("无法读取文件")
                        recipes.add(data)
                    }
                }
            }
            val ids = results.mapNotNull { it.getOrNull() }
            if (ids.isNotEmpty()) {
                importRevision++
                segment = 0
                chip = FilterChip.ALL.ordinal
                choose(-ids.first())
                withContext(Dispatchers.IO) { AppRestart.stopCamera() }
            }
            val error = results.firstNotNullOfOrNull { it.exceptionOrNull() }
            val text = "已导入 ${ids.size} 个配方" + if (error == null) "" else "，${results.size-ids.size} 个失败：${error.message}"
            Toast.makeText(context, text, Toast.LENGTH_LONG).show()
        }
    }
    LaunchedEffect(actions.importTrigger) {
        if (actions.importTrigger > 0) {
            actions.importTrigger = 0
            launcher.launch(arrayOf("*/*"))
        }
    }
    MasterFilterScreen(
        contentPadding = padding,
        nestedScroll = scroll,
        overscrollEffect = overscroll,
        listState = state,
        segment = segment,
        onSegmentChange = { segment = it },
        chipOrdinal = chip,
        onChipOrdinalChange = { chip = it },
        settings = store,
        actions = remember { FilterScreenActions() },
        engineStore = filters,
        selectedId = if (active) NikonStyle.filterId(pick) else null,
        onSelectFilter = { id ->
            val imported = NikonRecipes.importId(id)
            if (imported > 0) choose(-imported)
            else NikonStyle.IDS.indices.firstOrNull { NikonStyle.filterId(it) == id }?.let { choose(it) }
        },
    ) {
        if (!active) item { InactiveCategoryBanner("当前大师引擎未选中尼康云创") { choose(pick) } }
        item { ExposureCompensationGroup(store = store, styleIndex = NikonStyle.INDEX, lookId = "nikon_z8", revision = revision, onInteract = { choose(pick) }) }
        item { WhitePointOffsetGroup(store = store, styleIndex = NikonStyle.INDEX, revision = revision, onInteract = { choose(pick) }) }
        item { OpticalVignetteEngineGroup(store = store, styleIndex = NikonStyle.INDEX, onInteract = { choose(pick) }) }
    }
}
