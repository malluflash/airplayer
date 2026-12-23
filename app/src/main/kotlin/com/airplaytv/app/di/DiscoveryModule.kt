package com.airplaytv.app.di

import com.airplaytv.airplay.discovery.Advertiser
import com.airplaytv.airplay.discovery.NsdAirPlayAdvertiser
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DiscoveryModule {

    @Binds
    @Singleton
    abstract fun bindAdvertiser(impl: NsdAirPlayAdvertiser): Advertiser
}
