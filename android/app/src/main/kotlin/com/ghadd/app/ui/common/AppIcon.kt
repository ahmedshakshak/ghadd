package com.ghadd.app.ui.common

import android.content.pm.PackageManager
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.ghadd.app.data.AppEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

const val APP_ICON_IMAGE_TAG = "app_icon_image"
const val APP_ICON_LETTER_TAG = "app_icon_letter"

/** The largest tile in the app. One bitmap per app at this size; smaller tiles scale it down. */
val APP_ICON_SIZE = 34.dp

/**
 * App launcher icons, read on the phone from PackageManager. Nothing is downloaded.
 * The last [MAX_ICONS] apps stay in memory, so lists do not load them again (decisions 0026, 0045, amended).
 */
object AppIcons {
    private const val MAX_ICONS = 64
    private val cache = LruCache<String, ImageBitmap>(MAX_ICONS)

    fun cached(packageName: String): ImageBitmap? = cache.get(packageName)

    /** The app's icon at [sizePx], or null when the app is gone or hidden from Ghadd. Blocks: call it off the main thread. */
    fun load(
        packageManager: PackageManager,
        packageName: String,
        sizePx: Int,
    ): ImageBitmap? {
        cache.get(packageName)?.let { return it }
        val bitmap =
            runCatching { packageManager.getApplicationIcon(packageName).toBitmap(sizePx, sizePx).asImageBitmap() }
                .getOrNull() ?: return null
        cache.put(packageName, bitmap)
        return bitmap
    }
}

private sealed interface IconLoad {
    data object Loading : IconLoad

    data object Missing : IconLoad

    class Ready(
        val bitmap: ImageBitmap,
    ) : IconLoad
}

/**
 * The app's own launcher icon, read on the phone. The letter tile stays when the app is gone,
 * hidden from Ghadd or its icon fails to load. Decorative for TalkBack: the app's name is always next to it.
 */
@Composable
fun AppIcon(
    app: AppEntry,
    modifier: Modifier = Modifier,
    size: Dp = APP_ICON_SIZE,
) {
    val context = LocalContext.current
    val sizePx = with(LocalDensity.current) { APP_ICON_SIZE.roundToPx() }
    key(app.packageName) {
        val icon by produceState(AppIcons.cached(app.packageName)?.let(IconLoad::Ready) ?: IconLoad.Loading) {
            if (value != IconLoad.Loading) return@produceState
            value =
                withContext(Dispatchers.IO) { AppIcons.load(context.packageManager, app.packageName, sizePx) }
                    ?.let(IconLoad::Ready) ?: IconLoad.Missing
        }
        Box(modifier.size(size)) {
            when (val load = icon) {
                IconLoad.Loading -> Unit
                IconLoad.Missing -> LetterTile(app, Modifier.testTag(APP_ICON_LETTER_TAG), size)
                is IconLoad.Ready ->
                    Image(
                        load.bitmap,
                        contentDescription = null,
                        modifier =
                            Modifier
                                .size(size)
                                .clip(RoundedCornerShape(size * CORNER_SHARE))
                                .testTag(APP_ICON_IMAGE_TAG),
                    )
            }
        }
    }
}

/** A coloured tile with the app's first letter: the fallback of [AppIcon]. */
@Composable
private fun LetterTile(
    app: AppEntry,
    modifier: Modifier,
    size: Dp,
) {
    val color = TILE_COLORS[(app.packageName.hashCode() and Int.MAX_VALUE) % TILE_COLORS.size]
    // The letter keeps its share of the tile at every size and font scale.
    val letterSize = with(LocalDensity.current) { (size * LETTER_SHARE).toSp() }
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(size * CORNER_SHARE))
            .background(color)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(
            app.label.take(1).uppercase(),
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = letterSize,
            lineHeight = letterSize,
        )
    }
}

private const val LETTER_SHARE = 0.47f
private const val CORNER_SHARE = 0.3f

private val TILE_COLORS =
    listOf(
        Color(0xFF5B63B7),
        Color(0xFF3C8D5A),
        Color(0xFF4C7FB8),
        Color(0xFF7A7F86),
        Color(0xFFC2793A),
        Color(0xFF3E6F8E),
        Color(0xFF8E5A9E),
    )
