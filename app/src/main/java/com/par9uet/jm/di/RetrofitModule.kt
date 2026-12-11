package com.par9uet.jm.di

import com.par9uet.jm.data.models.AVAILABLE_APIS
import com.par9uet.jm.network.DohManager
import com.par9uet.jm.retrofit.Retrofit
import com.par9uet.jm.retrofit.ActiveSessionCookieStore
import com.par9uet.jm.retrofit.converter.PrimitiveToRequestBodyConverterFactory
import com.par9uet.jm.retrofit.converter.ResponseConverterFactory
import com.par9uet.jm.retrofit.interceptor.BaseUrlInterceptor
import com.par9uet.jm.retrofit.interceptor.ToastInterceptor
import com.par9uet.jm.retrofit.interceptor.TokenInterceptor
import com.par9uet.jm.retrofit.service.ComicService
import com.par9uet.jm.retrofit.service.RemoteSettingService
import org.koin.dsl.module
import org.koin.dsl.bind
import retrofit2.converter.scalars.ScalarsConverterFactory

val retrofitModule = module {
    single {
        Retrofit(
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
            get<DohManager>(),
            get(),
            get(),
        )
    } bind ActiveSessionCookieStore::class
    single<ComicService> { get<Retrofit>().createService(ComicService::class.java) }
    single<RemoteSettingService> { get<Retrofit>().createService(RemoteSettingService::class.java) }
    single {
        BaseUrlInterceptor(
            apiEndpointPreference = get(),
            fallbackEndpoints = AVAILABLE_APIS,
            rankedEndpoints = {
                getOrNull<com.par9uet.jm.network.EmbeddedClientManager>()?.rankedPublicApiBaseUrls().orEmpty()
            },
            onEndpointOutcome = { host, latencyMs, succeeded ->
                getOrNull<com.par9uet.jm.network.EmbeddedClientManager>()
                    ?.recordPublicEndpointOutcome(host, latencyMs, succeeded)
            },
        )
    }
    single { TokenInterceptor() }
    single { ToastInterceptor(get()) }
    single { ResponseConverterFactory(get()) }
    single { PrimitiveToRequestBodyConverterFactory() }
    single { ScalarsConverterFactory.create() }
}
