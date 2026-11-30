package com.opxl.sleepslide.domain.model

/**
 * A mix from a share link after it was checked against this phone's catalogue: what the
 * "Mix from a friend" sheet shows. Built by [com.opxl.sleepslide.domain.service.ReceivedMixResolver].
 *
 * Nothing here has been through [com.opxl.sleepslide.domain.service.PlaybackGate] yet. Premium
 * layers are still in [mix]; playing it must go through the gate like every other launch.
 */
data class ReceivedMix(
    /** Sanitised name from the link, or null: the UI then builds one from the sound names. */
    val name: String?,
    /** Known sounds only, in link order, positions 0..n. Empty when no sound is known here. */
    val mix: Domain.SoundMix,
    /** Ids this app version doesn't have (a newer app's sound, or a retired one). */
    val unknownCount: Int,
    /** Layers the codec left out: malformed, duplicated or past the layer limit. */
    val droppedCount: Int,
) {
    val isEmpty: Boolean get() = mix.isEmpty

    /** Premium sounds in the mix, whatever the tier. Use [Domain.lockedLayers] for the tier's view. */
    val premiumSounds: List<Domain.Sound> get() = mix.layers.map { it.sound }.filter { it.isPremium }

    /** Layers that didn't make it, for "1 sound from this mix isn't in your version". */
    val leftOutCount: Int get() = unknownCount + droppedCount
}
