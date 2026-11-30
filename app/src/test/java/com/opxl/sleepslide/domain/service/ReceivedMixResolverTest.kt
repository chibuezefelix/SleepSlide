package com.opxl.sleepslide.domain.service

import com.opxl.sleepslide.domain.model.Domain
import com.opxl.sleepslide.domain.model.Domain.lockedLayers
import com.opxl.sleepslide.domain.model.SharedLayer
import com.opxl.sleepslide.domain.model.SharedMix
import com.opxl.sleepslide.domain.repository.SoundRepository
import com.opxl.sleepslide.testutil.Fixtures
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceivedMixResolverTest {

    /** Behaves like the sound table: returns the known rows among the ids, in reverse order on purpose. */
    private val soundRepository = mockk<SoundRepository> {
        coEvery { getByIds(any()) } answers {
            val known = setOf("rain_window", "fan", "brown_noise", "notched_4000", "binaural_delta", "rain_light")
            firstArg<List<String>>().filter { it in known }.map { Fixtures.sound(it) }.reversed()
        }
    }
    private val resolver = ReceivedMixResolver(soundRepository)

    private suspend fun ready(raw: String) =
        (resolver.resolve(raw) as ReceivedMixResolver.Result.Ready).received

    @Test
    fun `known sounds come from the catalogue, in link order, with levels mapped to 0-1`() = runTest {
        val received = ready("1.rain_window:70,fan:40,brown_noise:25.m80")

        assertEquals(listOf("rain_window", "fan", "brown_noise"), received.mix.layers.map { it.sound.id })
        assertEquals(listOf(0.7f, 0.4f, 0.25f), received.mix.layers.map { it.volume })
        assertEquals(listOf(0, 1, 2), received.mix.layers.map { it.position })
        assertTrue(received.mix.layers.none { it.isMuted })
        assertEquals(0.8f, received.mix.masterVolume)
        assertEquals(Fixtures.sound("rain_window").title, received.mix.layers.first().sound.title)
        assertEquals(0, received.leftOutCount)
    }

    @Test
    fun `no master in the link means full master`() = runTest {
        assertEquals(1f, ready("1.fan:40").mix.masterVolume)
    }

    @Test
    fun `unknown ids are counted and positions close up`() = runTest {
        val received = ready("1.future_sound:50,fan:40,gone_sound:10")

        assertEquals(listOf("fan"), received.mix.layers.map { it.sound.id })
        assertEquals(0, received.mix.layers.single().position)
        assertEquals(2, received.unknownCount)
        assertEquals(0, received.droppedCount)
        assertEquals(2, received.leftOutCount)
    }

    @Test
    fun `codec drops and unknown ids add up`() = runTest {
        val received = ready("1.BAD:1,fan:40,fan:50,future_sound:5")
        assertEquals(2, received.droppedCount)   // BAD, duplicate fan
        assertEquals(1, received.unknownCount)   // future_sound
        assertEquals(3, received.leftOutCount)
    }

    @Test
    fun `premium ids are kept and flagged, and lock for the free tier only`() = runTest {
        val received = ready("1.notched_4000:30,rain_light:60,binaural_delta:20")

        assertEquals(3, received.mix.layers.size)
        assertEquals(listOf("notched_4000", "binaural_delta"), received.premiumSounds.map { it.id })
        assertEquals(2, received.mix.lockedLayers(Domain.EntitlementTier.FREE).size)
        assertTrue(received.mix.lockedLayers(Domain.EntitlementTier.PREMIUM).isEmpty())
    }

    @Test
    fun `premium flag comes from this phone, not from the link`() = runTest {
        // A link has no way to say "free"; even so, check the flag is the catalogue's.
        val received = ready("1.binaural_delta:20")
        assertEquals(Fixtures.delta.isPremium, received.mix.layers.single().sound.isPremium)
    }

    @Test
    fun `all ids unknown gives an empty mix, not an error`() = runTest {
        val received = ready("1.future_a:10,future_b:20")
        assertTrue(received.isEmpty)
        assertEquals(2, received.unknownCount)
    }

    @Test
    fun `unreadable links report the codec's reason`() = runTest {
        assertEquals(ReceivedMixResolver.Result.Unreadable(MixLinkCodec.Reason.EMPTY), resolver.resolve(""))
        assertEquals(ReceivedMixResolver.Result.Unreadable(MixLinkCodec.Reason.EMPTY), resolver.resolve(null))
        assertEquals(ReceivedMixResolver.Result.Unreadable(MixLinkCodec.Reason.UNSUPPORTED_VERSION), resolver.resolve("2.fan:40"))
        assertEquals(ReceivedMixResolver.Result.Unreadable(MixLinkCodec.Reason.TOO_LONG), resolver.resolve("1." + "a".repeat(700)))
    }

    @Test
    fun `name is passed through sanitised`() = runTest {
        val payload = MixLinkCodec.encode(SharedMix(listOf(SharedLayer("fan", 40)), name = "Night  mix"))!!
        assertEquals("Night mix", ready(payload).name)
        assertNull(ready("1.fan:40").name)
    }

    @Test
    fun `a SharedMix built in code is defended too`() = runTest {
        val received = resolver.resolve(
            SharedMix(
                layers = listOf(SharedLayer("fan", 250), SharedLayer("rain_light", -9)),
                masterVolume = -1,
                name = "‮evil‬",
            ),
        )
        assertEquals(listOf(1f, 0f), received.mix.layers.map { it.volume })
        assertEquals(0f, received.mix.masterVolume)
        assertEquals("evil", received.name)
        assertFalse(received.isEmpty)
    }
}
