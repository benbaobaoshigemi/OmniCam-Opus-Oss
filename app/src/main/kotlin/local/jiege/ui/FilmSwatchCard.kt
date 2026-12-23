package local.jiege.ui

import android.content.Context
import android.content.res.AssetManager
import android.graphics.BlendMode as AndroidBlendMode
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.itos.coui.backdrop.CouiBackdrop
import com.itos.coui.backdrop.couiBackdrop
import com.itos.coui.backdrop.rememberCouiBackdrop
import com.itos.coui.chip.ChipTabRow
import com.itos.coui.chip.CouiChipTabItem
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.CouiDialogMaterial
import com.itos.coui.dialog.Dialog
import com.itos.coui.effect.CouiFloatingMaterial
import com.itos.coui.effect.CouiFloatingRenderer
import com.itos.coui.effect.CouiFloatingShadow
import com.itos.coui.effect.CouiFloatingSurface
import com.itos.coui.effect.LocalCouiContourGlowEnabled
import com.itos.coui.effect.SpotlightPreset
import com.itos.coui.effect.couiButtonFeedback
import com.itos.coui.effect.couiFloatingPair
import com.itos.coui.effect.couiFloatingSurface
import com.itos.coui.effect.couiNavigationFeedback
import com.itos.coui.effect.rememberCouiSpotlight
import com.itos.coui.icons.CouiIcons
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Footer
import com.itos.coui.layout.Item
import com.itos.coui.menu.CouiMenuDefaults
import com.itos.coui.menu.rememberCouiWindowBackdrop
import com.itos.coui.motion.CouiPressMotion
import com.itos.coui.motion.CouiTouchMotion
import com.itos.coui.motion.couiPressMotion
import com.itos.coui.motion.couiTouchMotion
import com.itos.coui.motion.rememberCouiPressMotion
import com.itos.coui.motion.rememberCouiTouchMotion
import com.itos.coui.radiobutton.RadioButton
import com.itos.coui.scroll.couiVerticalScroll
import com.itos.coui.scroll.rememberCouiOverscrollEffect
import com.itos.coui.segmentbutton.SegmentedControl
import com.itos.coui.shape.CouiCapsuleShape
import com.itos.coui.shape.CouiShape
import com.itos.coui.slider.Slider
import com.itos.coui.switch.Switch
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.theme.CouiTheme
import com.itos.coui.theme.LocalCouiContentColor
import com.itos.coui.theme.LocalCouiTextStyle
import com.itos.coui.topappbar.CouiTopAppBarButtonDefaults
import com.itos.coui.topappbar.TopAppBarButton
import com.itos.coui.topappbar.TopAppBarSurface
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import local.jiege.settings.FilmChartNative
import local.jiege.settings.FilmStyle
import local.jiege.settings.HncsStyle
import local.jiege.settings.LeicaWb
import local.jiege.settings.LogStyle
import local.jiege.settings.MasterAlign
import local.jiege.settings.MasterStyle
import local.jiege.settings.MasterStyles
import local.jiege.settings.ModuleSettings
import local.jiege.settings.NikonRecipes
import local.jiege.settings.NikonStyle

/** Colour-by-luminance swatch matrix shown inside [CouiInfoDialog]. */
internal data class FilmSwatchCardData(
    val topText: String,
    val bottomText: String,
    val refColors: List<Color>,
    val filmColors: List<Color>,
    val cols: Int = 11,
    val rows: Int = 9,
)


@Composable
internal fun FilmSwatchCard(card: FilmSwatchCardData) {
    val scheme = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val shape = CouiShape(21.dp)
    val cardBg = if (dark) Color(0xFF28282C) else Color(0xFFF3F4F6)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(cardBg, shape),
    ) {
        UiText(
            text = card.topText,
            kind = CouiTextKind.ItemSummary,
            color = scheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
        )
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(card.cols.toFloat() / card.rows.toFloat())
                .clipToBounds(),
        ) {
            val triPath = Path()
            val total = minOf(card.refColors.size, card.filmColors.size, card.cols * card.rows)
            for (i in 0 until total) {
                val r = i / card.cols
                val c = i % card.cols
                val x0 = c * size.width / card.cols
                val y0 = r * size.height / card.rows
                val x1 = (c + 1) * size.width / card.cols
                val y1 = (r + 1) * size.height / card.rows
                drawRect(
                    color = card.refColors[i],
                    topLeft = Offset(x0, y0),
                    size = Size((x1 - x0) + 0.5f, (y1 - y0) + 0.5f),
                )
                triPath.reset()
                triPath.moveTo(x1, y0)
                triPath.lineTo(x1, y1)
                triPath.lineTo(x0, y1)
                triPath.close()
                drawPath(path = triPath, color = card.filmColors[i])
            }
        }
        UiText(
            text = card.bottomText,
            kind = CouiTextKind.GroupFooter,
            color = scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}


internal fun buildFilmSwatchCard(
    assets: AssetManager,
    style: MasterStyle,
    filmChoice: MasterStyle.Choice,
    filmIdx: Int,
    isSelectedFilm: Boolean,
    selections: MasterStyle.IntLookup,
    store: SettingsStore,
): FilmSwatchCardData? {
    val lookup = if (isSelectedFilm) {
        selections
    } else {
        MasterStyle.IntLookup { key ->
            if (key == filmChoice.key) filmIdx else ModuleSettings.defaultInt(key)
        }
    }
    val lookId = style.lookId(lookup)
    val params = HashMap<String, Float>(style.settings(lookup))
    val activeParams = style.params(lookup)
    for (p in activeParams) {
        val clamped = lookup.get(p.key).coerceIn(p.min, p.max)
        params[p.id] = clamped.toFloat() / p.scale.toFloat()
    }
    val ev = if (isSelectedFilm) {
        MasterAlign.evFor(
            lookId,
            store.getInt(MasterAlign.exposureModeKey(STYLE_FILM)),
            store.getInt(MasterAlign.exposureKey(STYLE_FILM)),
            store.getInt(MasterAlign.alignKey(STYLE_FILM)),
        )
    } else {
        0f
    }
    if (ev != 0f) params["exposure"] = ev
    if (isSelectedFilm) {
        val wbTemp = store.getInt(MasterAlign.wbTempKey(STYLE_FILM)).coerceIn(-800, 800)
        val wbTint = store.getInt(MasterAlign.wbTintKey(STYLE_FILM)).coerceIn(-50, 50)
        if (wbTemp != 0) params["wb_temp"] = wbTemp.toFloat()
        if (wbTint != 0) params["wb_tint"] = wbTint.toFloat()
    }

    val out = FloatArray(FilmChartNative.OUT_FLOATS)
    if (!FilmChartNative.render(assets, lookId, params, out)) return null

    val refColors = ArrayList<Color>(FilmChartNative.PATCHES)
    val filmColors = ArrayList<Color>(FilmChartNative.PATCHES)
    val filmOffset = FilmChartNative.PATCHES * 3
    for (i in 0 until FilmChartNative.PATCHES) {
        val rOff = i * 3
        refColors.add(
            Color(
                red = out[rOff].coerceIn(0f, 1f),
                green = out[rOff + 1].coerceIn(0f, 1f),
                blue = out[rOff + 2].coerceIn(0f, 1f),
                alpha = 1f,
                colorSpace = ColorSpaces.DisplayP3,
            ),
        )
        val fOff = filmOffset + rOff
        filmColors.add(
            Color(
                red = out[fOff].coerceIn(0f, 1f),
                green = out[fOff + 1].coerceIn(0f, 1f),
                blue = out[fOff + 2].coerceIn(0f, 1f),
                alpha = 1f,
                colorSpace = ColorSpaces.DisplayP3,
            ),
        )
    }

    val choices = style.choices()
    val finishChoice = choices.getOrNull(2)
    val pushChoice = choices.getOrNull(1)
    val finishLabel = finishChoice?.let { ch ->
        val raw = lookup.get(ch.key)
        val eff = if (ch.offered(raw, lookup)) raw else 0
        ch.label(eff, lookup)
            .removeSuffix("（原配）")
            .replace("Kodak ", "")
            .replace("Fujifilm ", "")
    }.orEmpty()
    val pushLabel = pushChoice?.takeIf { it.visible.test(lookup) }?.let { ch ->
        val raw = lookup.get(ch.key)
        val eff = if (ch.offered(raw, lookup)) raw else 0
        if (eff == 0) null else ch.label(eff, lookup)
    }
    val topText = listOfNotNull(
        finishLabel.takeIf { it.isNotEmpty() },
        pushLabel,
    ).joinToString(" · ")

    val extraParts = ArrayList<String>()
    for (cIdx in 3 until choices.size) {
        val ch = choices[cIdx]
        if (!ch.visible.test(lookup)) continue
        val raw = lookup.get(ch.key)
        val eff = if (ch.offered(raw, lookup)) raw else 0
        if (eff != 0) {
            extraParts.add("${ch.title} ${ch.label(eff, lookup)}")
        }
    }
    if (ev != 0f) {
        extraParts.add(String.format(Locale.ROOT, "曝光 %+.2f EV", ev))
    }
    for (p in activeParams) {
        val v = lookup.get(p.key).coerceIn(p.min, p.max)
        if (v != p.def) {
            val formatted = if (p.scale == 1 || p.unit == "%") {
                "$v${p.unit}"
            } else {
                String.format(Locale.ROOT, "%.2f", v / p.scale.toFloat()) + p.unit
            }
            extraParts.add("${p.title.replace("多留", "")} $formatted")
        }
    }

    return FilmSwatchCardData(
        topText = topText.ifEmpty { "默认预设" },
        bottomText = if (extraParts.isNotEmpty()) extraParts.joinToString(" · ") else "左上原色 · 右下过片",
        refColors = refColors,
        filmColors = filmColors,
        cols = FilmChartNative.COLS,
        rows = FilmChartNative.ROWS,
    )
}
