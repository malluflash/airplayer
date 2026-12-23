package com.airplaytv.app.di

import com.airplaytv.airplay.audio.AudioFrameSink
import com.airplaytv.mediapipeline.AudioOutputPipeline
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class AudioModule {

    @Binds
    abstract fun bindAudioFrameSink(impl: AudioOutputPipeline): AudioFrameSink
}
