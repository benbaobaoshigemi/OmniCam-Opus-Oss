package local.jiege.ui

import android.graphics.BlendMode as AndroidBlendMode
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.TransformOrigin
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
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
import androidx.compose.foundation.text.BasicText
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
import androidx.compose.ui.input.pointer.PointerEvent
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
import local.jiege.settings.MasterStyle
import local.jiege.settings.ModuleSettings
import kotlin.math.abs
import kotlin.math.roundToInt

/** Tab descriptor for [OmniFloatingBar]. */
internal data class OmniTabItem(
    val title: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
)

@Composable
internal fun UiAppBarTitle(
    text: String,
    modifier: Modifier = Modifier,
) {
    val color = LocalCouiContentColor.current.takeOrElse { CouiTheme.colorScheme.onSurface }
    BasicText(
        text = text,
        modifier = modifier,
        style = LocalCouiTextStyle.current.copy(color = color),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Feature-owned content displayed in the same dialog alongside an explanation. */
internal data class InfoGuideSupplement(
    val openLabel: String,
    val closeLabel: String,
    val content: @Composable () -> Unit,
)

/** Structured explanation shown in [CouiInfoDialog]. */
internal data class InfoGuideEntry(
    val title: String,
    val badge: String? = null,
    val sections: List<Pair<String, String>>,
    val moreSections: List<Pair<String, String>> = emptyList(),
    val supplement: InfoGuideSupplement? = null,
)

@Composable
internal fun CouiInfoIconButton(
    contentDescription: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val scheme = CouiTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(30.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        UiIcon(
            imageVector = InfoIcon,
            tint = scheme.onSurfaceVariant.copy(alpha = 0.78f),
            modifier = Modifier.size(17.dp),
            contentDescription = contentDescription,
        )
    }
}

@Composable
internal fun rememberOmniDialogMaterial(
    dark: Boolean = CouiTheme.isDark,
): Pair<CouiDialogMaterial?, CouiBackdrop?> {
    val backdrop = rememberCouiWindowBackdrop()
    val material = if (CouiDialogDefaults.isMaterialSupported() && backdrop != null) {
        CouiDialogDefaults.material(dark)
    } else {
        null
    }
    return material to backdrop
}

@Composable
internal fun CouiInfoDialog(
    entry: InfoGuideEntry?,
    onDismiss: () -> Unit,
) {
    var retained by remember { mutableStateOf(entry) }
    var expanded by remember { mutableStateOf(false) }
    var showSupplement by remember { mutableStateOf(false) }
    var wasVisible by remember { mutableStateOf(false) }
    if (entry != null) {
        if (!wasVisible || entry != retained) {
            expanded = false
            showSupplement = false
        }
        retained = entry
        wasVisible = true
    } else {
        wasVisible = false
    }
    val shown = retained ?: return
    val scheme = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val dialogColors = CouiDialogDefaults.themeColors(dark)
    val hasMore = shown.moreSections.isNotEmpty()
    val supplement = shown.supplement
    val activeSections = if (hasMore && expanded) shown.moreSections else shown.sections
    val scrollState = androidx.compose.runtime.key(shown, expanded, showSupplement) { rememberScrollState() }
    Dialog(
        onDismissRequest = onDismiss,
        title = null,
        dark = dark,
        colors = dialogColors,
        visible = entry != null,
        dismissAction = when {
            supplement != null -> CouiDialogAction(
                text = if (showSupplement) supplement.closeLabel else supplement.openLabel,
                onClick = { showSupplement = !showSupplement },
            )
            hasMore && !expanded -> CouiDialogAction(
                text = "更多信息",
                onClick = { expanded = true },
            )
            else -> null
        },
        confirmAction = CouiDialogAction(
            text = "知道了",
            style = CouiDialogActionStyle.Primary,
            colors = CouiDialogDefaults.primaryActionColors(scheme.accent),
            onClick = onDismiss,
        ),
    ) {
        val compact = LocalConfiguration.current.fontScale > 1.15f
        val density = LocalDensity.current
        val defaultHeaderPx = with(density) { (CouiDialogDefaults.titleTop + 26.dp + CouiDialogDefaults.titleBottom).toPx().roundToInt() }
        var headerHeightPx by remember(shown.title) { mutableIntStateOf(defaultHeaderPx) }
        val headerHeightDp = with(density) { headerHeightPx.toDp() }
        val scrollBackdrop = rememberCouiBackdrop()

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 440.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .couiBackdrop(scrollBackdrop)
                    .background(dialogColors.surface),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(scrollState)
                        .padding(
                            start = CouiDialogDefaults.contentPadding,
                            top = headerHeightDp,
                            end = CouiDialogDefaults.contentPadding,
                            bottom = if (compact) 10.dp else CouiDialogDefaults.messageBottom,
                        ),
                    verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
                ) {
                    if (!showSupplement && !shown.badge.isNullOrBlank()) {
                        UiCaptionText(
                            text = shown.badge,
                            color = scheme.onSurfaceVariant,
                            fontSizeSp = 12f,
                            fontWeight = FontWeight.Normal,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (showSupplement && supplement != null) {
                        supplement.content()
                    } else {
                        activeSections.forEach { (heading, body) ->
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 4.dp),
                            ) {
                                if (heading.isNotBlank()) {
                                    UiCaptionText(
                                        text = heading,
                                        color = scheme.onSurface,
                                        fontSizeSp = 13f,
                                        fontWeight = FontWeight.SemiBold,
                                        textAlign = TextAlign.Start,
                                        maxLines = 2,
                                    )
                                }
                                UiText(
                                    text = body,
                                    kind = CouiTextKind.ItemSummary,
                                    color = scheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            TopAppBarSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .onSizeChanged { headerHeightPx = it.height },
                backdrop = scrollBackdrop,
                gradientColor = dialogColors.surface,
                dark = dark,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = CouiDialogDefaults.contentPadding,
                            top = CouiDialogDefaults.titleTop,
                            end = CouiDialogDefaults.contentPadding,
                            bottom = CouiDialogDefaults.titleBottom,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    UiText(
                        text = shown.title,
                        kind = CouiTextKind.TopBar,
                        color = dialogColors.title,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
internal fun UiInfoActionPill(
    text: String,
    onClick: () -> Unit,
) {
    val scheme = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val source = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .clip(CouiCapsuleShape)
            .background(scheme.accent.copy(alpha = if (dark) 0.22f else 0.12f))
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 3.dp),
    ) {
        UiCaptionText(
            text = text,
            color = scheme.accentOnSurface,
            fontSizeSp = 11f,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
internal fun UiText(
    text: String,
    kind: CouiTextKind,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val resolved = color.takeOrElse {
        LocalCouiContentColor.current.takeOrElse { CouiTheme.colorScheme.onSurface }
    }
    Text(
        modifier = modifier,
        text = text,
        kind = kind,
        color = resolved,
        textAlign = textAlign,
        maxLines = maxLines,
        overflow = overflow,
    )
}

@Composable
internal fun UiCaptionText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = CouiTheme.colorScheme.onSurfaceVariant,
    fontSizeSp: Float = 10f,
    fontWeight: FontWeight = FontWeight.Medium,
    textAlign: TextAlign = TextAlign.Center,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = LocalCouiTextStyle.current.copy(
            color = color,
            fontSize = fontSizeSp.sp,
            lineHeight = (fontSizeSp + 2f).sp,
            fontWeight = fontWeight,
            textAlign = textAlign,
        ),
        maxLines = maxLines,
        overflow = overflow,
    )
}

@Composable
internal fun UiIcon(
    imageVector: ImageVector,
    modifier: Modifier = Modifier,
    tint: Color = Color.Unspecified,
    contentDescription: String? = null,
) {
    val resolved = tint.takeOrElse {
        LocalCouiContentColor.current.takeOrElse { CouiTheme.colorScheme.onSurface }
    }
    Image(
        painter = rememberVectorPainter(imageVector),
        contentDescription = contentDescription,
        modifier = modifier,
        colorFilter = if (resolved == Color.Unspecified) null else ColorFilter.tint(resolved),
    )
}

internal val UiCardShape = CouiShape(24.dp, 2.5f)

@Composable
internal fun UiGroup(
    modifier: Modifier = Modifier,
    title: String? = null,
    footer: String? = null,
    headerActions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = CouiPageDefaults.themeColors()
    val topSpacing = if (title.isNullOrEmpty()) CouiPageDefaults.groupSpacing else CouiPageDefaults.categoryTopSpacing
    Column(modifier.fillMaxWidth().padding(top = topSpacing)) {
        if (!title.isNullOrEmpty()) UiGroupTitle(title, headerActions)
        Column(
            Modifier.padding(horizontal = CouiPageDefaults.horizontalMargin).fillMaxWidth()
                .clip(UiCardShape).background(colors.card),
            content = content,
        )
        if (!footer.isNullOrEmpty()) Footer(text = footer, color = colors.summary)
    }
}

@Composable
private fun UiGroupTitle(title: String, headerActions: @Composable RowScope.() -> Unit = {}) {
    val colors = CouiPageDefaults.themeColors()
    Row(
        Modifier.padding(horizontal = 32.dp, vertical = 8.dp).heightIn(min = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            kind = CouiTextKind.GroupTitle,
            color = colors.summary,
            modifier = Modifier.weight(1f).semantics { heading() },
            textAlign = TextAlign.Start,
        )
        headerActions()
    }
}

/**
 * A UiGroup whose rows are separate lazy items: the card is drawn row by row (the first rounds its top, the last its bottom).
 * A group of many rows (the imported LUTs) as one clipped Column is one layer taller than the GPU's texture limit (8192 px on
 * the PMA110), and the rows past that limit stop taking touches.
 */
internal fun androidx.compose.foundation.lazy.LazyListScope.uiGroupRows(
    key: String,
    title: String? = null,
    footer: String? = null,
    count: Int,
    row: @Composable ColumnScope.(Int) -> Unit,
) {
    item(key = "${key}_head") {
        val topSpacing = if (title.isNullOrEmpty()) CouiPageDefaults.groupSpacing else CouiPageDefaults.categoryTopSpacing
        Column(Modifier.fillMaxWidth().padding(top = topSpacing)) {
            if (!title.isNullOrEmpty()) UiGroupTitle(title)
        }
    }
    for (index in 0 until count) {
        item(key = "${key}_row_$index") {
            val colors = CouiPageDefaults.themeColors()
            val shape = remember(index == 0, index == count - 1) { UiCardSegmentShape(index == 0, index == count - 1) }
            Column(
                Modifier.padding(horizontal = CouiPageDefaults.horizontalMargin).fillMaxWidth()
                    .clip(shape).background(colors.card),
            ) {
                row(index)
                if (index < count - 1) UiDivider()
            }
        }
    }
    if (!footer.isNullOrEmpty()) {
        item(key = "${key}_foot") { Footer(text = footer, color = CouiPageDefaults.themeColors().summary) }
    }
}

/** UiCardShape cut to one row of a card: the corners of the rows in between are square. */
private class UiCardSegmentShape(private val roundTop: Boolean, private val roundBottom: Boolean) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: androidx.compose.ui.unit.Density,
    ): androidx.compose.ui.graphics.Outline {
        if (roundTop && roundBottom) return UiCardShape.createOutline(size, layoutDirection, density)
        val bounds = Rect(Offset.Zero, size)
        if (!roundTop && !roundBottom) return androidx.compose.ui.graphics.Outline.Rectangle(bounds)
        // The full card shape on a box taller than the row, moved so that only the wanted pair of corners falls inside it.
        val extra = 4f * UiCardShape.radius.value * density.density
        val tall = (UiCardShape.createOutline(Size(size.width, size.height + extra), layoutDirection, density)
            as androidx.compose.ui.graphics.Outline.Generic).path
        if (!roundTop) tall.translate(Offset(0f, -extra))
        val row = Path().apply { addRect(bounds) }
        val cut = Path.combine(androidx.compose.ui.graphics.PathOperation.Intersect, tall, row)
        return androidx.compose.ui.graphics.Outline.Generic(cut)
    }
}

@Composable
internal fun UiDivider(modifier: Modifier = Modifier) {
    Divider(modifier = modifier)
}

/** Row metrics of the system settings lists: a single-line row is 52dp tall. */
internal val UiRowPadding = PaddingValues(horizontal = CouiPageDefaults.rowPadding, vertical = 12.dp)
internal val UiRowMinHeight = 52.dp

@Composable
internal fun UiInfoRow(
    title: String,
    summary: String? = null,
    value: String? = null,
    valueColor: Color = CouiTheme.colorScheme.onSurfaceVariant,
    summaryColor: Color = CouiTheme.colorScheme.onSurfaceVariant,
    icon: ImageVector? = null,
    onClick: (() -> Unit)? = null,
) {
    Item(
        icon = icon?.let { vec -> { UiIcon(vec, modifier = Modifier.size(22.dp)) } },
        title = { UiText(title, CouiTextKind.ItemTitle) },
        summary = summary?.let { s ->
            { UiText(s, CouiTextKind.ItemSummary, color = summaryColor) }
        },
        trailing = {
            if (value != null) {
                Spacer(Modifier.width(8.dp))
                UiText(value, CouiTextKind.ItemValue, color = valueColor)
            }
        },
        onClick = onClick,
        modifier = Modifier.heightIn(min = UiRowMinHeight),
        contentPadding = UiRowPadding,
    )
}

@Composable
internal fun CouiSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    summary: String? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    val scheme = CouiTheme.colorScheme
    val titleColor = if (enabled) scheme.onSurface else scheme.onSurface.copy(alpha = 0.35f)
    val summaryColor = if (enabled) scheme.onSurfaceVariant else scheme.onSurfaceVariant.copy(alpha = 0.45f)
    Item(
        enabled = enabled && !loading,
        onClick = if (enabled && !loading) { { onCheckedChange(!checked) } } else null,
        title = { UiText(title, CouiTextKind.ItemTitle, color = titleColor) },
        summary = summary?.let { s ->
            { UiText(s, CouiTextKind.ItemSummary, color = summaryColor) }
        },
        trailing = {
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = checked,
                onCheckedChange = if (enabled && !loading) onCheckedChange else null,
                enabled = enabled,
                loading = loading,
                loadingDescription = if (loading) "加载中" else null,
            )
        },
    )
}

@Composable
internal fun CouiSettingSwitch(
    store: SettingsStore,
    key: String,
    title: String,
    summary: String? = null,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit = {},
) {
    var checked by remember(key) { mutableStateOf(store.get(key)) }
    CouiSwitchRow(
        title = title,
        summary = summary,
        checked = checked,
        enabled = enabled,
        onCheckedChange = { next ->
            checked = next
            store.set(key, next)
            onChange(next)
        },
    )
}

@Composable
internal fun CouiRadioRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    summary: String? = null,
    enabled: Boolean = true,
    trailingExtra: (@Composable RowScope.() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = CouiTheme.colorScheme
    val titleColor = if (enabled) scheme.onSurface else scheme.onSurface.copy(alpha = 0.35f)
    val summaryColor = if (enabled) scheme.onSurfaceVariant else scheme.onSurfaceVariant.copy(alpha = 0.45f)
    Item(
        modifier = modifier,
        enabled = enabled,
        onClick = if (enabled) onClick else null,
        title = { UiText(title, CouiTextKind.ItemTitle, color = titleColor) },
        summary = summary?.let { s ->
            { UiText(s, CouiTextKind.ItemSummary, color = summaryColor) }
        },
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                trailingExtra?.invoke(this)
                RadioButton(selected = selected, enabled = enabled)
            }
        },
    )
}

@Composable
internal fun CouiCategoryEntryRow(
    title: String,
    summary: String,
    selected: Boolean,
    onSelectRadio: () -> Unit,
    onOpen: () -> Unit,
) {
    val scheme = CouiTheme.colorScheme
    val radioSource = remember { MutableInteractionSource() }
    Item(
        onClick = onOpen,
        iconSize = 36.dp,
        icon = {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = radioSource,
                        indication = null,
                        role = Role.RadioButton,
                        onClick = onSelectRadio,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                RadioButton(selected = selected, enabled = true)
            }
        },
        title = { UiText(title, CouiTextKind.ItemTitle) },
        summary = {
            UiText(
                text = summary,
                kind = CouiTextKind.ItemSummary,
                color = if (selected) scheme.accentOnSurface else scheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailing = {
            val dark = CouiTheme.isDark
            Spacer(Modifier.width(8.dp))
            UiIcon(
                imageVector = CouiIcons.Filled.Next,
                tint = Color(if (dark) 0x4DFFFFFF else 0x42000000),
                modifier = Modifier.size(width = 12.dp, height = 24.dp),
            )
        },
    )
}

@Composable
internal fun CouiNavRow(
    title: String,
    summary: String? = null,
    value: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val scheme = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val titleColor = if (enabled) scheme.onSurface else scheme.onSurface.copy(alpha = 0.35f)
    val summaryColor = if (enabled) scheme.onSurfaceVariant else scheme.onSurfaceVariant.copy(alpha = 0.45f)
    Item(
        enabled = enabled,
        onClick = if (enabled) onClick else null,
        title = { UiText(title, CouiTextKind.ItemTitle, color = titleColor) },
        summary = summary?.let { s ->
            { UiText(s, CouiTextKind.ItemSummary, color = summaryColor) }
        },
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (value != null) {
                    UiText(
                        text = value,
                        kind = CouiTextKind.ItemValue,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 188.dp),
                    )
                }
                UiIcon(
                    imageVector = CouiIcons.Filled.Next,
                    tint = Color(
                        if (dark) {
                            if (enabled) 0x4DFFFFFF else 0x26FFFFFF
                        } else {
                            if (enabled) 0x42000000 else 0x21000000
                        },
                    ),
                    modifier = Modifier.size(width = 12.dp, height = 24.dp),
                )
            }
        },
        modifier = Modifier.heightIn(min = UiRowMinHeight),
        contentPadding = UiRowPadding,
    )
}

@Composable
internal fun CouiSliderRow(
    title: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    steps: Int = 0,
    showTickMarks: Boolean = false,
    summary: String? = null,
    enabled: Boolean = true,
    resetLabel: String? = null,
    onReset: (() -> Unit)? = null,
    onInfoClick: (() -> Unit)? = null,
) {
    val scheme = CouiTheme.colorScheme
    val titleColor = if (enabled) scheme.onSurface else scheme.onSurface.copy(alpha = 0.35f)
    val summaryColor = if (enabled) scheme.onSurfaceVariant else scheme.onSurfaceVariant.copy(alpha = 0.45f)
    Item(
        enabled = enabled,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    UiText(
                        text = title,
                        kind = CouiTextKind.ItemTitle,
                        color = titleColor,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (onInfoClick != null) {
                        CouiInfoIconButton(
                            contentDescription = "了解 $title",
                            onClick = onInfoClick,
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (resetLabel != null && onReset != null) {
                        val dark = CouiTheme.isDark
                        val resetSource = remember { MutableInteractionSource() }
                        Box(
                            modifier = Modifier
                                .clip(CouiCapsuleShape)
                                .background(scheme.accent.copy(alpha = if (dark) 0.22f else 0.12f))
                                .clickable(
                                    interactionSource = resetSource,
                                    indication = null,
                                    enabled = enabled,
                                    role = Role.Button,
                                    onClick = onReset,
                                )
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            UiCaptionText(
                                text = resetLabel,
                                color = scheme.accentOnSurface,
                                fontSizeSp = 11f,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    UiText(valueLabel, CouiTextKind.ItemValue, color = if (enabled) scheme.accentOnSurface else summaryColor)
                }
            }
        },
        summary = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (!summary.isNullOrEmpty()) {
                    UiText(summary, CouiTextKind.ItemSummary, color = summaryColor)
                }
                Spacer(Modifier.height(8.dp))
                Slider(
                    value = value.coerceIn(valueRange.start, valueRange.endInclusive),
                    onValueChange = onValueChange,
                    onValueChangeFinished = onValueChangeFinished,
                    valueRange = valueRange,
                    steps = steps,
                    showTickMarks = showTickMarks,
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
    )
}

/** The label of the capsule that puts a slider back to its default. COUI has no such control of its own. */
private const val RESTORE_LABEL = "恢复"

@Composable
internal fun CouiSettingPercent(
    store: SettingsStore,
    key: String,
    title: String,
    enabled: Boolean = true,
    summary: String? = null,
    resettable: Boolean = false,
) {
    var rawValue by remember(key) {
        mutableFloatStateOf(store.getInt(key).coerceIn(0, 100) / 100f)
    }
    var dirty by remember(key) { mutableStateOf(false) }
    val intValue = (rawValue * 100f).roundToInt().coerceIn(0, 100)
    val latestInt by rememberUpdatedState(intValue)
    val latestDirty by rememberUpdatedState(dirty)
    DisposableEffect(store, key) {
        onDispose {
            if (latestDirty) store.setInt(key, latestInt)
        }
    }
    val default = remember(key) { ModuleSettings.defaultInt(key) }
    val restorable = resettable && intValue != default
    CouiSliderRow(
        title = title,
        valueLabel = "$intValue%",
        value = rawValue,
        valueRange = 0f..1f,
        enabled = enabled,
        summary = summary,
        resetLabel = if (restorable) RESTORE_LABEL else null,
        onReset = if (restorable) {
            {
                dirty = false
                rawValue = default / 100f
                store.setInt(key, default)
            }
        } else null,
        onValueChange = {
            rawValue = it.coerceIn(0f, 1f)
            dirty = true
        },
        onValueChangeFinished = {
            dirty = false
            store.setInt(key, latestInt)
        },
    )
}

@Composable
internal fun CouiSettingParam(
    store: SettingsStore,
    param: MasterStyle.Param,
    revision: Int = 0,
    enabled: Boolean = true,
    onInfoClick: (() -> Unit)? = null,
    onChanged: (() -> Unit)? = null,
) {
    val range = param.min.toFloat()..param.max.toFloat()
    var rawValue by remember(param.key, revision) {
        mutableFloatStateOf(store.getInt(param.key).coerceIn(param.min, param.max).toFloat())
    }
    var dirty by remember(param.key, revision) { mutableStateOf(false) }
    val intValue = if (param.step > 0) {
        (param.min + ((rawValue - param.min) / param.step).roundToInt() * param.step).coerceIn(param.min, param.max)
    } else {
        rawValue.roundToInt().coerceIn(param.min, param.max)
    }
    val latestInt by rememberUpdatedState(intValue)
    val latestDirty by rememberUpdatedState(dirty)
    DisposableEffect(store, param.key, revision) {
        onDispose {
            if (latestDirty) store.setInt(param.key, latestInt)
        }
    }
    val shown = param.display(intValue)
    CouiSliderRow(
        title = param.title,
        valueLabel = shown,
        value = rawValue,
        valueRange = range,
        steps = if (param.step > 0) (param.max - param.min) / param.step - 1 else 0,
        showTickMarks = param.step > 0,
        enabled = enabled,
        summary = param.hint.takeIf { it.isNotEmpty() },
        resetLabel = if (intValue != param.def) RESTORE_LABEL else null,
        onInfoClick = onInfoClick,
        onReset = if (intValue != param.def) {
            {
                dirty = false
                rawValue = param.def.toFloat()
                store.setInt(param.key, param.def)
                onChanged?.invoke()
            }
        } else null,
        onValueChange = {
            rawValue = it.coerceIn(range.start, range.endInclusive)
            dirty = true
        },
        onValueChangeFinished = {
            dirty = false
            store.setInt(param.key, latestInt)
            onChanged?.invoke()
        },
    )
}

@Composable
internal fun CouiTopIconAction(
    onClick: () -> Unit,
    contentDescription: String,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val descModifier = Modifier.semantics { this.contentDescription = contentDescription }
    if (Build.VERSION.SDK_INT >= 34) {
        TopAppBarButton(
            modifier = descModifier,
            onClick = onClick,
            enabled = enabled,
            content = content,
        )
    } else {
        val scheme = CouiTheme.colorScheme
        val source = remember { MutableInteractionSource() }
        val dark = CouiTheme.isDark
        Box(
            modifier = descModifier
                .size(40.dp)
                .clip(CircleShape)
                .background(scheme.container.copy(alpha = 0.85f))
                .couiButtonFeedback(dark, source, enabled)
                .clickable(
                    interactionSource = source,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, content = content)
        }
    }
}

@Composable
internal fun CouiSegmentedBar(
    labels: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (Build.VERSION.SDK_INT >= 34) {
        SegmentedControl(
            modifier = modifier.fillMaxWidth(),
            labels = labels,
            selectedIndex = selectedIndex.coerceIn(0, (labels.size - 1).coerceAtLeast(0)),
            onSelected = onSelected,
            backdrop = null,
            enabled = enabled,
        )
    } else {
        val scheme = CouiTheme.colorScheme
        val dark = CouiTheme.isDark
        Row(
            modifier = modifier
                .fillMaxWidth()
                .height(40.dp)
                .clip(CouiCapsuleShape)
                .background(if (dark) Color(0x1FFFFFFF) else Color(0x14000000))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            labels.forEachIndexed { index, label ->
                val active = index == selectedIndex
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CouiCapsuleShape)
                        .background(if (active) scheme.container else Color.Transparent)
                        .clickable(enabled = enabled) { onSelected(index) },
                    contentAlignment = Alignment.Center,
                ) {
                    UiText(
                        text = label,
                        kind = CouiTextKind.ItemSummary,
                        color = if (active) scheme.onSurface else scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun CouiChipFilterBar(
    items: List<CouiChipTabItem>,
    selectedKey: Any,
    onSelectedKeyChange: (Any) -> Unit,
    modifier: Modifier = Modifier,
    backdropBackground: Color = CouiTheme.colorScheme.background,
) {
    if (Build.VERSION.SDK_INT >= 34) {
        val chipBackdrop = rememberCouiBackdrop()
        Box(modifier = modifier.fillMaxWidth().heightIn(min = 44.dp)) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .couiBackdrop(chipBackdrop)
                    .background(backdropBackground),
            )
            ChipTabRow(
                modifier = Modifier.fillMaxWidth(),
                items = items,
                selectedKey = selectedKey,
                onSelectedKeyChange = onSelectedKeyChange,
                backdrop = chipBackdrop,
            )
        }
    } else {
        val scheme = CouiTheme.colorScheme
        val dark = CouiTheme.isDark
        Row(
            modifier = modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items.forEach { item ->
                val active = item.key == selectedKey
                Box(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(CouiCapsuleShape)
                        .background(
                            if (active) scheme.accent
                            else if (dark) Color(0x26FFFFFF) else Color(0x14000000),
                        )
                        .clickable(enabled = item.enabled) { onSelectedKeyChange(item.key) }
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    UiCaptionText(
                        text = item.label,
                        color = if (active) scheme.onAccent else scheme.onSurface,
                        fontSizeSp = 13f,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
internal fun CouiCapsuleButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    containerColor: Color = Color.Unspecified,
    leadingIcon: ImageVector? = null,
    height: Dp = 40.dp,
) {
    val scheme = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val source = remember { MutableInteractionSource() }
    val bgColor = when {
        primary -> scheme.accent
        containerColor != Color.Unspecified -> containerColor
        dark -> Color(0x24FFFFFF)
        else -> Color(0x14000000)
    }
    val textColor = when {
        primary -> scheme.onAccent
        else -> scheme.onSurface
    }
    Box(
        modifier = modifier
            .height(height)
            .clip(CouiCapsuleShape)
            .background(if (enabled) bgColor else bgColor.copy(alpha = 0.45f))
            .alpha(if (enabled) 1f else 0.55f)
            .couiButtonFeedback(dark, source, enabled)
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (leadingIcon != null) {
                UiIcon(
                    imageVector = leadingIcon,
                    tint = textColor,
                    modifier = Modifier.size(16.dp),
                )
            }
            UiCaptionText(
                text = text,
                color = textColor,
                fontSizeSp = 13.5f,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
