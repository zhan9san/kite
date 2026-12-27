package io.github.zhan9san.kite

import java.io.IOException
import java.time.LocalDateTime
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PicturesTest {
    private fun piece(data: ByteArray, size: Int) = PicturePiece(size.toLong(), Base64.getEncoder().encodeToString(data))

    @Test
    fun piecesAreJoinedAndKept() = runBlocking {
        val whole = ByteArray(10) { it.toByte() }
        val asked = mutableListOf<Int>()
        val pictures = Pictures { _, _, offset ->
            asked += offset
            piece(whole.copyOfRange(offset, minOf(offset + 4, 10)), 10)
        }
        val picture = Picture("a", "image/png", 10)
        assertArrayEquals(whole, pictures.load("s", picture))
        assertArrayEquals(whole, pictures.load("s", picture))
        assertEquals(listOf(0, 4, 8), asked)
        pictures.clear()
        pictures.load("s", picture)
        assertEquals(6, asked.size)
    }

    @Test
    fun theOldestIsDroppedOverTheLimit() = runBlocking {
        val asked = mutableListOf<String>()
        val pictures = Pictures(limit = 10) { _, id, _ ->
            asked += id
            piece(ByteArray(4), 4)
        }
        for (id in listOf("a", "b", "a", "c", "a", "b")) pictures.load("s", Picture(id, size = 4))
        assertEquals(listOf("a", "b", "c", "b"), asked)
    }

    @Test
    fun badPiecesFail() {
        fun load(picture: Picture, piece: PicturePiece) = runBlocking { Pictures { _, _, _ -> piece }.load("s", picture) }
        assertThrows(IOException::class.java) { load(Picture("a", size = 4), piece(ByteArray(0), 4)) }
        assertThrows(IOException::class.java) { load(Picture("a", size = 4), piece(ByteArray(5), 4)) }
        assertThrows(IOException::class.java) { load(Picture("a", size = 4), piece(ByteArray(4), 9)) }
        assertThrows(IOException::class.java) { load(Picture("a", size = Long.MAX_VALUE), piece(ByteArray(4), 4)) }
    }

    @Test
    fun placeholdersGoOnlyForPicturesShown() {
        val one = listOf(Picture("a", size = 1))
        assertEquals("Look", textWithoutPictures("Look\n[image]", one))
        assertEquals("Look\n[image]", textWithoutPictures("Look\n[image]\n[image]", one))
        assertEquals("[image]", textWithoutPictures("[image]", emptyList()))
    }

    @Test
    fun largePicturesShrinkWhileDecoding() {
        assertEquals(1, sampleSize(1000, 500, 1024))
        assertEquals(2, sampleSize(1080, 2400, 1200))
        assertEquals(4, sampleSize(1080, 2400, 1024))
    }

    @Test
    fun theFormatComesFromTheFirstBytes() {
        fun format(vararg bytes: Int) = pictureFormat(ByteArray(bytes.size) { bytes[it].toByte() })
        assertEquals(PictureFormat.Png, format(0x89, 0x50, 0x4E, 0x47, 0x0D))
        assertEquals(PictureFormat.Jpeg, format(0xFF, 0xD8, 0xFF, 0xE0))
        assertEquals(PictureFormat.Gif, pictureFormat("GIF89a".toByteArray()))
        assertEquals(PictureFormat.Webp, pictureFormat("RIFF1234WEBPVP8 ".toByteArray()))
        assertEquals(null, pictureFormat("RIFF1234WAVE".toByteArray()))
        assertEquals(null, pictureFormat("<svg>".toByteArray()))
        assertEquals(null, pictureFormat(ByteArray(0)))
    }

    @Test
    fun savedPicturesAreNamedAfterTheTime() {
        val time = LocalDateTime.of(2026, 1, 2, 3, 4, 5, 6_000_000)
        assertEquals("Kite-20260102-030405-006.jpg", pictureName(PictureFormat.Jpeg, time))
    }

    @Test
    fun itemsWithoutPicturesStillDecode() {
        assertEquals(emptyList<Picture>(), KiteJson.decodeFromString(Item.serializer(), """{"kind":"tool","id":"t"}""").pictures)
        val item = KiteJson.decodeFromString(Item.serializer(), """{"kind":"tool","id":"t","pictures":[{"id":"t:0","type":"image/png","size":3}]}""")
        assertEquals(listOf(Picture("t:0", "image/png", 3)), item.pictures)
    }
}
