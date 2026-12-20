package com.ghadd.app.ui.settings

import android.content.Context
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.PowerManager
import android.view.WindowManager
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import com.ghadd.app.R
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.RadioRow
import com.ghadd.app.ui.common.RowDivider
import com.ghadd.core.model.CoverLook
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.FrostAvailability
import com.ghadd.core.model.FrostStrength
import com.ghadd.core.model.ShieldMode
import com.ghadd.feature.shield.CoverColors
import com.ghadd.feature.shield.Pixelator
import kotlin.math.roundToInt
import com.ghadd.feature.shield.R as ShieldR

const val COVER_LOOK_STRENGTH_TAG = "cover_look_strength"
const val COVER_LOOK_PREVIEW_TAG = "cover_look_preview"

/** What the preview draws: the look the shield shows now, given the phone (decision 0061). */
enum class PreviewLook { SOLID, COARSE, FROSTED }

/** The look covers get now: Frosted only where the phone can blur; else the mode's standard look. */
fun previewLook(
    look: CoverLook,
    mode: ShieldMode,
    availability: FrostAvailability,
): PreviewLook =
    when {
        look == CoverLook.FROSTED && availability.available -> PreviewLook.FROSTED
        mode == ShieldMode.BLUR -> PreviewLook.COARSE
        else -> PreviewLook.SOLID
    }

/** The first option's name: Solid in the cover-first modes, Coarse blur in Blur after it shows. */
@StringRes
fun standardLookName(mode: ShieldMode): Int = if (mode == ShieldMode.BLUR) R.string.cover_look_coarse else R.string.cover_look_solid

/** Why Frosted cannot show now, or null when it can. [standard] names the look covers keep. */
@Composable
fun frostUnavailableText(
    availability: FrostAvailability,
    standard: String,
): String? =
    when (availability) {
        FrostAvailability.AVAILABLE -> null
        FrostAvailability.OLD_ANDROID -> stringResource(R.string.cover_look_unavailable_old, standard)
        FrostAvailability.BATTERY_SAVER -> stringResource(R.string.cover_look_unavailable_battery, standard)
        FrostAvailability.OFF_ON_PHONE -> stringResource(R.string.cover_look_unavailable_phone, standard)
    }

/**
 * Decision 0061: whether this phone can frost covers now. Follows blur going on or off, for
 * example with battery saver. Reads the activity's window manager.
 */
@Composable
fun rememberFrostAvailability(): FrostAvailability {
    val context = LocalContext.current
    var availability by remember { mutableStateOf(readFrostAvailability(context)) }
    DisposableEffect(context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return@DisposableEffect onDispose {}
        val windowManager = context.getSystemService(WindowManager::class.java)
        val listener = java.util.function.Consumer<Boolean> { availability = readFrostAvailability(context) }
        val added =
            try {
                windowManager?.addCrossWindowBlurEnabledListener(context.mainExecutor, listener)
                windowManager != null
            } catch (e: RuntimeException) {
                false
            }
        onDispose { if (added) windowManager?.removeCrossWindowBlurEnabledListener(listener) }
    }
    return availability
}

private fun readFrostAvailability(context: Context): FrostAvailability {
    val enabled =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            try {
                context.getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled == true
            } catch (e: RuntimeException) {
                false
            }
    val powerSave = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
    return FrostAvailability.of(Build.VERSION.SDK_INT, enabled, powerSave)
}

/** "How covers look": the two looks, the strength slider for Frosted, and a live preview (decision 0061). */
@Composable
internal fun CoverLookBlock(
    settings: FilterSettings,
    availability: FrostAvailability,
    onLook: (CoverLook) -> Unit,
    onStrength: (Int) -> Unit,
) {
    val mode = settings.shieldMode
    val standard = stringResource(standardLookName(mode))
    // The slider moves the preview at once; the setting is saved when the finger lifts.
    var dragging by remember { mutableStateOf<Float?>(null) }
    val strength = dragging?.roundToInt() ?: settings.frostStrength
    Block(R.string.cover_look_title) {
        Column(Modifier.selectableGroup()) {
            RadioRow(
                selected = settings.coverLook == CoverLook.STANDARD,
                onSelect = { onLook(CoverLook.STANDARD) },
                title = standard,
                description =
                    stringResource(if (mode == ShieldMode.BLUR) R.string.cover_look_coarse_desc else R.string.cover_look_solid_desc),
            )
            RadioRow(
                selected = settings.coverLook == CoverLook.FROSTED,
                onSelect = { onLook(CoverLook.FROSTED) },
                title = stringResource(R.string.cover_look_frosted),
                description = stringResource(R.string.cover_look_frosted_desc),
            )
        }
    }
    if (settings.coverLook == CoverLook.FROSTED) {
        RowDivider()
        StrengthBlock(strength, enabled = availability.available, onMove = { dragging = it }) {
            dragging?.let { onStrength(it.roundToInt()) }
            dragging = null
        }
    }
    RowDivider()
    Block(R.string.cover_look_preview) {
        val look = previewLook(settings.coverLook, mode, availability)
        CoverPreview(look, strength, Modifier.padding(top = 8.dp))
        if (settings.coverLook == CoverLook.FROSTED) {
            frostUnavailableText(availability, standard)?.let { Hint(it, Modifier.padding(top = 8.dp)) }
        }
    }
}

@Composable
private fun StrengthBlock(
    strength: Int,
    enabled: Boolean,
    onMove: (Float) -> Unit,
    onDone: () -> Unit,
) {
    val title = stringResource(R.string.cover_look_strength_slider)
    val state = "${strength.coerceIn(FrostStrength.MIN, FrostStrength.MAX)}%"
    Block(R.string.cover_look_strength, enabled = enabled) {
        Slider(
            value = strength.toFloat(),
            onValueChange = onMove,
            onValueChangeFinished = onDone,
            enabled = enabled,
            valueRange = FrostStrength.MIN.toFloat()..FrostStrength.MAX.toFloat(),
            steps = STRENGTH_STOPS - 2,
            modifier =
                Modifier.testTag(COVER_LOOK_STRENGTH_TAG).semantics {
                    contentDescription = title
                    stateDescription = state
                },
        )
        Row(Modifier.fillMaxWidth()) {
            Hint(stringResource(R.string.cover_look_strength_less), Modifier.weight(1f), enabled = enabled)
            Hint(stringResource(R.string.cover_look_strength_more), enabled = enabled)
        }
        Hint(stringResource(R.string.cover_look_strength_hint), Modifier.padding(top = 6.dp), enabled = enabled)
    }
}

/** Eleven stops: 0, 10, … 100. */
private const val STRENGTH_STOPS = 11

/**
 * Decision 0061: a drawn landscape with one cover in the middle, as the shield would draw it. The
 * frosted cover blurs the picture with `RenderEffect`, scaled from the screen to the preview's width.
 */
@Composable
fun CoverPreview(
    look: PreviewLook,
    strength: Int,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(R.string.cover_look_preview_desc)
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .aspectRatio(PREVIEW_RATIO)
            .clip(RoundedCornerShape(12.dp))
            .testTag(COVER_LOOK_PREVIEW_TAG)
            .semantics { contentDescription = description },
    ) {
        val coverWidth = maxWidth * COVER_SHARE_W
        val coverHeight = maxHeight * COVER_SHARE_H
        val coverLeft = (maxWidth - coverWidth) / 2
        val coverTop = (maxHeight - coverHeight) / 2
        val corner = CoverColors.PERSON_CORNER_DP.dp
        val landscape = painterResource(R.drawable.cover_preview_landscape)
        Image(landscape, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
        val density = LocalDensity.current
        when (look) {
            PreviewLook.SOLID ->
                Box(
                    Modifier
                        .offset(coverLeft, coverTop)
                        .size(coverWidth, coverHeight)
                        .background(Color(CoverColors.SOLID), RoundedCornerShape(corner)),
                )
            PreviewLook.FROSTED -> {
                val scale = if (screenWidth > 0.dp) maxWidth / screenWidth else 1f
                val radius: Dp = FrostStrength.radiusDp(strength).dp * scale
                val radiusPx = with(density) { radius.toPx() }
                val clip =
                    with(density) { CoverClip(coverLeft.toPx(), coverTop.toPx(), coverWidth.toPx(), coverHeight.toPx(), corner.toPx()) }
                Image(
                    landscape,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier =
                        Modifier
                            .matchParentSize()
                            // The clip stays sharp: it is drawn outside the blurred layer.
                            .drawWithContent { clipPath(clip.path()) { this@drawWithContent.drawContent() } }
                            .graphicsLayer {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && radiusPx > 0f) {
                                    renderEffect =
                                        RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP).asComposeRenderEffect()
                                }
                            },
                )
                Box(
                    Modifier
                        .offset(coverLeft, coverTop)
                        .size(coverWidth, coverHeight)
                        .background(Color(CoverColors.FROST_TINT), RoundedCornerShape(corner)),
                )
            }
            PreviewLook.COARSE -> {
                val context = LocalContext.current
                val w = with(density) { maxWidth.roundToPx() }
                val h = with(density) { maxHeight.roundToPx() }
                val image = remember(w, h) { landscapeBitmap(context, w, h) }
                if (image != null) {
                    val clip =
                        with(density) { CoverClip(coverLeft.toPx(), coverTop.toPx(), coverWidth.toPx(), coverHeight.toPx(), corner.toPx()) }
                    Box(Modifier.fillMaxSize().drawWithContent { drawCoarse(image, clip) })
                }
            }
        }
        if (look != PreviewLook.COARSE) {
            Image(
                painterResource(ShieldR.drawable.ghadd_shield_cover),
                contentDescription = null,
                modifier = Modifier.align(Alignment.Center).size(minOf(ICON_DP.dp, coverHeight / 3)),
            )
        }
    }
}

private class CoverClip(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val corner: Float,
) {
    fun path(): Path =
        Path().apply {
            addRoundRect(
                androidx.compose.ui.geometry
                    .RoundRect(left, top, left + width, top + height, CornerRadius(corner, corner)),
            )
        }
}

/** The shield's coarse blur (decision 0029): a few averaged blocks, drawn stretched and smoothed, under a tint. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCoarse(
    image: ImageBitmap,
    clip: CoverClip,
) {
    val longer = maxOf(clip.width, clip.height)
    val columns = (clip.width / longer * Pixelator.BLOCKS).roundToInt().coerceIn(1, Pixelator.BLOCKS)
    val rows = (clip.height / longer * Pixelator.BLOCKS).roundToInt().coerceIn(1, Pixelator.BLOCKS)
    val small = image.scaledRegion(clip, columns, rows)
    clipPath(clip.path()) {
        drawImage(
            small,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(columns, rows),
            dstOffset = IntOffset(clip.left.roundToInt(), clip.top.roundToInt()),
            dstSize = IntSize(clip.width.roundToInt(), clip.height.roundToInt()),
            filterQuality = FilterQuality.Low,
        )
        drawRect(Color(CoverColors.BLUR_TINT), Offset(clip.left, clip.top), Size(clip.width, clip.height))
    }
}

private fun ImageBitmap.scaledRegion(
    clip: CoverClip,
    columns: Int,
    rows: Int,
): ImageBitmap {
    val x = clip.left.roundToInt().coerceIn(0, width - 1)
    val y = clip.top.roundToInt().coerceIn(0, height - 1)
    val w = clip.width.roundToInt().coerceIn(1, width - x)
    val h = clip.height.roundToInt().coerceIn(1, height - y)
    val source = android.graphics.Bitmap.createBitmap(asAndroidBitmap(), x, y, w, h)
    return android.graphics.Bitmap
        .createScaledBitmap(source, columns, rows, true)
        .asImageBitmap()
}

private fun landscapeBitmap(
    context: Context,
    width: Int,
    height: Int,
): ImageBitmap? {
    if (width <= 0 || height <= 0) return null
    val drawable = ContextCompat.getDrawable(context, R.drawable.cover_preview_landscape) ?: return null
    // The same crop as the image above: fill the box, keep the ratio.
    val scale = maxOf(width / drawable.intrinsicWidth.toFloat(), height / drawable.intrinsicHeight.toFloat())
    val full = drawable.toBitmap((drawable.intrinsicWidth * scale).roundToInt(), (drawable.intrinsicHeight * scale).roundToInt())
    val x = ((full.width - width) / 2).coerceAtLeast(0)
    val y = ((full.height - height) / 2).coerceAtLeast(0)
    return android.graphics.Bitmap
        .createBitmap(full, x, y, minOf(width, full.width - x), minOf(height, full.height - y))
        .asImageBitmap()
}

private const val PREVIEW_RATIO = 16f / 9f
private const val COVER_SHARE_W = 0.42f
private const val COVER_SHARE_H = 0.62f
private const val ICON_DP = 40
