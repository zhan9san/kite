package io.github.zhan9san.kite

import io.tailcat.NodePrivateKey
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {
    @Test
    fun theFingerprintIsTheCodeKitePairShowsForThisKey() {
        val key = NodePrivateKey.generate()
        val hex = key.publicKey.rawValue.joinToString("") { "%02x".format(it) }
        // The daemon gets the key as Tailcat's "nodekey:<hex>" and shows its first 16 hex digits.
        assertEquals("nodekey:$hex", key.publicKey.toString())
        assertEquals(hex.take(16).chunked(4).joinToString(" "), key.fingerprint())
        assertTrue(Regex("[0-9a-f]{4}( [0-9a-f]{4}){3}").matches(key.fingerprint()))
    }

    @Test
    fun pairLinksParse() {
        val link = PairLink.parse(" kite://pair?addr=tc1abc-def&code=k3y9&mac=Jack%27s+Mac ")
        assertEquals(PairLink("tc1abc-def", "k3y9", "Jack's Mac"), link)
        assertNull(PairLink.parse("https://example.com/?addr=tc1&code=x"))
        assertNull(PairLink.parse("kite://pair?addr=nottc&code=x"))
        assertNull(PairLink.parse("kite://pair?addr=tc1"))
        assertEquals("Mac", PairLink.parse("kite://pair?addr=tc1&code=c")?.mac)
    }

    @Test
    fun callFramesAndReplies() {
        val line = callFrame("p1", "send", buildJsonObject {
            put("session", "s")
            put("text", "hi\nthere")
        })
        assertTrue(!line.contains('\n'))
        val frame = KiteJson.decodeFromString(Frame.serializer(), line)
        assertEquals("call", frame.type)
        assertEquals("p1", frame.id)
        val ok = KiteJson.decodeFromString(Frame.serializer(), """{"v":1,"type":"reply","id":"p1","body":{"ok":true,"result":{"session":"x"}}}""")
        assertEquals("x", replyResult(ok).getOrThrow()!!.decode<NewResult>().session)
        val bad = KiteJson.decodeFromString(Frame.serializer(), """{"v":1,"type":"reply","id":"p2","body":{"ok":false,"error":"nope"}}""")
        assertEquals("nope", replyResult(bad).exceptionOrNull()?.message)
    }

    @Test
    fun hostIdIsOptional() {
        val hello = KiteJson.decodeFromString(Hello.serializer(), """{"mac":"Mac","hostId":"ab12","version":"0.1.1","protocol":1,"root":"~","device":"d1"}""")
        assertEquals("ab12", hello.hostId)
        assertNull(KiteJson.decodeFromString(Hello.serializer(), """{"mac":"Mac","version":"0.1.1","root":"~","device":"d1"}""").hostId)
        assertNull(KiteJson.decodeFromString(PairResult.serializer(), """{"address":"tc1","mac":"Mac","device":"d1"}""").hostId)
    }

    @Test
    fun stringTreatsJsonNullAsMissing() {
        assertNull(eventBody("""{"text":null}""").string("text"))
        assertEquals("a", eventBody("""{"text":"a"}""").string("text"))
    }

    @Test
    fun markdownBlocks() {
        val blocks = markdownBlocks("# Title\n\nSome **bold**\ntext.\n\n- one\n  - two\n1. first\n\n```kotlin\nval x = 1\n```\n> quoted")
        assertEquals(
            listOf(
                Block.Heading(1, "Title"),
                Block.Paragraph("Some **bold**\ntext."),
                Block.Bullet("•", "one", 0),
                Block.Bullet("•", "two", 1),
                Block.Bullet("1.", "first", 0),
                Block.Code("val x = 1", "kotlin"),
                Block.Quote("quoted"),
            ),
            blocks,
        )
    }
}
