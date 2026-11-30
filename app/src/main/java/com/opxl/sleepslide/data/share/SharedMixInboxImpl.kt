package com.opxl.sleepslide.data.share

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import com.opxl.sleepslide.data.local.PrefKeys
import com.opxl.sleepslide.domain.service.MixLinkCodec
import com.opxl.sleepslide.domain.service.SharedMixInbox
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "SharedMixInbox"

/**
 * [SharedMixInbox] as one key in the app's preferences DataStore. Settings > Reset clears the
 * whole store, which also drops a waiting mix; that is intended.
 */
@Singleton
class SharedMixInboxImpl @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) : SharedMixInbox {

    override val pending: Flow<String?> = dataStore.data
        .catch { e ->
            // A corrupt or unreadable file must not take the app down with it; nothing waits then.
            if (e is IOException) {
                Log.w(TAG, "Could not read the inbox", e)
                emit(emptyPreferences())
            } else {
                throw e
            }
        }
        .map { it[PrefKeys.PENDING_SHARED_MIX] }
        .distinctUntilChanged()

    override suspend fun offer(rawPayload: String) {
        val bounded = rawPayload.take(MixLinkCodec.MAX_PAYLOAD_LENGTH + 1)
        dataStore.edit { it[PrefKeys.PENDING_SHARED_MIX] = bounded }
    }

    override suspend fun remove(rawPayload: String) {
        val bounded = rawPayload.take(MixLinkCodec.MAX_PAYLOAD_LENGTH + 1)
        dataStore.edit { prefs ->
            if (prefs[PrefKeys.PENDING_SHARED_MIX] == bounded) prefs.remove(PrefKeys.PENDING_SHARED_MIX)
        }
    }
}
