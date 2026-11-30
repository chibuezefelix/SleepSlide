package com.opxl.sleepslide.domain.service

import com.opxl.sleepslide.domain.model.SharedLayer
import com.opxl.sleepslide.domain.model.SharedMix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class MixLinksTest {

    private val payload = "1.rain_window:70,fan:40,brown_noise:25.m80.nUmFpbnkgbmlnaHQ"

    /** What Play hands the app: the `referrer` query value, URL-decoded once. */
    private fun referrerFromPlayLink(link: String): String {
        val encoded = link.substringAfter("&referrer=")
        return URLDecoder.decode(encoded, "UTF-8")
    }

    // ── Play link ───────────────────────────────────────────────────────────────

    @Test
    fun `play link points at the release listing with an encoded referrer`() {
        val link = MixLinks.playLink(payload)
        assertTrue(link, link.startsWith("https://play.google.com/store/apps/details?id=com.opxl.sleepslide&referrer="))
        val referrerParam = link.substringAfter("&referrer=")
        assertTrue("referrer must be a single encoded query value", '&' !in referrerParam && '=' !in referrerParam)
    }

    @Test
    fun `play link round trips through the referrer`() {
        val referrer = referrerFromPlayLink(MixLinks.playLink(payload))
        assertEquals(MixLinks.referrer(payload), referrer)
        assertTrue(referrer.startsWith("utm_source=sleepslide&utm_medium=share&utm_campaign=mix&"))
        assertEquals(payload, MixLinks.extractFromReferrer(referrer))
    }

    @Test
    fun `worst-case play link stays well under 1000 characters`() {
        val worst = SharedMix(
            layers = listOf("a", "b", "c").map { SharedLayer(it.repeat(MixLinkCodec.MAX_ID_LENGTH), 100) },
            masterVolume = 100,
            name = "夜".repeat(MixLinkCodec.MAX_NAME_CODE_POINTS),
        )
        val link = MixLinks.playLink(MixLinkCodec.encode(worst)!!)
        assertTrue("length ${link.length}", link.length < 600)
    }

    // ── Referrer ────────────────────────────────────────────────────────────────

    @Test
    fun `referrer without the mix key is ignored`() {
        assertNull(MixLinks.extractFromReferrer(null))
        assertNull(MixLinks.extractFromReferrer(""))
        assertNull(MixLinks.extractFromReferrer("utm_source=google-play&utm_medium=organic"))
        assertNull(MixLinks.extractFromReferrer("ss_mixx=1.fan:40&xss_mix=1.fan:40"))
    }

    @Test
    fun `mix key is found anywhere among other pairs`() {
        assertEquals("1.fan:40", MixLinks.extractFromReferrer("ss_mix=1.fan:40&utm_source=x"))
        assertEquals("1.fan:40", MixLinks.extractFromReferrer("utm_source=x&gclid=abc&ss_mix=1.fan:40"))
    }

    @Test
    fun `a referrer encoded twice is repaired`() {
        assertEquals("1.fan:40,stream:5", MixLinks.extractFromReferrer("utm_source=x&ss_mix=1.fan%3A40%2Cstream%3A5"))
    }

    @Test
    fun `unusable mix value in the referrer is empty, not ignored`() {
        assertEquals("", MixLinks.extractFromReferrer("ss_mix"))
        assertEquals("", MixLinks.extractFromReferrer("ss_mix=%zz"))
        assertEquals("", MixLinks.extractFromReferrer("ss_mix=" + "a".repeat(MixLinks.MAX_URI_LENGTH)))
        assertNull(MixLinks.extractFromReferrer("utm_source=" + "a".repeat(MixLinks.MAX_URI_LENGTH)))
    }

    // ── Custom scheme ───────────────────────────────────────────────────────────

    @Test
    fun `custom link round trips`() {
        val link = MixLinks.customLink(payload)
        assertTrue(link, link.startsWith("sleepslide://app/mix?m="))
        assertEquals(payload, MixLinks.extractFromUri(link))
    }

    @Test
    fun `custom link tolerates case, trailing slash, extra params and a fragment`() {
        assertEquals("1.fan:40", MixLinks.extractFromUri("SleepSlide://APP/mix/?x=1&m=1.fan:40&m=1.stream:9#top"))
    }

    @Test
    fun `other links are not mix links`() {
        listOf(
            null,
            "",
            "sleepslide://app/player",
            "sleepslide://app/presets?autoPlay=false",
            "sleepslide://app/mixes?m=1.fan:40",
            "sleepslide://evil/mix?m=1.fan:40",
            "sleepslide:app/mix?m=1.fan:40",
            "https://play.google.com/store/apps/details?id=com.opxl.sleepslide",
            "https://example.com/mix?m=1.fan:40",   // https stays unrecognised until App Links (option B)
            "notaurl",
        ).forEach { assertNull("$it", MixLinks.extractFromUri(it)) }
    }

    @Test
    fun `mix link with a missing, bad or oversized payload is ours but empty`() {
        assertEquals("", MixLinks.extractFromUri("sleepslide://app/mix"))
        assertEquals("", MixLinks.extractFromUri("sleepslide://app/mix?x=1"))
        assertEquals("", MixLinks.extractFromUri("sleepslide://app/mix?m=%zz"))
        assertEquals("", MixLinks.extractFromUri("sleepslide://app/mix?m=" + "a".repeat(MixLinks.MAX_URI_LENGTH)))
    }

    @Test
    fun `extracted payloads still go through the codec`() {
        val hostile = MixLinks.extractFromUri("sleepslide://app/mix?m=9.x")
        assertEquals(MixLinkCodec.DecodeResult.Invalid(MixLinkCodec.Reason.UNSUPPORTED_VERSION), MixLinkCodec.decode(hostile))
        val empty = MixLinks.extractFromUri("sleepslide://app/mix")
        assertEquals(MixLinkCodec.DecodeResult.Invalid(MixLinkCodec.Reason.EMPTY), MixLinkCodec.decode(empty))
    }
}
