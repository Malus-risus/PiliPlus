package com.example.piliplus.feature.player

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.snapping.SnapLayoutInfoProvider
import androidx.compose.foundation.gestures.snapping.snapFlingBehavior
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.example.piliplus.core.data.AppPreferences
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

internal val LocalLiveEmotePreferences = staticCompositionLocalOf { AppPreferences() }

internal fun JsonObject.liveEmoteScale(dimension: String): Float = (number(dimension) / 80f).coerceAtLeast(1f)

internal fun JsonObject.isLiveEmoteInputPackage(): Boolean = number("pkg_type") == 3L

internal fun liveEmoteColumnCount(availableWidth: Float, maxExtent: Float): Int =
    ceil(availableWidth / (maxExtent + 8f)).toInt().coerceAtLeast(1)

internal fun liveEmoteReleasePage(page: Double, velocityPxPerSecond: Float, lastPage: Int): Int {
    // Flutter's tolerance is 20 / DPR in logical px/s; Pager reports physical px/s.
    val biasedPage = when {
        velocityPxPerSecond > 20f -> page + 0.5
        velocityPxPerSecond < -20f -> page - 0.5
        else -> page
    }
    return biasedPage.roundToInt().coerceIn(0, lastPage)
}

private val liveEmoteTabEasing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)

internal fun liveEmoteSpring(preferences: AppPreferences): Pair<Float, Float> {
    val values = (preferences.value("springDescription") as? JsonArray)?.mapNotNull {
        (it as? JsonPrimitive)?.takeUnless(JsonPrimitive::isString)?.doubleOrNull
    }
    if (values?.size == 3 && values.all(Double::isFinite)) {
        val (mass, stiffness, damping) = values
        if (mass > 0 && stiffness > 0 && damping >= 0) {
            val k = (stiffness / mass).toFloat()
            val ratio = (damping / (2 * sqrt(mass * stiffness))).toFloat()
            if (k.isFinite() && k > 0 && ratio.isFinite()) return k to ratio
        }
    }
    return 438.64908f to 1f
}

private val liveEmoteThumbnailSuffix = Regex("""(@(?:\d+[a-z]_?)*)(\..*)?$""", RegexOption.IGNORE_CASE)

private fun liveEmoteHttps(src: String): String = when {
    src.startsWith("http://", ignoreCase = true) -> "https://" + src.substring(7)
    else -> https(src)
}

internal fun liveEmoteImageUrl(src: String, quality: Int, preferredQuality: Int): String? {
    if (src.isEmpty()) return null
    if (quality == 100) return liveEmoteHttps(src)
    val q = maxOf(quality, preferredQuality)
    val suffix = liveEmoteThumbnailSuffix.find(src) ?: return liveEmoteHttps("$src@${q}q.webp")
    val extension = suffix.groups[2]?.value ?: ".webp"
    return liveEmoteHttps(src.replaceRange(suffix.range, "${suffix.groupValues[1]}_${q}q$extension"))
}

internal fun acceptsLivePageDrag(dx: Float, dy: Float, slop: Float, mouse: Boolean): Boolean =
    if (mouse) abs(dx) > 1f else abs(dx) > slop && abs(dx) > 3f * abs(dy)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LivePager(
    state: PagerState, preferences: AppPreferences, modifier: Modifier = Modifier, content: @Composable (Int) -> Unit,
) {
    val pager = state
    val snap = remember(preferences.value("springDescription")) {
        val (stiffness, dampingRatio) = liveEmoteSpring(preferences)
        spring<Float>(stiffness = stiffness, dampingRatio = dampingRatio)
    }
    val fling = remember(pager, snap) {
        snapFlingBehavior(
            snapLayoutInfoProvider = object : SnapLayoutInfoProvider {
                override fun calculateApproachOffset(velocity: Float, decayOffset: Float): Float = 0f

                override fun calculateSnapOffset(velocity: Float): Float {
                    val page = pager.currentPage + pager.currentPageOffsetFraction.toDouble()
                    val target = liveEmoteReleasePage(page, velocity, pager.pageCount - 1)
                    return ((target - page) * pager.layoutInfo.pageSize).toFloat()
                }
            },
            decayAnimationSpec = exponentialDecay(),
            snapAnimationSpec = snap,
        )
    }
    val device = LocalViewConfiguration.current
    val density = LocalDensity.current.density
    val slop = preferences.double("touchSlopH", device.touchSlop / density + 6.0).toFloat().coerceAtLeast(0f)
    val horizontal = remember(device, density, slop) {
        object : ViewConfiguration by device {
            override val touchSlop: Float = slop * density
        }
    }
    CompositionLocalProvider(LocalViewConfiguration provides horizontal, LocalOverscrollFactory provides null) {
        HorizontalPager(state = pager, modifier = modifier, flingBehavior = fling) { page ->
            CompositionLocalProvider(LocalViewConfiguration provides device) {
                // Children see the move first. Only veto a diagonal start before the pager takes it.
                Box(Modifier.fillMaxSize().pointerInput(slop, density) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val mouse = down.type == PointerType.Mouse
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed || change.isConsumed || event.changes.size != 1) break
                            val distance = (change.position - down.position) / density
                            if (abs(distance.x) <= (if (mouse) 1f else slop)) continue
                            if (!acceptsLivePageDrag(distance.x, distance.y, slop, mouse)) change.consume()
                            break
                        }
                    }
                }) { content(page) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun LiveEmotePanel(
    packages: List<JsonObject>,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onChoose: (JsonObject) -> Unit,
    onSendUnique: (JsonObject) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    when {
        loading -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            LoadingIndicator(Modifier.size(60.dp), color = colors.secondaryFixedDim)
        }
        error != null || packages.isEmpty() -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            TextButton(onClick = onRetry) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(error ?: "没有数据")
            }
        }
        else -> key(packages) {
            val pager = rememberPagerState { packages.size }
            val preferences = LocalLiveEmotePreferences.current
            CompositionLocalProvider(LocalOverscrollFactory provides null) {
                Column(modifier.fillMaxSize()) {
                    LivePager(pager, preferences, Modifier.fillMaxWidth().weight(1f)) { page ->
                        val pack = packages[page]
                        val emotes = remember(pack) { pack.objects("emoticons") }
                        if (emotes.isNotEmpty()) {
                            val input = pack.isLiveEmoteInputPackage()
                            LiveEmoteGrid(emotes, if (input) 1 else 80, if (input) onChoose else onSendUnique)
                        }
                    }
                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.1f))
                    LiveEmoteTabs(packages, pager)
                    Spacer(
                        Modifier.windowInsetsPadding(
                            WindowInsets.navigationBarsIgnoringVisibility.only(WindowInsetsSides.Bottom),
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveEmoteGrid(emotes: List<JsonObject>, quality: Int, onTap: (JsonObject) -> Unit) {
    val width = emotes.first().liveEmoteScale("width")
    val height = emotes.first().liveEmoteScale("height")
    BoxWithConstraints(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(liveEmoteColumnCount(maxWidth.value - 24f, width * 40f)),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(emotes) { emote ->
                LiveEmoteCell(emote, width, height, quality) { onTap(emote) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LiveEmoteCell(emote: JsonObject, width: Float, height: Float, quality: Int, onTap: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val emoji = (emote["emoji"] as? JsonPrimitive)?.contentOrNull
    val url = emote.text("url")
    Box(Modifier.fillMaxWidth().height((height * 40f).dp), contentAlignment = Alignment.Center) {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
            state = rememberTooltipState(isPersistent = true),
            focusable = true,
            tooltip = {
                PlainTooltip(
                    caretShape = TooltipDefaults.caretShape(DpSize(14.dp, 8.dp)),
                    shape = RoundedCornerShape(8.dp),
                    contentColor = colors.onSurface,
                    containerColor = if (colors.surface.luminance() < 0.5f) colors.surfaceContainerHigh else colors.surface,
                    tonalElevation = 0.dp,
                    shadowElevation = 2.dp,
                ) {
                    Column(
                        Modifier.padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LiveEmoteImage(url, null, Modifier.size(70.dp))
                        if (emoji != null) Text(emoji.liveEmotePreviewLabel(), fontSize = 12.sp, lineHeight = 12.sp)
                    }
                }
            },
        ) {
            Box(
                Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp))
                    .clickable(role = Role.Button, onClick = onTap).padding(6.dp),
                contentAlignment = Alignment.Center,
            ) {
                LiveEmoteImage(url, emoji, Modifier.size((width * 38f).dp, (height * 38f).dp), quality)
            }
        }
    }
}

internal fun String.liveEmotePreviewLabel(): String {
    var start = 0
    var end = length
    for (index in lastIndex downTo 0) {
        when (this[index]) {
            '_', '|' -> {
                start = index + 1
                break
            }
            '[' -> start = index + 1
            ']' -> end = index
        }
    }
    return substring(start, end.coerceAtLeast(start))
}

@Composable
private fun LiveEmoteTabs(packages: List<JsonObject>, pager: PagerState) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val primary = MaterialTheme.colorScheme.primary
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val selected = pager.currentPage
    val viewport = scroll.viewportSize
    LaunchedEffect(pager, viewport, density, rtl) {
        if (viewport > 0) {
            val (firstCenter, step) = with(density) {
                val start = 52.dp.roundToPx() + if (rtl) 60.dp.roundToPx() else 0
                (start + 72.dp.roundToPx() / 2f) to 72.dp.roundToPx()
            }
            // Each update can be cancelled without stopping collection; a manual scroll takes precedence.
            snapshotFlow { pager.currentPage + pager.currentPageOffsetFraction }.collectLatest { page ->
                if (!scroll.isScrollInProgress) {
                    val center = firstCenter + step * page
                    scroll.scrollTo((center - viewport / 2f).roundToInt().coerceIn(0, scroll.maxValue))
                }
            }
        }
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(scroll).selectableGroup()
            .padding(start = 52.dp).padding(PaddingValues.Absolute(right = 60.dp))
            .drawWithContent {
                drawContent()
                val page = pager.currentPage + pager.currentPageOffsetFraction
                val from = floor(page)
                val fraction = (page - from).coerceIn(0f, 1f)
                val accelerate = 1f - cos((fraction * PI / 2).toFloat())
                val decelerate = sin((fraction * PI / 2).toFloat())
                val movingRight = page >= pager.settledPage
                val step = 72.dp.roundToPx()
                val start = (from + if (movingRight) accelerate else decelerate) * step + 16.dp.toPx()
                val end = (from + if (movingRight) decelerate else accelerate) * step + 56.dp.toPx()
                val x = if (layoutDirection == LayoutDirection.Ltr) start else size.width - end
                val y = size.height - 3.dp.toPx()
                clipRect {
                    drawRoundRect(primary, Offset(x, y), Size(end - start, 6.dp.toPx()), CornerRadius(3.dp.toPx()))
                }
            },
    ) {
        packages.forEachIndexed { index, pack ->
            Box(
                Modifier.size(72.dp, 42.dp)
                    .selectable(selected == index, role = Role.Tab, onClick = {
                        if (selected != index) scope.launch {
                            pager.animateScrollToPage(index, animationSpec = tween(300, easing = liveEmoteTabEasing))
                        }
                    })
                    .padding(bottom = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                LiveEmoteImage(
                    pack.text("current_cover"), "表情包 ${index + 1}", Modifier.size(24.dp), fit = ContentScale.Crop,
                )
            }
        }
    }
}

@Composable
internal fun LiveEmoteImage(
    src: String,
    label: String?,
    modifier: Modifier,
    quality: Int = 10,
    fit: ContentScale = ContentScale.Fit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val preferences = LocalLiveEmotePreferences.current
    val preferredQuality = preferences.int("defaultPicQa", 10)
    val dimColor = preferences.long("reduceLuxColor", 0xffffffffL)
    val filter = if (colors.surface.luminance() < 0.5f && dimColor != 0xffffffffL) {
        ColorFilter.tint(Color(dimColor), BlendMode.Modulate)
    } else null
    // mine_loading is the baseline loading.png already packaged by the host app.
    val placeholderId = remember(context) { context.resources.getIdentifier("mine_loading", "drawable", context.packageName) }
    val loadingArt = if (placeholderId != 0) painterResource(placeholderId) else null
    val backdrop = colors.inverseOnSurface.copy(alpha = 0.4f)
    val placeholder = remember(loadingArt, backdrop, filter) {
        object : Painter() {
            override val intrinsicSize: Size get() = Size.Unspecified
            override fun applyColorFilter(colorFilter: ColorFilter?): Boolean = true
            override fun DrawScope.onDraw() {
                drawRect(backdrop)
                loadingArt?.let { with(it) { draw(size, colorFilter = filter) } }
            }
        }
    }
    val model = remember(context, src, quality, preferredQuality) {
        liveEmoteImageUrl(src, quality, preferredQuality)?.let {
            ImageRequest.Builder(context).data(it).crossfade(120).build()
        }
    }
    AsyncImage(
        model = model,
        contentDescription = label,
        modifier = modifier,
        contentScale = fit,
        placeholder = placeholder,
        error = placeholder,
        fallback = placeholder,
        colorFilter = filter,
    )
}
