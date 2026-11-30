package com.opxl.sleepslide.domain.model

/**
 * A mix as it travels inside a share link: catalogue sound ids and whole-number levels only.
 * No titles, paths or premium flags: the receiving phone looks those up in its own catalogue.
 *
 * Produced and read by [com.opxl.sleepslide.domain.service.MixLinkCodec]. It is deliberately not a
 * [Domain.SoundMix], because nothing in it has been checked against the catalogue yet.
 */
data class SharedMix(
    /** At most [com.opxl.sleepslide.domain.service.MixLinkCodec.MAX_LAYERS], unique ids, in slot order. */
    val layers: List<SharedLayer>,
    /** 0..100, or null when the link carries no master level. */
    val masterVolume: Int? = null,
    /** Already sanitised display name, or null for "make one from the sound names". */
    val name: String? = null,
)

/** [volume] is 0..100. */
data class SharedLayer(
    val soundId: String,
    val volume: Int,
)
