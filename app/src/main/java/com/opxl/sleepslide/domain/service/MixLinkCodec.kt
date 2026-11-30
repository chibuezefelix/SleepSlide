package com.opxl.sleepslide.domain.service

import com.opxl.sleepslide.domain.model.SharedLayer
import com.opxl.sleepslide.domain.model.SharedMix
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Base64

/**
 * The compact, versioned text form of a [SharedMix] used in share links.
 *
 * ```
 * payload := "1" "." layers [ ".m" VOL ] [ ".n" NAME_B64 ]
 * layers  := layer ( "," layer )*
 * layer   := ID ":" VOL
 * ID      := [a-z0-9_]{1,32}
 * VOL     := [0-9]{1,5}, clamped to 0..100
 * NAME_B64:= base64url, no padding, of the UTF-8 name
 * example : 1.rain_window:70,fan:40,brown_noise:25.m80.nUmFpbnkgbmlnaHQ
 * ```
 * Every character is URL-safe and survives any number of URL encode/decode passes (outer link,
 * Play referrer string, the Install Referrer API), which is why the name is base64url.
 *
 * **Wire-format rules. Do not break them.**
 * - Sound ids from `BundledSoundCatalogue` *are* the wire format. A shipped id must never be
 *   renamed or reused for a different sound; retire it instead. Old links keep naming it.
 * - Changing the grammar needs a new version number. Version 1 must stay decodable forever.
 *   Unknown `.x` fields after the layers are ignored, so a field can be added to version 1 only if
 *   older apps may safely skip it.
 *
 * All input to [decode] is untrusted: it comes from links anyone can write. [decode] never throws.
 */
object MixLinkCodec {

    const val VERSION = 1
    /** Longest payload [decode] will look at. Checked before any parsing. */
    const val MAX_PAYLOAD_LENGTH = 600
    const val MAX_LAYERS = 3
    const val MAX_ID_LENGTH = 32
    const val MAX_NAME_CODE_POINTS = 40

    sealed interface DecodeResult {
        /** [droppedCount]: layers left out because they were malformed, duplicated or beyond [MAX_LAYERS]. */
        data class Valid(val mix: SharedMix, val droppedCount: Int) : DecodeResult
        data class Invalid(val reason: Reason) : DecodeResult
    }

    enum class Reason { EMPTY, TOO_LONG, MALFORMED, UNSUPPORTED_VERSION, NO_LAYERS }

    private const val FIELD_SEPARATOR = '.'
    private const val LAYER_SEPARATOR = ','
    private const val VOLUME_SEPARATOR = ':'
    private const val MASTER_FIELD = 'm'
    private const val NAME_FIELD = 'n'

    private val ID = Regex("[a-z0-9_]{1,$MAX_ID_LENGTH}")
    private val LAYER = Regex("([a-z0-9_]{1,$MAX_ID_LENGTH}):([0-9]{1,5})")
    private val VOLUME = Regex("[0-9]{1,5}")
    private val VERSION_DIGITS = Regex("[0-9]{1,4}")
    private val BASE64URL = Regex("[A-Za-z0-9_-]+")

    /** C0/C1 controls (incl. newlines, tabs) and bidi overrides/isolates that could reorder shown text. */
    private val UNSAFE_NAME_CHARS = Regex("[\\p{Cc}\\u202A-\\u202E\\u2066-\\u2069]")
    private val WHITESPACE_RUN = Regex("(?U)\\s+")

    /**
     * Encodes [mix]. Defensive about its input like [decode] is: invalid ids, duplicates and
     * layers past [MAX_LAYERS] are skipped, volumes clamped, the name sanitised.
     * Returns null when no layer is left to share.
     */
    fun encode(mix: SharedMix): String? {
        val layers = mix.layers
            .filter { ID.matches(it.soundId) }
            .distinctBy { it.soundId }
            .take(MAX_LAYERS)
        if (layers.isEmpty()) return null

        return buildString {
            append(VERSION).append(FIELD_SEPARATOR)
            layers.joinTo(this, separator = LAYER_SEPARATOR.toString()) {
                "${it.soundId}$VOLUME_SEPARATOR${it.volume.coerceIn(0, 100)}"
            }
            mix.masterVolume?.let { append(FIELD_SEPARATOR).append(MASTER_FIELD).append(it.coerceIn(0, 100)) }
            sanitizeName(mix.name)?.let { name ->
                val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(name.toByteArray(Charsets.UTF_8))
                append(FIELD_SEPARATOR).append(NAME_FIELD).append(b64)
            }
        }
    }

    fun decode(raw: String?): DecodeResult = try {
        decodeUnchecked(raw)
    } catch (e: Exception) {
        // Safety net only: every known bad input is handled explicitly below.
        DecodeResult.Invalid(Reason.MALFORMED)
    }

    private fun decodeUnchecked(raw: String?): DecodeResult {
        if (raw.isNullOrBlank()) return DecodeResult.Invalid(Reason.EMPTY)
        if (raw.length > MAX_PAYLOAD_LENGTH) return DecodeResult.Invalid(Reason.TOO_LONG)

        val fields = raw.split(FIELD_SEPARATOR)
        val version = fields[0]
        if (!VERSION_DIGITS.matches(version)) return DecodeResult.Invalid(Reason.MALFORMED)
        if (version.toInt() != VERSION) return DecodeResult.Invalid(Reason.UNSUPPORTED_VERSION)

        val layerField = fields.getOrNull(1).orEmpty()
        if (layerField.isEmpty()) return DecodeResult.Invalid(Reason.NO_LAYERS)

        val kept = ArrayList<SharedLayer>(MAX_LAYERS)
        var dropped = 0
        for (segment in layerField.split(LAYER_SEPARATOR)) {
            val match = LAYER.matchEntire(segment)
            when {
                match == null                                     -> dropped++
                kept.size == MAX_LAYERS                           -> dropped++
                kept.any { it.soundId == match.groupValues[1] }   -> dropped++
                else -> kept += SharedLayer(
                    soundId = match.groupValues[1],
                    volume  = match.groupValues[2].toInt().coerceIn(0, 100),
                )
            }
        }
        if (kept.isEmpty()) return DecodeResult.Invalid(Reason.NO_LAYERS)

        var master: Int? = null
        var name: String? = null
        var seenMaster = false
        var seenName = false
        for (field in fields.drop(2)) {
            if (field.isEmpty()) continue
            val value = field.substring(1)
            when (field[0]) {
                MASTER_FIELD -> if (!seenMaster) {
                    seenMaster = true
                    if (VOLUME.matches(value)) master = value.toInt().coerceIn(0, 100)
                }
                NAME_FIELD -> if (!seenName) {
                    seenName = true
                    name = decodeName(value)
                }
                else -> Unit   // a field from a later app version: skip it
            }
        }

        return DecodeResult.Valid(SharedMix(kept, master, name), dropped)
    }

    private fun decodeName(b64: String): String? {
        if (!BASE64URL.matches(b64)) return null
        val bytes = runCatching { Base64.getUrlDecoder().decode(b64) }.getOrNull() ?: return null
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (e: CharacterCodingException) {
            return null
        }
        return sanitizeName(text)
    }

    /**
     * Removes control and bidi-override characters, collapses whitespace, trims and caps at
     * [MAX_NAME_CODE_POINTS] without splitting a surrogate pair. Null when nothing is left.
     */
    fun sanitizeName(name: String?): String? {
        if (name == null) return null
        // Whitespace first, so a newline or tab becomes a space instead of gluing words together.
        val cleaned = name
            .replace(WHITESPACE_RUN, " ")
            .replace(UNSAFE_NAME_CHARS, "")
            .replace(WHITESPACE_RUN, " ")
            .trim()
        val capped = if (cleaned.codePointCount(0, cleaned.length) > MAX_NAME_CODE_POINTS) {
            cleaned.substring(0, cleaned.offsetByCodePoints(0, MAX_NAME_CODE_POINTS)).trimEnd()
        } else {
            cleaned
        }
        return capped.ifEmpty { null }
    }
}
