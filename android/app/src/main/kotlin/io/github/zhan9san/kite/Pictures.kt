package io.github.zhan9san.kite

import java.io.IOException
import java.util.Base64
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The largest picture the daemon sends. */
private const val MAX_PICTURE = 10 * 1024 * 1024L

/** How many bytes of pictures are kept in memory. */
private const val KEPT_BYTES = 32 * 1024 * 1024L

/**
 * The pictures of the current host's chats. [fetch] asks the Mac for one piece
 * of a picture, given its session, ID and offset. Pictures load one at a time
 * and piece by piece, so replies still stream while one loads.
 */
class Pictures(
    private val limit: Long = KEPT_BYTES,
    private val fetch: suspend (session: String, id: String, offset: Int) -> PicturePiece,
) {
    private val loading = Mutex()
    private val kept = LinkedHashMap<String, ByteArray>(16, 0.75f, true)

    suspend fun load(session: String, picture: Picture): ByteArray = loading.withLock {
        val key = "$session/${picture.id}"
        kept[key]?.let { return@withLock it }
        if (picture.size !in 1..MAX_PICTURE) throw IOException("The picture is too large")
        val bytes = ByteArray(picture.size.toInt())
        var at = 0
        while (at < bytes.size) {
            val piece = fetch(session, picture.id, at)
            val data = Base64.getDecoder().decode(piece.data)
            if (piece.size != picture.size || data.isEmpty() || at + data.size > bytes.size) throw IOException("The picture did not arrive whole")
            data.copyInto(bytes, at)
            at += data.size
        }
        kept[key] = bytes
        val oldest = kept.entries.iterator()
        var total = kept.values.sumOf { it.size.toLong() }
        while (total > limit && kept.size > 1) {
            total -= oldest.next().value.size
            oldest.remove()
        }
        bytes
    }

    suspend fun clear() = loading.withLock { kept.clear() }
}

/** An item's text without the "[image]" lines that stand for pictures shown next to it. */
fun textWithoutPictures(text: String?, pictures: List<Picture>): String? {
    if (text == null || pictures.isEmpty()) return text
    var left = pictures.size
    return text.lines().filterNot { it == "[image]" && left-- > 0 }.joinToString("\n")
}

/** How much to shrink a picture while decoding, as a power of two, so neither side is over [max]. */
fun sampleSize(width: Int, height: Int, max: Int): Int {
    var sample = 1
    while (maxOf(width, height) / sample > max) sample *= 2
    return sample
}
