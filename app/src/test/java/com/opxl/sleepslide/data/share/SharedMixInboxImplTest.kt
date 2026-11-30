package com.opxl.sleepslide.data.share

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import app.cash.turbine.test
import com.opxl.sleepslide.domain.service.MixLinkCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Uses a real file-backed DataStore, so "survives a restart" is tested for real. */
@OptIn(ExperimentalCoroutinesApi::class)
class SharedMixInboxImplTest {

    @get:Rule val tmp = TemporaryFolder()

    private val file: File by lazy { File(tmp.root, "inbox_test.preferences_pb") }

    /** Each store gets its own Job so it can be shut down before a second one opens the file. */
    private fun TestScope.store(job: Job): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(
            scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + job),
            produceFile = { file },
        )

    @Test
    fun `starts empty`() = runTest {
        val job = Job()
        assertNull(SharedMixInboxImpl(store(job)).pending.first())
        job.cancelAndJoin()
    }

    @Test
    fun `offer then remove`() = runTest {
        val job = Job()
        val inbox = SharedMixInboxImpl(store(job))

        inbox.pending.test {
            assertNull(awaitItem())
            inbox.offer("1.fan:40")
            assertEquals("1.fan:40", awaitItem())
            inbox.remove("1.fan:40")
            assertNull(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        job.cancelAndJoin()
    }

    @Test
    fun `newest wins, and removing an older payload keeps the newer one`() = runTest {
        val job = Job()
        val inbox = SharedMixInboxImpl(store(job))

        inbox.offer("1.fan:40")
        inbox.offer("1.rain_light:60")
        assertEquals("1.rain_light:60", inbox.pending.first())

        inbox.remove("1.fan:40")          // the sheet was showing the old one
        assertEquals("1.rain_light:60", inbox.pending.first())
        job.cancelAndJoin()
    }

    @Test
    fun `an empty payload is kept, so the sheet can say it couldn't read the link`() = runTest {
        val job = Job()
        val inbox = SharedMixInboxImpl(store(job))
        inbox.offer("")
        assertEquals("", inbox.pending.first())
        inbox.remove("")
        assertNull(inbox.pending.first())
        job.cancelAndJoin()
    }

    @Test
    fun `oversized payloads are stored cut, and still decode as too long`() = runTest {
        val job = Job()
        val inbox = SharedMixInboxImpl(store(job))
        val huge = "1." + "a".repeat(50_000)

        inbox.offer(huge)
        val stored = inbox.pending.first()!!
        assertEquals(MixLinkCodec.MAX_PAYLOAD_LENGTH + 1, stored.length)
        assertEquals(MixLinkCodec.DecodeResult.Invalid(MixLinkCodec.Reason.TOO_LONG), MixLinkCodec.decode(stored))

        inbox.remove(huge)                // the same original payload removes its cut copy
        assertNull(inbox.pending.first())
        job.cancelAndJoin()
    }

    @Test
    fun `a waiting mix survives a restart`() = runTest {
        val first = Job()
        SharedMixInboxImpl(store(first)).offer("1.fan:40")
        first.cancelAndJoin()             // the process dies

        val second = Job()
        assertEquals("1.fan:40", SharedMixInboxImpl(store(second)).pending.first())
        second.cancelAndJoin()
    }
}
