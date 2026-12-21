package com.ghadd.app.ui.settings

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import com.ghadd.app.R
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.RadioRow
import com.ghadd.app.ui.common.RowDivider
import com.ghadd.core.model.BlurStrength
import com.ghadd.core.model.CoverLook
import com.ghadd.core.model.FilterSettings
import com.ghadd.feature.shield.BlurPatch
import com.ghadd.feature.shield.CoverBlur
import com.ghadd.feature.shield.CoverColors
import kotlin.math.roundToInt
import com.ghadd.feature.shield.R as ShieldR

const val COVER_LOOK_STRENGTH_TAG = "cover_look_strength"
const val COVER_LOOK_PREVIEW_TAG = "cover_look_preview"

/** "How covers look": Solid or Blurred, the strength slider for Blurred, and a live preview (decision 0061). */
@Composable
internal fun CoverLookBlock(
    settings: FilterSettings,
    onLook: (CoverLook) -> Unit,
    onStrength: (Int) -> Unit,
) {
    val look = settings.coverLookEffective
    // The slider moves the preview at once; the setting is saved when the finger lifts.
    var dragging by remember { mutableStateOf<Float?>(null) }
    val strength = dragging?.roundToInt() ?: settings.blurStrength
    Block(R.string.cover_look_title) {
        Column(Modifier.selectableGroup()) {
            RadioRow(
                selected = look == CoverLook.SOLID,
                onSelect = { onLook(CoverLook.SOLID) },
                title = stringResource(R.string.cover_look_solid),
                description = stringResource(R.string.cover_look_solid_desc),
            )
            RadioRow(
                selected = look == CoverLook.BLURRED,
                onSelect = { onLook(CoverLook.BLURRED) },
                title = stringResource(R.string.cover_look_blurred),
                description = stringResource(R.string.cover_look_blurred_desc),
            )
        }
    }
    if (look == CoverLook.BLURRED) {
        RowDivider()
        StrengthBlock(strength, onMove = { dragging = it }) {
            dragging?.let { onStrength(it.roundToInt()) }
            dragging = null
        }
    }
    RowDivider()
    Block(R.string.cover_look_preview) {
        CoverPreview(look, strength, Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun StrengthBlock(
    strength: Int,
    onMove: (Float) -> Unit,
    onDone: () -> Unit,
) {
    val title = stringResource(R.string.cover_look_strength_slider)
    val state = "${strength.coerceIn(BlurStrength.MIN, BlurStrength.MAX)}%"
    Block(R.string.cover_look_strength) {
        Slider(
            value = strength.toFloat(),
            onValueChange = onMove,
            onValueChangeFinished = onDone,
            valueRange = BlurStrength.MIN.toFloat()..BlurStrength.MAX.toFloat(),
            steps = STRENGTH_STOPS - 2,
            modifier =
                Modifier.testTag(COVER_LOOK_STRENGTH_TAG).semantics {
                    contentDescription = title
                    stateDescription = state
                },
        )
        Row(Modifier.fillMaxWidth()) {
            Hint(stringResource(R.string.cover_look_strength_less), Modifier.weight(1f))
            Hint(stringResource(R.string.cover_look_strength_more))
        }
        Hint(stringResource(R.string.cover_look_strength_hint), Modifier.padding(top = 6.dp))
    }
}

/** Eleven stops: 0, 10, … 100. */
private const val STRENGTH_STOPS = 11

/**
 * Decision 0061: a drawn landscape with one cover in the middle, as the shield would draw it. The
 * blurred cover uses the shield's own blur ([CoverBlur]), with cells scaled from the screen to the
 * preview's width.
 */
@Composable
fun CoverPreview(
    look: CoverLook,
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
        Image(
            painterResource(R.drawable.cover_preview_landscape),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize(),
        )
        when (look) {
            CoverLook.SOLID -> {
                Box(
                    Modifier
                        .offset(coverLeft, coverTop)
                        .size(coverWidth, coverHeight)
                        .background(Color(CoverColors.SOLID), RoundedCornerShape(corner)),
                )
                Image(
                    painterResource(ShieldR.drawable.ghadd_shield_cover),
                    contentDescription = null,
                    modifier = Modifier.align(Alignment.Center).size(minOf(ICON_DP.dp, coverHeight / 3)),
                )
            }
            CoverLook.BLURRED -> {
                val context = LocalContext.current
                val density = LocalDensity.current
                val w = with(density) { maxWidth.roundToPx() }
                val h = with(density) { maxHeight.roundToPx() }
                val landscape = remember(w, h) { landscapePixels(context, w, h) }
                if (landscape != null) {
                    val cover =
                        with(density) {
                            RoundRect(
                                coverLeft.toPx(),
                                coverTop.toPx(),
                                (coverLeft + coverWidth).toPx(),
                                (coverTop + coverHeight).toPx(),
                                CornerRadius(corner.toPx()),
                            )
                        }
                    val scale = if (screenWidth > 0.dp) maxWidth / screenWidth else 1f
                    val cell = with(density) { (BlurStrength.cellDp(strength) * scale).dp.toPx() }
                    val blurred = remember(landscape, cover, cell) { landscape.blur(cover, cell) }
                    if (blurred != null) Canvas(Modifier.fillMaxSize()) { drawBlurred(blurred, cover) }
                }
            }
        }
    }
}

/** The landscape's pixels at the preview's size, cropped like the image above. */
private class Landscape(
    val pixels: IntArray,
    val width: Int,
    val height: Int,
) {
    /** The shield's blur of [cover], as a small image. */
    fun blur(
        cover: RoundRect,
        cell: Float,
    ): ImageBitmap? {
        val patch: BlurPatch =
            CoverBlur.shrink(pixels, width, height, cover.left, cover.top, cover.right, cover.bottom, cell, BlurStrength.PASSES)
                ?: return null
        return Bitmap
            .createBitmap(patch.pixels, patch.columns, patch.rows, Bitmap.Config.ARGB_8888)
            .asImageBitmap()
    }
}

/** Like the overlay: the small image stretched with filtering, clipped to the cover, under the tint. */
private fun DrawScope.drawBlurred(
    image: ImageBitmap,
    cover: RoundRect,
) {
    val path = Path().apply { addRoundRect(cover) }
    clipPath(path) {
        drawImage(
            image,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(image.width, image.height),
            dstOffset = IntOffset(cover.left.roundToInt(), cover.top.roundToInt()),
            dstSize = IntSize(cover.width.roundToInt(), cover.height.roundToInt()),
            filterQuality = FilterQuality.Low,
        )
        drawRect(Color(CoverColors.BLUR_TINT), Offset(cover.left, cover.top), Size(cover.width, cover.height))
    }
}

private fun landscapePixels(
    context: Context,
    width: Int,
    height: Int,
): Landscape? {
    if (width <= 0 || height <= 0) return null
    val drawable = ContextCompat.getDrawable(context, R.drawable.cover_preview_landscape) ?: return null
    // The same crop as the image above: fill the box, keep the ratio.
    val scale = maxOf(width / drawable.intrinsicWidth.toFloat(), height / drawable.intrinsicHeight.toFloat())
    val full = drawable.toBitmap((drawable.intrinsicWidth * scale).roundToInt(), (drawable.intrinsicHeight * scale).roundToInt())
    val x = ((full.width - width) / 2).coerceAtLeast(0)
    val y = ((full.height - height) / 2).coerceAtLeast(0)
    val w = minOf(width, full.width - x)
    val h = minOf(height, full.height - y)
    val pixels = IntArray(w * h)
    full.getPixels(pixels, 0, w, x, y, w, h)
    return Landscape(pixels, w, h)
}

private const val PREVIEW_RATIO = 16f / 9f
private const val COVER_SHARE_W = 0.42f
private const val COVER_SHARE_H = 0.62f
private const val ICON_DP = 40
