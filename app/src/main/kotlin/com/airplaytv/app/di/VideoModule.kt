package com.airplaytv.app.di

import android.content.Context
import com.airplaytv.mediapipeline.StreamVideoPlayer
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object VideoModule {
    @Provides
    @Singleton
    fun videoPlayer(@ApplicationContext context: Context) = StreamVideoPlayer(context)
}
