package com.opxl.sleepslide.domain.service

import kotlinx.coroutines.flow.Flow

/**
 * The one slot where a mix from outside the app waits until it can be shown: a link tapped
 * during onboarding, before the intro splash ends, or an Install Referrer read on first launch.
 * Saved to disk, so it survives process death and a long onboarding. Newest wins.
 *
 * It holds the raw, untrusted payload. Read it with [ReceivedMixResolver]; the inbox never
 * parses anything.
 */
interface SharedMixInbox {

    /**
     * The waiting payload, or null when there is none. `""` means a mix link arrived but carried
     * nothing readable; the sheet should still open and say so.
     */
    val pending: Flow<String?>

    /**
     * Replaces whatever is waiting. Payloads longer than [MixLinkCodec.MAX_PAYLOAD_LENGTH] are
     * cut to one character over the limit: still decoded as too long, never stored in full.
     */
    suspend fun offer(rawPayload: String)

    /**
     * Removes [rawPayload] if it is still the one waiting. A newer link that arrived while the
     * sheet was open is kept and shown next.
     */
    suspend fun remove(rawPayload: String)
}
