package com.opxl.sleepslide.domain.service

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Builds share links around a [MixLinkCodec] payload and pulls the payload back out of an
 * incoming link or Play install referrer. Pure Kotlin on purpose: `android.net.Uri` returns null
 * in JVM unit tests here (`unitTests.isReturnDefaultValues`), and this code must be tested.
 *
 * Uses the String-charset overloads of URLEncoder/URLDecoder; the Charset ones need API 33.
 */
object MixLinks {

    /** The release id. Debug builds share the same link: only a Play install can carry a referrer. */
    const val PLAY_PACKAGE = "com.opxl.sleepslide"
    const val PLAY_DETAILS_URL = "https://play.google.com/store/apps/details"

    /** Same base as `Routes.DEEP_LINK_BASE`; domain code cannot see presentation. */
    const val CUSTOM_SCHEME = "sleepslide"
    const val CUSTOM_HOST = "app"
    const val CUSTOM_PATH = "/mix"
    const val CUSTOM_PAYLOAD_PARAM = "m"

    /** Key of the payload inside the Play referrer string. */
    const val REFERRER_PAYLOAD_KEY = "ss_mix"

    /** Play Console groups installs by these UTM tags (Acquisition reports). */
    const val REFERRER_UTM = "utm_source=sleepslide&utm_medium=share&utm_campaign=mix"

    /** Longest link or referrer string looked at. Anything longer is never parsed. */
    const val MAX_URI_LENGTH = 2_000

    private const val UTF_8 = "UTF-8"

    /** The decoded referrer string Play hands back after install. */
    fun referrer(payload: String): String = "$REFERRER_UTM&$REFERRER_PAYLOAD_KEY=$payload"

    /** The link that goes in the share text (spec option A). */
    fun playLink(payload: String): String =
        "$PLAY_DETAILS_URL?id=$PLAY_PACKAGE&referrer=${URLEncoder.encode(referrer(payload), UTF_8)}"

    /** `sleepslide://app/mix?m=<payload>`: for adb, tests and (later) the App Link fallback. */
    fun customLink(payload: String): String =
        "$CUSTOM_SCHEME://$CUSTOM_HOST$CUSTOM_PATH?$CUSTOM_PAYLOAD_PARAM=${URLEncoder.encode(payload, UTF_8)}"

    /**
     * Reads an incoming link.
     * - `null`: not a mix link; let the normal deep-link handling have it.
     * - `""`: a mix link whose payload is missing, undecodable or too long. Still ours: show
     *   "couldn't read this mix" ([MixLinkCodec.decode] reports [MixLinkCodec.Reason.EMPTY]).
     * - otherwise the decoded payload, still untrusted, for [MixLinkCodec.decode].
     *
     * Only the custom scheme is recognised until https App Links exist (spec option B).
     */
    fun extractFromUri(uri: String?): String? {
        if (uri == null) return null
        val schemeEnd = uri.indexOf("://")
        if (schemeEnd <= 0 || !uri.substring(0, schemeEnd).equals(CUSTOM_SCHEME, ignoreCase = true)) return null

        val afterScheme = uri.substring(schemeEnd + 3).substringBefore('#')
        val authorityEnd = afterScheme.indexOfFirst { it == '/' || it == '?' }.let { if (it < 0) afterScheme.length else it }
        if (!afterScheme.substring(0, authorityEnd).equals(CUSTOM_HOST, ignoreCase = true)) return null

        val pathAndQuery = afterScheme.substring(authorityEnd)
        val path = pathAndQuery.substringBefore('?').trimEnd('/')
        if (path != CUSTOM_PATH) return null

        if (uri.length > MAX_URI_LENGTH) return ""
        val query = pathAndQuery.substringAfter('?', missingDelimiterValue = "")
        return queryValue(query, CUSTOM_PAYLOAD_PARAM)?.let(::decodeOrNull).orEmpty()
    }

    /**
     * Reads the Install Referrer string.
     * - `null`: no mix in it (organic install, a campaign link): do nothing.
     * - `""`: carries the mix key but the value is unusable, or the string is too long.
     * - otherwise the payload, still untrusted.
     */
    fun extractFromReferrer(referrer: String?): String? {
        if (referrer.isNullOrEmpty()) return null
        if (referrer.length > MAX_URI_LENGTH) {
            return if (referrer.contains("$REFERRER_PAYLOAD_KEY=")) "" else null
        }
        val value = queryValue(referrer, REFERRER_PAYLOAD_KEY) ?: return null
        // Play decodes the referrer once; decoding again is a no-op for a payload (no '%' or '+'
        // in its alphabet) and repairs one that some hop encoded twice.
        return decodeOrNull(value).orEmpty()
    }

    /** First value for [key] among `&`-separated `key=value` pairs; keys compared after decoding. */
    private fun queryValue(query: String, key: String): String? =
        query.split('&').firstNotNullOfOrNull { pair ->
            val eq = pair.indexOf('=')
            val rawKey = if (eq < 0) pair else pair.substring(0, eq)
            if (decodeOrNull(rawKey) == key) (if (eq < 0) "" else pair.substring(eq + 1)) else null
        }

    private fun decodeOrNull(value: String): String? =
        try {
            URLDecoder.decode(value, UTF_8)
        } catch (e: IllegalArgumentException) {
            null
        }
}
