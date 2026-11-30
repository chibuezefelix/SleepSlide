package com.opxl.sleepslide.domain.service

import com.opxl.sleepslide.domain.model.SharedLayer
import com.opxl.sleepslide.domain.model.SharedMix
import com.opxl.sleepslide.domain.service.MixLinkCodec.DecodeResult
import com.opxl.sleepslide.domain.service.MixLinkCodec.Reason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class MixLinkCodecTest {

    private fun valid(raw: String?): DecodeResult.Valid {
        val result = MixLinkCodec.decode(raw)
        assertTrue("expected Valid for '$raw' but was $result", result is DecodeResult.Valid)
        return result as DecodeResult.Valid
    }

    private fun invalid(raw: String?, reason: Reason) =
        assertEquals(DecodeResult.Invalid(reason), MixLinkCodec.decode(raw))

    private fun b64(text: String) =
        Base64.getUrlEncoder().withoutPadding().encodeToString(text.toByteArray(Charsets.UTF_8))

    private val rainFanBrown = SharedMix(
        layers = listOf(SharedLayer("rain_window", 70), SharedLayer("fan", 40), SharedLayer("brown_noise", 25)),
        masterVolume = 80,
        name = "Rainy night",
    )

    // ── Round trip ──────────────────────────────────────────────────────────────

    @Test
    fun `encodes to the documented format`() {
        assertEquals(
            "1.rain_window:70,fan:40,brown_noise:25.m80.n${b64("Rainy night")}",
            MixLinkCodec.encode(rainFanBrown),
        )
    }

    @Test
    fun `round trip - three layers, master and name`() {
        val decoded = valid(MixLinkCodec.encode(rainFanBrown))
        assertEquals(rainFanBrown, decoded.mix)
        assertEquals(0, decoded.droppedCount)
    }

    @Test
    fun `round trip - one layer, no master, no name`() {
        val mix = SharedMix(listOf(SharedLayer("white_noise", 100)))
        assertEquals("1.white_noise:100", MixLinkCodec.encode(mix))
        assertEquals(mix, valid(MixLinkCodec.encode(mix)).mix)
    }

    @Test
    fun `round trip - non-Latin and emoji name`() {
        val mix = SharedMix(listOf(SharedLayer("pink_noise", 50)), name = "夜の雨 🌧️ Ночь")
        assertEquals(mix, valid(MixLinkCodec.encode(mix)).mix)
    }

    @Test
    fun `payload alphabet is URL-safe`() {
        val payload = MixLinkCodec.encode(rainFanBrown.copy(name = "夜の雨 + ü/?&="))!!
        assertTrue(payload, payload.all { it.isLetterOrDigit() || it in "._-:," })
    }

    // ── Encoder defends itself too ──────────────────────────────────────────────

    @Test
    fun `encode clamps volumes, skips bad and duplicate ids, keeps three`() {
        val mix = SharedMix(
            layers = listOf(
                SharedLayer("Bad Id", 10),
                SharedLayer("rain_light", 150),
                SharedLayer("rain_light", 20),
                SharedLayer("fan", -4),
                SharedLayer("stream", 30),
                SharedLayer("creek", 30),
            ),
            masterVolume = 300,
        )
        assertEquals("1.rain_light:100,fan:0,stream:30.m100", MixLinkCodec.encode(mix))
    }

    @Test
    fun `encode returns null when nothing can be shared`() {
        assertNull(MixLinkCodec.encode(SharedMix(emptyList())))
        assertNull(MixLinkCodec.encode(SharedMix(listOf(SharedLayer("../etc", 50)))))
    }

    @Test
    fun `encode drops a name that sanitises to nothing`() {
        assertEquals("1.fan:40", MixLinkCodec.encode(SharedMix(listOf(SharedLayer("fan", 40)), name = " \n‮ ")))
    }

    // ── Empty, length, version ──────────────────────────────────────────────────

    @Test
    fun `null, empty and blank are EMPTY`() {
        invalid(null, Reason.EMPTY)
        invalid("", Reason.EMPTY)
        invalid("   ", Reason.EMPTY)
    }

    @Test
    fun `length cap is checked before parsing`() {
        val atCap = "1.fan:40.n" + "A".repeat(MixLinkCodec.MAX_PAYLOAD_LENGTH - 10)
        assertEquals(MixLinkCodec.MAX_PAYLOAD_LENGTH, atCap.length)
        valid(atCap)
        invalid(atCap + "A", Reason.TOO_LONG)
        invalid("x".repeat(10_000), Reason.TOO_LONG)
    }

    @Test
    fun `unknown version is UNSUPPORTED_VERSION, not a crash`() {
        invalid("2.rain_window:70", Reason.UNSUPPORTED_VERSION)
        invalid("0.rain_window:70", Reason.UNSUPPORTED_VERSION)
        invalid("9999.anything at all", Reason.UNSUPPORTED_VERSION)
    }

    @Test
    fun `garbage version is MALFORMED`() {
        invalid("x.rain_window:70", Reason.MALFORMED)
        invalid(".rain_window:70", Reason.MALFORMED)
        invalid(".", Reason.MALFORMED)
        invalid("-1.fan:40", Reason.MALFORMED)
        invalid("99999.fan:40", Reason.MALFORMED)
        invalid("{\"layers\":[]}", Reason.MALFORMED)
    }

    @Test
    fun `no layer section is NO_LAYERS`() {
        invalid("1", Reason.NO_LAYERS)
        invalid("1.", Reason.NO_LAYERS)
        invalid("1..m50", Reason.NO_LAYERS)
    }

    // ── Layers ──────────────────────────────────────────────────────────────────

    @Test
    fun `ids with bad characters are dropped and counted`() {
        val decoded = valid("1.Rain:10,rain-window:20,a/x:30,ré:40,rain window:50,fan:60")
        assertEquals(listOf(SharedLayer("fan", 60)), decoded.mix.layers)
        assertEquals(5, decoded.droppedCount)
    }

    @Test
    fun `id length limit is 32`() {
        val ok = "a".repeat(MixLinkCodec.MAX_ID_LENGTH)
        val tooLong = "a".repeat(MixLinkCodec.MAX_ID_LENGTH + 1)
        val decoded = valid("1.$ok:10,$tooLong:20")
        assertEquals(listOf(SharedLayer(ok, 10)), decoded.mix.layers)
        assertEquals(1, decoded.droppedCount)
    }

    @Test
    fun `ten layers keep the first three and count seven dropped`() {
        val raw = "1." + (1..10).joinToString(",") { "s$it:$it" }
        val decoded = valid(raw)
        assertEquals(listOf("s1", "s2", "s3"), decoded.mix.layers.map { it.soundId })
        assertEquals(7, decoded.droppedCount)
    }

    @Test
    fun `duplicate ids are dropped, first one wins`() {
        val decoded = valid("1.fan:40,fan:90,rain_light:20")
        assertEquals(listOf(SharedLayer("fan", 40), SharedLayer("rain_light", 20)), decoded.mix.layers)
        assertEquals(1, decoded.droppedCount)
    }

    @Test
    fun `volumes - negative dropped, huge clamped, zero kept`() {
        val decoded = valid("1.a:-5,b:0,c:100,d:101")
        assertEquals(listOf(SharedLayer("b", 0), SharedLayer("c", 100), SharedLayer("d", 100)), decoded.mix.layers)
        assertEquals(1, decoded.droppedCount)

        assertEquals(100, valid("1.fan:99999").mix.layers.single().volume)
        assertEquals(1, valid("1.fan:123456,stream:5").droppedCount)   // 6 digits: malformed
    }

    @Test
    fun `layer without volume or with junk is dropped`() {
        val decoded = valid("1.fan,stream:,creek:x5,,pond:30")
        assertEquals(listOf(SharedLayer("pond", 30)), decoded.mix.layers)
        // "fan", "stream:", "creek:x5" and the empty segment are dropped
        assertEquals(4, decoded.droppedCount)
    }

    @Test
    fun `every layer bad is NO_LAYERS`() {
        invalid("1.BAD:1,also bad:2", Reason.NO_LAYERS)
    }

    // ── Master ──────────────────────────────────────────────────────────────────

    @Test
    fun `master is optional, clamped, and ignored when bad`() {
        assertNull(valid("1.fan:40").mix.masterVolume)
        assertEquals(100, valid("1.fan:40.m250").mix.masterVolume)
        assertEquals(0, valid("1.fan:40.m0").mix.masterVolume)
        assertNull(valid("1.fan:40.m-3").mix.masterVolume)
        assertNull(valid("1.fan:40.mloud").mix.masterVolume)
        assertEquals(0, valid("1.fan:40.mloud").droppedCount)
        assertEquals(30, valid("1.fan:40.m30.m90").mix.masterVolume)   // first wins
    }

    // ── Name ────────────────────────────────────────────────────────────────────

    @Test
    fun `name control and bidi characters are stripped, whitespace collapsed`() {
        val hostile = "‮Good\tnight\n\u0000 ⁦mix⁩\u0007  "
        assertEquals("Good night mix", valid("1.fan:40.n${b64(hostile)}").mix.name)
    }

    @Test
    fun `name is capped at 40 code points without splitting emoji`() {
        val long = "🌧".repeat(60)   // 240 UTF-8 bytes: inside the payload cap, past the name cap
        val name = valid("1.fan:40.n${b64(long)}").mix.name!!
        assertEquals(MixLinkCodec.MAX_NAME_CODE_POINTS, name.codePointCount(0, name.length))
        assertEquals("🌧".repeat(MixLinkCodec.MAX_NAME_CODE_POINTS), name)
    }

    @Test
    fun `bad name is dropped but the mix still decodes`() {
        assertNull(valid("1.fan:40.n!!notbase64").mix.name)
        assertNull(valid("1.fan:40.nA").mix.name)                 // impossible base64 length
        assertNull(valid("1.fan:40.n").mix.name)
        val invalidUtf8 = Base64.getUrlEncoder().withoutPadding().encodeToString(byteArrayOf(0xC3.toByte(), 0x28))
        assertNull(valid("1.fan:40.n$invalidUtf8").mix.name)
        assertNull(valid("1.fan:40.n${b64("\n\t‮")}").mix.name)   // nothing left after sanitising
    }

    @Test
    fun `unknown fields are skipped`() {
        val decoded = valid("1.fan:40.x123.m50.zzz")
        assertEquals(50, decoded.mix.masterVolume)
        assertEquals(0, decoded.droppedCount)
    }

    // ── Hostile odds and ends ───────────────────────────────────────────────────

    @Test
    fun `assorted hostile input never throws`() {
        val inputs = listOf(
            "1.fan:40\u0000", "1.%00", "1.fan:40;rm -rf", "1.\uD800", "﻿1.fan:40",
            "1." + ",".repeat(590), "1.fan:40." + ".".repeat(500), "1.:", "1.:::,,,", "1.n:1.n",
            "1.fan:40.n" + "_".repeat(580), "1.fan:40.n" + "-".repeat(3),
        )
        inputs.forEach { MixLinkCodec.decode(it) }   // any result is fine; an exception fails the test
    }

    @Test
    fun `sanitizeName handles null and blank`() {
        assertNull(MixLinkCodec.sanitizeName(null))
        assertNull(MixLinkCodec.sanitizeName("   "))
        assertEquals("Rain", MixLinkCodec.sanitizeName("  Rain  "))
    }
}
