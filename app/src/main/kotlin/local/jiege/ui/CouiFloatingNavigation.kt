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

/**
 * Floating COUI glass-surface capsule button for placement above rich optical backdrops.
 * Falls back to [CouiCapsuleButton] on Android < 14 where [CouiFloatingRenderer] is unavailable.
 */
@Composable
internal fun CouiFloatingCapsuleButton(
    text: String,
    onClick: () -> Unit,
    backdrop: CouiBackdrop,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    height: Dp = 44.dp,
) {
    val renderer = rememberCouiFloatingRenderer()
    if (renderer == null || Build.VERSION.SDK_INT < 34) {
        CouiCapsuleButton(
            text = text,
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            leadingIcon = leadingIcon,
            height = height,
        )
        return
    }
    val textColor = CouiTheme.colorScheme.onSurface
    CouiFloatingCapsule(
        onClick = onClick,
        backdrop = backdrop,
        renderer = renderer,
        modifier = modifier.height(height),
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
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

/** The renderer for floating glass surfaces; null below Android 14 or where it cannot be created. */
@Composable
internal fun rememberCouiFloatingRenderer(): CouiFloatingRenderer? = remember {
    if (Build.VERSION.SDK_INT >= 34) runCatching { CouiFloatingRenderer.standalone() }.getOrNull() else null
}

/**
 * The floating glass capsule (凝光) of the toolbar buttons, around any row content: the surface effect
 * is not clipped (its edge light and shadow reach outside the bounds), the finger drags and scales the
 * capsule, and the spotlight follows the finger over the finished surface. Size it through [modifier].
 */
@RequiresApi(34)
@Composable
internal fun CouiFloatingCapsule(
    onClick: () -> Unit,
    backdrop: CouiBackdrop,
    renderer: CouiFloatingRenderer,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Center,
    content: @Composable RowScope.() -> Unit,
) {
    val dark = CouiTheme.isDark
    val density = LocalDensity.current
    val contour = LocalCouiContourGlowEnabled.current
    // The toolbar preset has no blur of its own (the toolbar blurs elsewhere); the card needs the backdrop blur.
    val material = remember(dark) { CouiTopAppBarButtonDefaults.material(dark, capsule = true).copy(blurRadius = 25f) }
    val shadow = remember(dark, density, contour) {
        CouiTopAppBarButtonDefaults.shadow(dark, capsule = true, density = density.density, contour = contour)
    }
    var boundsSize by remember { mutableStateOf(IntSize.Zero) }
    val contentLayer = rememberGraphicsLayer()
    val motion = rememberCouiTouchMotion(enabled)
    val press = rememberCouiPressMotion()
    val source = remember { MutableInteractionSource() }
    val (lightInput, drawLight) = rememberCouiSpotlight(
        interactive = enabled,
        preset = SpotlightPreset.OpaqueSmall2,
        dark = dark,
    )

    Box(
        modifier = modifier
            .onSizeChanged { boundsSize = it }
            .drawWithCache {
                val lightClip = Path().apply {
                    addOutline(CouiCapsuleShape.createOutline(size, layoutDirection, this@drawWithCache))
                }
                onDrawWithContent {
                    drawContent()
                    if (drawLight != null) {
                        withTransform({
                            translate(motion.translationX.value, motion.translationY.value)
                            scale(motion.scaleX.value + press.scale.value - 1f, motion.scaleY.value + press.scale.value - 1f, center)
                        }) {
                            clipPath(lightClip) { drawLight.invoke(this) }
                        }
                    }
                }
            }
            .couiFloatingSurface(
                backdrop = backdrop,
                renderer = renderer,
                material = material,
                shadow = shadow,
                shape = CouiCapsuleShape,
                contentLayer = contentLayer,
                contourGlowEnabled = contour,
                foregroundComposition = true,
            ) {
                CouiFloatingSurface(
                    bounds = Rect(
                        Offset(motion.translationX.value, motion.translationY.value),
                        Size(boundsSize.width.toFloat(), boundsSize.height.toFloat()),
                    ),
                    scaleX = motion.scaleX.value + press.scale.value - 1f,
                    scaleY = motion.scaleY.value + press.scale.value - 1f,
                    cornerWeight = 1f,
                )
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = motion.translationX.value
                    translationY = motion.translationY.value
                    scaleX = motion.scaleX.value + press.scale.value - 1f
                    scaleY = motion.scaleY.value + press.scale.value - 1f
                }
                .alpha(if (enabled) 1f else 0.55f)
                .couiTouchMotion(motion, enabled)
                .couiPressMotion(press, enabled = enabled)
                .then(lightInput)
                .drawWithContent { contentLayer.record { this@drawWithContent.drawContent() } }
                .clip(CouiCapsuleShape)
                .clickable(
                    interactionSource = source,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(contentPadding),
            horizontalArrangement = horizontalArrangement,
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/** The renderer for two floating glass surfaces that melt into each other; null below Android 14 or where it cannot be created. */
@Composable
internal fun rememberCouiFloatingPairRenderer(): CouiFloatingRenderer? = remember {
    if (Build.VERSION.SDK_INT >= 34) runCatching { CouiFloatingRenderer.pair() }.getOrNull() else null
}

/**
 * Two floating glass capsules (凝光) side by side that melt into one: at [merge] 1 the second has shrunk
 * into the first one's place, at 0 they are two. The bodies are COUI's two-body metaball, as the search bar
 * and its cancel button: close to each other they pull a neck. Each keeps the finger drag, press scale and
 * spotlight of [CouiFloatingCapsule]; the second one takes no touch once it is more than half merged.
 */
@Composable
internal fun CouiFloatingCapsulePair(
    merge: Float,
    onFirstClick: () -> Unit,
    onSecondClick: () -> Unit,
    backdrop: CouiBackdrop,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    gap: Dp = 10.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp),
    first: @Composable RowScope.() -> Unit,
    second: @Composable RowScope.() -> Unit,
) {
    val renderer = rememberCouiFloatingPairRenderer()
    if (renderer == null || Build.VERSION.SDK_INT < 34) {
        val scheme = CouiTheme.colorScheme
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(gap)) {
            for ((index, body) in listOf(first, second).withIndex()) {
                val live = enabled && (index == 0 || merge < 0.5f)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .alpha(if (index == 1 && merge >= 0.5f) 0f else 1f)
                        .clip(CouiCapsuleShape)
                        .background(scheme.card.copy(alpha = 0.7f))
                        .clickable(enabled = live, role = Role.Button, onClick = if (index == 0) onFirstClick else onSecondClick)
                        .padding(contentPadding),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                    content = body,
                )
            }
        }
        return
    }
    CouiFloatingCapsulePairApi34(
        merge = merge,
        onFirstClick = onFirstClick,
        onSecondClick = onSecondClick,
        backdrop = backdrop,
        renderer = renderer,
        modifier = modifier,
        enabled = enabled,
        gap = gap,
        contentPadding = contentPadding,
        first = first,
        second = second,
    )
}

@RequiresApi(34)
@Composable
private fun CouiFloatingCapsulePairApi34(
    merge: Float,
    onFirstClick: () -> Unit,
    onSecondClick: () -> Unit,
    backdrop: CouiBackdrop,
    renderer: CouiFloatingRenderer,
    modifier: Modifier,
    enabled: Boolean,
    gap: Dp,
    contentPadding: PaddingValues,
    first: @Composable RowScope.() -> Unit,
    second: @Composable RowScope.() -> Unit,
) {
    val dark = CouiTheme.isDark
    val density = LocalDensity.current
    val contour = LocalCouiContourGlowEnabled.current
    val extension = with(density) { 4.dp.roundToPx() }
    val materials = remember(dark, extension) {
        listOf(1, 2).map { index ->
            CouiTopAppBarButtonDefaults.material(dark, capsule = true).copy(blurRadius = 25f, index = index, extension = extension)
        }
    }
    val shadow = remember(dark, density, contour) {
        CouiTopAppBarButtonDefaults.shadow(dark, capsule = true, density = density.density, contour = contour)
    }
    val merged = merge.coerceIn(0f, 1f)
    val secondLive = enabled && merged < 0.5f
    var size by remember { mutableStateOf(IntSize.Zero) }
    val gapPx = with(density) { gap.toPx() }
    val layers = listOf(rememberGraphicsLayer(), rememberGraphicsLayer())
    val touch = listOf(rememberCouiTouchMotion(enabled), rememberCouiTouchMotion(secondLive))
    val press = listOf(rememberCouiPressMotion(), rememberCouiPressMotion())
    val lights = listOf(
        rememberCouiSpotlight(interactive = enabled, preset = SpotlightPreset.OpaqueSmall2, dark = dark),
        rememberCouiSpotlight(interactive = secondLive, preset = SpotlightPreset.OpaqueSmall2, dark = dark),
    )
    val bodyWidth = ((size.width - gapPx) / 2f).coerceAtLeast(1f)

    // The second body slides to the first one's place and shrinks to half its size, fading in the last fifth
    // of the way (as COUI's search bar and cancel button); the first one stays.
    fun surface(index: Int): CouiFloatingSurface {
        val restLeft = if (index == 0) 0f else bodyWidth + gapPx
        val toFirst = if (index == 1) -restLeft * merged else 0f
        val shrink = if (index == 1) 1f - 0.5f * merged else 1f
        val motion = touch[index]
        val pressScale = press[index].scale.value
        return CouiFloatingSurface(
            bounds = Rect(
                Offset(restLeft + toFirst + motion.translationX.value, motion.translationY.value),
                Size(bodyWidth, size.height.toFloat()),
            ),
            scaleX = shrink * (motion.scaleX.value + pressScale - 1f),
            scaleY = shrink * (motion.scaleY.value + pressScale - 1f),
            cornerWeight = 1f,
            alpha = if (index == 1) 1f - ((merged - 0.8f) / 0.2f).coerceIn(0f, 1f) else 1f,
            visible = index == 0 || merged < 0.999f,
        )
    }

    val drawing = Modifier.couiFloatingPair(
        backdrop = backdrop,
        renderer = renderer,
        materials = materials,
        shadows = listOf(shadow, shadow),
        shapes = listOf(CouiCapsuleShape, CouiCapsuleShape),
        contentLayers = layers,
        contourGlowEnabled = contour,
        drawOrder = listOf(1, 0),
        foregroundComposition = true,
        beforeContent = { index, path ->
            val body = surface(index)
            val light = lights[index].second
            if (light != null && body.visible) {
                inset(body.bounds.left, body.bounds.top, this.size.width - body.bounds.right, this.size.height - body.bounds.bottom) {
                    withTransform({ scale(body.scaleX, body.scaleY, center) }) { clipPath(path) { light() } }
                }
            }
        },
        surfaces = { listOf(surface(0), surface(1)) },
    )

    Box(modifier.onSizeChanged { size = it }.then(drawing)) {
        val width = with(density) { bodyWidth.toDp() }
        // The second body is composed first: the first one, which stays, takes the touch where they overlap.
        PairBody(
            surface = { surface(1) },
            width = width,
            layer = layers[1],
            touch = touch[1],
            press = press[1],
            lightInput = lights[1].first,
            enabled = secondLive,
            dimmed = !enabled,
            onClick = onSecondClick,
            contentPadding = contentPadding,
            content = second,
        )
        PairBody(
            surface = { surface(0) },
            width = width,
            layer = layers[0],
            touch = touch[0],
            press = press[0],
            lightInput = lights[0].first,
            enabled = enabled,
            dimmed = !enabled,
            onClick = onFirstClick,
            contentPadding = contentPadding,
            content = first,
        )
    }
}

/** The content of one body of the pair, laid at the origin and moved, scaled and faded to follow its surface. */
@Composable
private fun PairBody(
    surface: () -> CouiFloatingSurface,
    width: Dp,
    layer: GraphicsLayer,
    touch: CouiTouchMotion,
    press: CouiPressMotion,
    lightInput: Modifier,
    enabled: Boolean,
    dimmed: Boolean,
    onClick: () -> Unit,
    contentPadding: PaddingValues,
    content: @Composable RowScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            .graphicsLayer {
                val body = surface()
                translationX = body.bounds.left
                translationY = body.bounds.top
                scaleX = body.scaleX
                scaleY = body.scaleY
                alpha = body.alpha * if (dimmed) 0.55f else 1f
            }
            .couiTouchMotion(touch, enabled)
            .couiPressMotion(press, enabled = enabled)
            .then(lightInput)
            .drawWithContent { layer.record { this@drawWithContent.drawContent() } }
            .clip(CouiCapsuleShape)
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(contentPadding),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/**
 * 5-tab COUI floating glass capsule bottom bar without the upstream 136dp FAB reservation,
 * giving each slot ~62dp so 4-character tab labels ("色彩引擎", "其他模式") render with icons cleanly.
 */
@Composable
internal fun OmniFloatingBar(
    items: List<OmniTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    backdrop: CouiBackdrop,
    modifier: Modifier = Modifier,
    renderer: CouiFloatingRenderer? = null,
) {
    val dark = CouiTheme.isDark
    val density = LocalDensity.current
    val bottomMargin = if (WindowInsets.tappableElement.getBottom(density) > 0) 0.dp else 8.dp
    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.tappableElement.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 14.dp + bottomMargin),
        contentAlignment = Alignment.Center,
    ) {
        if (Build.VERSION.SDK_INT >= 34) {
            val fallbackRenderer = remember(renderer) {
                if (renderer == null) runCatching { CouiFloatingRenderer.standalone() }.getOrNull() else null
            }
            val activeRenderer = renderer ?: fallbackRenderer
            if (activeRenderer != null) {
                OmniFloatingCapsuleApi34(
                    items = items,
                    selectedIndex = selectedIndex,
                    onSelect = onSelect,
                    backdrop = backdrop,
                    renderer = activeRenderer,
                    dark = dark,
                )
                return@Box
            }
        }
        OmniFloatingCapsuleFallback(
            items = items,
            selectedIndex = selectedIndex,
            onSelect = onSelect,
            dark = dark,
        )
    }
}

private fun omniNavigationReleaseTarget(
    preview: Int,
    pending: Int?,
    down: Int?,
    up: Int?,
    cancelled: Boolean,
): Int? {
    if (cancelled) return null
    if (up != null && up != down && up != preview) return up
    if (pending != null && pending == preview) return pending
    if (up != null && up == down && up != preview) return up
    return null
}

@RequiresApi(34)
@Composable
private fun OmniFloatingCapsuleApi34(
    items: List<OmniTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    backdrop: CouiBackdrop,
    renderer: CouiFloatingRenderer,
    dark: Boolean,
) {
    val density = LocalDensity.current
    val view = LocalView.current
    val scheme = CouiTheme.colorSchemeFor(dark)
    val selectedColor = scheme.accentOnSurface
    val unselectedColor = if (dark) Color(0x8CFFFFFF) else Color(0x8C000000)
    val lightColor = Color.White
    val contour = LocalCouiContourGlowEnabled.current
    val themeTint = CouiTheme.materialTintFor(dark)
    val material = remember(dark, themeTint, density) {
        val ext = with(density) { 4.dp.roundToPx() }
        CouiFloatingMaterial(
            firstColor = if (dark) Color(0x80666666) else Color(0xA3666666),
            firstBlendMode = if (dark) AndroidBlendMode.OVERLAY else AndroidBlendMode.COLOR_DODGE,
            secondColor = if (dark) Color(0xB3262626) else Color(0x80F0F0F0),
            edgeAlpha = if (dark) 0.8f else 0.25f,
            innerGlowAlpha = if (dark) 0.03f else 0.1f,
            index = 1,
            extension = ext,
            lightColor = lightColor,
            themeTint = themeTint,
        )
    }
    val shadow = remember(density, lightColor, dark, contour) {
        fun pixelOffset(dp: Float): Float = (dp * density.density).toInt().toFloat()
        fun pixelSize(dp: Float): Float {
            val px = dp * density.density
            return (if (px >= 0f) px + 0.5f else px - 0.5f).toInt().toFloat()
        }
        val projectionColor = when {
            contour -> Color(0x2D000000)
            dark -> Color(0x78000000)
            else -> Color(0x28000000)
        }
        CouiFloatingShadow(
            elevation = pixelSize(if (contour) 24f else 350f),
            color = projectionColor,
            lightY = pixelSize(if (contour) -320f else -160f),
            lightZ = if (contour) 0f else pixelSize(10000f),
            lightRadius = pixelSize(if (contour) 1600f else 2000f),
            causticColor = lightColor.copy(alpha = 0x42 / 255f),
            layout = Rect(0f, 0f, 0f, pixelOffset(4.9f)),
            sdf = pixelOffset(10.4f),
            smoothCorner = true,
        )
    }

    val motion = rememberCouiTouchMotion(true)
    val press = rememberCouiPressMotion()
    val contentLayer: GraphicsLayer = rememberGraphicsLayer()
    val (lightInput, drawLight) = rememberCouiSpotlight(
        interactive = true,
        preset = SpotlightPreset.OpaqueSmall2,
        dark = dark,
        color = lightColor,
    )
    var barSizePx by remember { mutableStateOf(Rect.Zero) }
    var rowCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val itemCoords = remember(items.size) { arrayOfNulls<LayoutCoordinates>(items.size) }
    var previewSelection by remember { mutableIntStateOf(selectedIndex) }
    val currentSelection by rememberUpdatedState(selectedIndex)
    val onSelectLatest by rememberUpdatedState(onSelect)
    LaunchedEffect(selectedIndex) { previewSelection = selectedIndex }

    BoxWithConstraints(modifier = Modifier.widthIn(max = 392.dp).fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .onGloballyPositioned { coords ->
                    barSizePx = Rect(0f, 0f, coords.size.width.toFloat(), coords.size.height.toFloat())
                }
                .couiFloatingSurface(
                    backdrop = backdrop,
                    renderer = renderer,
                    material = material,
                    shadow = shadow,
                    shape = CouiCapsuleShape,
                    contentLayer = contentLayer,
                    contourGlowEnabled = contour,
                    beforeContent = { path ->
                        if (drawLight != null) {
                            clipPath(path) { drawLight(this) }
                        }
                    },
                    surface = {
                        CouiFloatingSurface(
                            bounds = barSizePx.translate(Offset(motion.translationX.value, motion.translationY.value)),
                            scaleX = motion.scaleX.value + press.scale.value - 1f,
                            scaleY = motion.scaleY.value + press.scale.value - 1f,
                            cornerWeight = 1f,
                        )
                    },
                )
                .graphicsLayer {
                    translationX = motion.translationX.value
                    translationY = motion.translationY.value
                    scaleX = motion.scaleX.value + press.scale.value - 1f
                    scaleY = motion.scaleY.value + press.scale.value - 1f
                }
                .couiTouchMotion(motion, true)
                .couiPressMotion(press, enabled = true)
                .then(lightInput)
                .drawWithContent {
                    contentLayer.record { this@drawWithContent.drawContent() }
                }
                .clip(CouiCapsuleShape),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .selectableGroup()
                    .onGloballyPositioned { rowCoords = it }
                    .pointerInput(items.size) {
                        var active: PointerId? = null
                        var pending: Int? = null
                        var downItem: Int? = null
                        fun hit(position: Offset): Int? {
                            val root = rowCoords?.takeIf { it.isAttached } ?: return null
                            for (i in itemCoords.indices) {
                                val node = itemCoords[i]?.takeIf { it.isAttached } ?: continue
                                if (root.localBoundingBoxOf(node, false).contains(position)) return i
                            }
                            return null
                        }
                        fun finish(cancelled: Boolean, position: Offset?) {
                            val target = omniNavigationReleaseTarget(
                                preview = previewSelection,
                                pending = pending,
                                down = downItem,
                                up = position?.let(::hit),
                                cancelled = cancelled,
                            )
                            if (target != null && target != currentSelection) {
                                previewSelection = target
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                onSelectLatest(target)
                            } else {
                                previewSelection = currentSelection
                            }
                            active = null
                            pending = null
                            downItem = null
                        }
                        try {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    val touchCancelled = event.changes.any { it.previousPressed } && event.changes.all {
                                        !it.pressed && (!it.previousPressed ||
                                            (it.isConsumed && it.uptimeMillis == it.previousUptimeMillis &&
                                                it.position == it.previousPosition))
                                    }
                                    if (touchCancelled) {
                                        finish(true, null)
                                        continue
                                    }
                                    val tracked = event.changes.firstOrNull { it.id == active }
                                    val pointer = tracked?.takeIf { it.pressed }
                                        ?: event.changes.firstOrNull { it.pressed }
                                        ?: tracked ?: continue
                                    if (active == null) {
                                        downItem = hit(pointer.position)
                                    } else if (pointer.pressed && pointer.position != pointer.previousPosition) {
                                        hit(pointer.position)?.let { index ->
                                            if (previewSelection != index) {
                                                previewSelection = index
                                                pending = index
                                            }
                                        }
                                    }
                                    active = pointer.id
                                    if (!pointer.pressed) finish(false, pointer.position)
                                    event.changes.forEach { it.consume() }
                                }
                            }
                        } finally {
                            previewSelection = currentSelection
                        }
                    }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items.forEachIndexed { index, item ->
                    val isSelected = previewSelection == index
                    val tint = if (isSelected) selectedColor else unselectedColor
                    val interactionSource = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .onGloballyPositioned { node -> itemCoords[index] = node }
                            .semantics(mergeDescendants = true) {
                                role = Role.Tab
                                selected = isSelected
                                onClick {
                                    if (index != currentSelection) onSelectLatest(index)
                                    true
                                }
                            }
                            .onKeyEvent {
                                if (it.type == KeyEventType.KeyUp && (it.key == Key.Enter || it.key == Key.Spacebar)) {
                                    if (index != currentSelection) onSelectLatest(index)
                                    true
                                } else false
                            }
                            .focusable(interactionSource = interactionSource),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .couiNavigationFeedback(dark, interactionSource)
                                .padding(top = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Top,
                        ) {
                            UiIcon(
                                imageVector = if (isSelected) item.selectedIcon else item.icon,
                                modifier = Modifier.size(22.dp),
                                tint = tint,
                            )
                            Spacer(Modifier.height(2.dp))
                            UiCaptionText(
                                text = item.title,
                                color = tint,
                                fontSizeSp = 10f,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OmniFloatingCapsuleFallback(
    items: List<OmniTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    dark: Boolean,
) {
    val scheme = CouiTheme.colorSchemeFor(dark)
    val selectedColor = scheme.accentOnSurface
    val unselectedColor = scheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .widthIn(max = 392.dp)
            .fillMaxWidth()
            .height(56.dp)
            .clip(CouiCapsuleShape)
            .background(if (dark) Color(0xE6262626) else Color(0xEBFFFFFF))
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { index, item ->
            val isSelected = selectedIndex == index
            val tint = if (isSelected) selectedColor else unselectedColor
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(CouiCapsuleShape)
                    .clickable(role = Role.Tab) { onSelect(index) }
                    .padding(top = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Top,
            ) {
                UiIcon(
                    imageVector = if (isSelected) item.selectedIcon else item.icon,
                    modifier = Modifier.size(22.dp),
                    tint = tint,
                )
                Spacer(Modifier.height(2.dp))
                UiCaptionText(
                    text = item.title,
                    color = tint,
                    fontSizeSp = 10f,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                )
            }
        }
    }
}
