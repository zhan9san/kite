package io.github.zhan9san.kite.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.zhan9san.kite.Picture
import io.github.zhan9san.kite.R
import io.github.zhan9san.kite.sampleSize
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Loads the bytes of a picture in the chat on screen. [connected] tries again what failed while offline. */
data class PictureSource(val connected: Boolean, val load: suspend (Picture) -> ByteArray)

val LocalPictures = staticCompositionLocalOf { PictureSource(false) { throw IOException("No chat is open") } }

/** The longest side, in pixels, of a decoded thumbnail and of a decoded full picture. */
private const val THUMBNAIL_PIXELS = 1024
private const val FULL_PIXELS = 4096

private sealed interface Loaded {
    data object Loading : Loaded
    data object Failed : Loaded
    data class Ready(val image: ImageBitmap) : Loaded
}

private fun decode(bytes: ByteArray, max: Int): ImageBitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, max) }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap() ?: throw IOException("Not a picture")
}

@Composable
private fun loadPicture(picture: Picture, max: Int, attempt: Int): Loaded {
    val source = LocalPictures.current
    var loaded by remember(picture.id) { mutableStateOf<Loaded>(Loaded.Loading) }
    LaunchedEffect(picture.id, attempt, source.connected) {
        if (loaded is Loaded.Ready) return@LaunchedEffect
        loaded = Loaded.Loading
        loaded = try {
            val bytes = source.load(picture)
            Loaded.Ready(withContext(Dispatchers.Default) { decode(bytes, max) })
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            Loaded.Failed
        }
    }
    return loaded
}

/** Thumbnails in a row that scrolls sideways; each loads once it comes into view, and opens when tapped. */
@Composable
fun PictureRow(pictures: List<Picture>, modifier: Modifier = Modifier) {
    if (pictures.isEmpty()) return
    var open by remember { mutableStateOf<Picture?>(null) }
    LazyRow(modifier, contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(pictures, key = { it.id }) { picture -> Thumbnail(picture) { open = picture } }
    }
    open?.let { FullPicture(it) { open = null } }
}

@Composable
private fun Thumbnail(picture: Picture, onOpen: () -> Unit) {
    var attempt by remember(picture.id) { mutableIntStateOf(0) }
    val loaded = loadPicture(picture, THUMBNAIL_PIXELS, attempt)
    val shape = RoundedCornerShape(8.dp)
    // The height is fixed, so the chat does not jump when a picture arrives.
    when (loaded) {
        is Loaded.Ready -> Image(
            loaded.image,
            contentDescription = stringResource(R.string.picture),
            contentScale = ContentScale.Fit,
            modifier = Modifier.height(180.dp).widthIn(max = 300.dp).clip(shape)
                .clickable(onClickLabel = stringResource(R.string.picture_open), onClick = onOpen),
        )
        else -> Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = shape) {
            Box(Modifier.size(180.dp), contentAlignment = Alignment.Center) {
                if (loaded is Loaded.Failed) {
                    TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.picture_failed)) }
                } else {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            }
        }
    }
}

/** A picture over the whole screen: pinch to zoom, drag to move, double-tap to zoom in or out. */
@Composable
private fun FullPicture(picture: Picture, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        val loaded = loadPicture(picture, FULL_PIXELS, 0)
        Box(
            Modifier.fillMaxSize().background(Color.Black)
                .pointerInput(Unit) {
                    detectTransformGestures { center, pan, zoom, _ ->
                        val next = (scale * zoom).coerceIn(1f, 8f)
                        // The point between the fingers stays under them.
                        val from = center - Offset(size.width / 2f, size.height / 2f)
                        val moved = from - (from - offset) * (next / scale) + pan
                        val x = size.width * (next - 1) / 2
                        val y = size.height * (next - 1) / 2
                        scale = next
                        offset = Offset(moved.x.coerceIn(-x, x), moved.y.coerceIn(-y, y))
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { tap ->
                        if (scale > 1f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 3f
                            offset = (Offset(size.width / 2f, size.height / 2f) - tap) * 2f
                        }
                    })
                },
            contentAlignment = Alignment.Center,
        ) {
            when (loaded) {
                is Loaded.Ready -> Image(
                    loaded.image,
                    contentDescription = stringResource(R.string.picture),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
                )
                Loaded.Failed -> Text(stringResource(R.string.picture_unavailable), color = Color.White)
                Loaded.Loading -> CircularProgressIndicator(color = Color.White)
            }
            Surface(
                color = Color.Black.copy(alpha = 0.6f),
                contentColor = Color.White,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(8.dp),
            ) {
                TextButton(onClick = onClose) { Text(stringResource(R.string.close), color = Color.White) }
            }
        }
    }
}
