package com.opxl.sleepslide.domain.service

import com.opxl.sleepslide.domain.model.Domain
import com.opxl.sleepslide.domain.model.ReceivedMix
import com.opxl.sleepslide.domain.model.SharedMix
import com.opxl.sleepslide.domain.repository.SoundRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Turns an untrusted payload from a share link into a [ReceivedMix]: decode with [MixLinkCodec],
 * then look every id up in this phone's sound table, so titles, asset paths and premium flags
 * come from here and never from the link.
 *
 * It does not gate. Premium layers stay in the result so the sheet can show them locked; the
 * Play action must still call [PlaybackGate.prepare].
 */
@Singleton
class ReceivedMixResolver @Inject constructor(
    private val soundRepository: SoundRepository,
) {

    sealed interface Result {
        /** Decoded. [ReceivedMix.isEmpty] when none of its sounds exist on this phone. */
        data class Ready(val received: ReceivedMix) : Result
        /** The link itself couldn't be read. */
        data class Unreadable(val reason: MixLinkCodec.Reason) : Result
    }

    /** Never throws for bad input. A failing sound lookup (database error) still propagates. */
    suspend fun resolve(rawPayload: String?): Result =
        when (val decoded = MixLinkCodec.decode(rawPayload)) {
            is MixLinkCodec.DecodeResult.Invalid -> Result.Unreadable(decoded.reason)
            is MixLinkCodec.DecodeResult.Valid   -> Result.Ready(resolve(decoded.mix, decoded.droppedCount))
        }

    suspend fun resolve(shared: SharedMix, droppedCount: Int = 0): ReceivedMix {
        val ids = shared.layers.map { it.soundId }
        // getByIds is an SQL IN query: no order guarantee, so match by id and keep link order.
        val known = soundRepository.getByIds(ids).associateBy { it.id }

        val layers = shared.layers
            .mapNotNull { layer -> known[layer.soundId]?.let { layer to it } }
            .mapIndexed { index, (layer, sound) ->
                Domain.SoundLayer(
                    sound    = sound,
                    volume   = layer.volume.coerceIn(0, 100) / 100f,
                    isMuted  = false,
                    position = index,
                )
            }

        return ReceivedMix(
            name         = MixLinkCodec.sanitizeName(shared.name),
            mix          = Domain.SoundMix(
                layers       = layers.take(MixLinkCodec.MAX_LAYERS),
                masterVolume = (shared.masterVolume ?: 100).coerceIn(0, 100) / 100f,
            ),
            unknownCount = shared.layers.size - layers.size,
            droppedCount = droppedCount,
        )
    }
}
