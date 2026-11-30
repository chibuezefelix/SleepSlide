package com.opxl.sleepslide.di

import com.opxl.sleepslide.data.share.SharedMixInboxImpl
import com.opxl.sleepslide.domain.service.SharedMixInbox
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Share my mix (docs/specs/share-my-mix.md). ReceivedMixResolver needs no binding: it is @Inject. */
@Module
@InstallIn(SingletonComponent::class)
abstract class ShareModule {

    @Binds
    @Singleton
    abstract fun bindSharedMixInbox(impl: SharedMixInboxImpl): SharedMixInbox
}
