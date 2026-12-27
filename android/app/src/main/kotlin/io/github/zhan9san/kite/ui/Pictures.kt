package io.github.zhan9san.kite.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import io.github.zhan9san.kite.Picture
import io.github.zhan9san.kite.R
import io.github.zhan9san.kite.sampleSize
import io.github.zhan9san.kite.savePicture
import io.github.zhan9san.kite.savingNeedsPermission
import io.github.zhan9san.kite.shareIntent
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
    var menu by remember { mutableStateOf<PictureMenu?>(null) }
    val actions = rememberPictureActions()
    LazyRow(modifier, contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(pictures, key = { it.id }) { picture ->
            Thumbnail(picture, onOpen = { open = picture }, onMenu = { menu = PictureMenu(picture, it) })
        }
    }
    open?.let { picture ->
        FullPicture(picture, actions, onMenu = { menu = PictureMenu(picture, it) }, onClose = { open = null })
    }
    // After the full picture, so it opens over it.
    menu?.let { PictureSheet(it, actions) { menu = null } }
}

@Composable
private fun Thumbnail(picture: Picture, onOpen: () -> Unit, onMenu: (ImageBitmap) -> Unit) {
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
                .combinedClickable(
                    onClickLabel = stringResource(R.string.picture_open),
                    onLongClickLabel = stringResource(R.string.picture_options),
                    onLongClick = { onMenu(loaded.image) },
                    onClick = onOpen,
                ),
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

/**
 * A picture over the whole screen: pinch to zoom, drag to move, double-tap to zoom in or out,
 * tap to hide or show the buttons, long-press for the menu.
 */
@Composable
private fun FullPicture(picture: Picture, actions: PictureActions, onMenu: (ImageBitmap) -> Unit, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        var buttons by remember { mutableStateOf(true) }
        val haptics = LocalHapticFeedback.current
        val loaded = loadPicture(picture, FULL_PIXELS, 0)
        val ready by rememberUpdatedState(loaded as? Loaded.Ready)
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
                    detectTapGestures(
                        onTap = { if (ready != null) buttons = !buttons },
                        onLongPress = {
                            ready?.let {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onMenu(it.image)
                            }
                        },
                        onDoubleTap = { tap ->
                            if (scale > 1f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = 3f
                                offset = (Offset(size.width / 2f, size.height / 2f) - tap) * 2f
                            }
                        },
                    )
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
            if (buttons) {
                OverPicture(Modifier.align(Alignment.TopEnd)) {
                    TextButton(onClick = onClose) { Text(stringResource(R.string.close), color = Color.White) }
                }
            }
            if (buttons && loaded is Loaded.Ready) {
                OverPicture(Modifier.align(Alignment.BottomCenter)) {
                    PictureButton(R.drawable.ic_share, stringResource(R.string.picture_share)) { actions.share(picture) }
                    PictureButton(R.drawable.ic_file_download, stringResource(R.string.save)) { actions.save(picture) }
                }
            }
        }
    }
}

/** Buttons on a dark pill, readable over any picture. */
@Composable
private fun OverPicture(modifier: Modifier, buttons: @Composable RowScope.() -> Unit) {
    Surface(
        color = Color.Black.copy(alpha = 0.6f),
        contentColor = Color.White,
        shape = RoundedCornerShape(24.dp),
        modifier = modifier.safeDrawingPadding().padding(8.dp),
    ) { Row(content = buttons) }
}

@Composable
private fun PictureButton(icon: Int, label: String, onClick: () -> Unit) {
    TextButton(onClick, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
        Icon(painterResource(icon), contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
        Text(label, color = Color.White, modifier = Modifier.padding(start = 8.dp))
    }
}

private class PictureMenu(val picture: Picture, val preview: ImageBitmap)

/** What a long press on a picture offers. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PictureSheet(menu: PictureMenu, actions: PictureActions, onClose: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun choose(action: (Picture) -> Unit) {
        action(menu.picture)
        scope.launch { sheet.hide() }.invokeOnCompletion { onClose() }
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = sheet) {
        Row(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(
                menu.preview,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)),
            )
            Text(stringResource(R.string.picture), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 16.dp))
        }
        SheetRow(R.drawable.ic_share, stringResource(R.string.picture_share)) { choose(actions.share) }
        SheetRow(R.drawable.ic_file_download, stringResource(R.string.picture_save)) { choose(actions.save) }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SheetRow(icon: Int, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 24.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), contentDescription = null)
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 24.dp))
    }
}

/** Shares and saves pictures as the Mac sent them, not as shrunk for the screen. */
private class PictureActions(val share: (Picture) -> Unit, val save: (Picture) -> Unit)

@Composable
private fun rememberPictureActions(): PictureActions {
    val context = LocalContext.current
    val source by rememberUpdatedState(LocalPictures.current)
    // The screen's, so an action goes on when its picture scrolls away.
    val scope = LocalLifecycleOwner.current.lifecycleScope
    var working by remember { mutableStateOf(false) }
    var waiting by remember { mutableStateOf<Picture?>(null) }

    // A toast, because a snackbar would be under the full picture.
    fun say(text: Int) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    fun run(picture: Picture, failed: Int, action: suspend (ByteArray) -> Unit) {
        if (working) return
        working = true
        scope.launch {
            try {
                action(source.load(picture))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                say(failed)
            } finally {
                working = false
            }
        }
    }

    fun share(picture: Picture) = run(picture, R.string.picture_share_failed) { bytes ->
        context.startActivity(withContext(Dispatchers.IO) { shareIntent(context, bytes) })
    }

    fun save(picture: Picture) = run(picture, R.string.picture_save_failed) { bytes ->
        withContext(Dispatchers.IO) { savePicture(context, bytes) }
        say(R.string.picture_saved)
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        val picture = waiting
        waiting = null
        if (!allowed) say(R.string.picture_save_allow) else if (picture != null) save(picture)
    }
    return PictureActions(
        share = ::share,
        save = { picture ->
            val storage = Manifest.permission.WRITE_EXTERNAL_STORAGE
            if (savingNeedsPermission && ContextCompat.checkSelfPermission(context, storage) != PackageManager.PERMISSION_GRANTED) {
                waiting = picture
                permission.launch(storage)
            } else {
                save(picture)
            }
        },
    )
}
