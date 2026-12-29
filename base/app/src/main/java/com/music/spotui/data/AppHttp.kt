package com.music.spotui.data

import app.myspoti.host.android.MyspotiRuntime
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttp pool for `:app`: every caller derives from [MyspotiRuntime.apiHttp] via
 * [newBuilder] so all requests share one connection pool, dispatcher, HTTP/2 multiplexing,
 * and automatic idle-connection eviction on network switches.
 */
object AppHttp {
    val base: OkHttpClient
        get() = MyspotiRuntime.apiHttp

    /**
     * Derives a client sharing the base pool and dispatcher. Clears the API client's 20 s
     * HTTP/2 ping interval so callers that want keep-alive pings opt in explicitly.
     */
    fun newBuilder(): OkHttpClient.Builder =
        base.newBuilder().pingInterval(0, TimeUnit.MILLISECONDS)

    /** Shared HTTP/2 image client for Glide artwork loads. */
    val imageClient: OkHttpClient by lazy {
        newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}
