package com.music.spotui.data

import android.content.Context
import com.bumptech.glide.Glide
import com.bumptech.glide.GlideBuilder
import com.bumptech.glide.Priority
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.HttpException
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.data.DataFetcher
import com.bumptech.glide.load.engine.cache.InternalCacheDiskCacheFactory
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.ModelLoader
import com.bumptech.glide.load.model.ModelLoaderFactory
import com.bumptech.glide.load.model.MultiModelLoaderFactory
import com.bumptech.glide.util.ContentLengthInputStream
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.IOException
import java.io.InputStream

/**
 * Images under the data saver, backed by the shared OkHttp HTTP/2 client ([AppHttp.imageClient]):
 * Glide still shows what its disk cache holds, and asks the network for nothing (see [DataSaver]).
 */
object DataSaverGlide {
    /** Glide's default is 250 MB; covers are small, so the cache stays at 150 MB. */
    private const val DISK_CACHE_BYTES = 150L * 1024 * 1024

    fun install(context: Context) {
        // Before the first Glide.get: no annotation processor here, so the default builder is replaced by hand.
        Glide.init(context, GlideBuilder().setDiskCache(InternalCacheDiskCacheFactory(context, DISK_CACHE_BYTES)))
        Glide.get(context).registry.replace(GlideUrl::class.java, InputStream::class.java, Factory())
    }

    private class Factory : ModelLoaderFactory<GlideUrl, InputStream> {
        override fun build(multiFactory: MultiModelLoaderFactory): ModelLoader<GlideUrl, InputStream> =
            Loader()
        override fun teardown() {}
    }

    private class Loader : ModelLoader<GlideUrl, InputStream> {
        override fun buildLoadData(model: GlideUrl, width: Int, height: Int, options: Options): ModelLoader.LoadData<InputStream> =
            ModelLoader.LoadData(model, Fetcher(model))
        override fun handles(model: GlideUrl) = true
    }

    private class Fetcher(private val url: GlideUrl) : DataFetcher<InputStream> {
        @Volatile private var call: Call? = null
        private var stream: InputStream? = null
        private var responseBody: ResponseBody? = null

        override fun loadData(priority: Priority, callback: DataFetcher.DataCallback<in InputStream>) {
            if (DataSaver.active) {
                callback.onLoadFailed(DataSaver.Blocked())
                return
            }
            val requestBuilder = Request.Builder().url(url.toStringUrl())
            for ((key, value) in url.headers) {
                requestBuilder.addHeader(key, value)
            }
            val request = requestBuilder.build()
            val c = AppHttp.imageClient.newCall(request)
            call = c
            c.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    callback.onLoadFailed(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val body = response.body
                    responseBody = body
                    if (response.isSuccessful && body != null) {
                        val contentLength = body.contentLength()
                        val input = ContentLengthInputStream.obtain(body.byteStream(), contentLength)
                        stream = input
                        callback.onDataReady(input)
                    } else {
                        runCatching { body?.close() }
                        callback.onLoadFailed(HttpException(response.message, response.code))
                    }
                }
            })
        }

        override fun cleanup() {
            runCatching { stream?.close() }
            runCatching { responseBody?.close() }
            stream = null
            responseBody = null
        }

        override fun cancel() {
            call?.cancel()
        }

        override fun getDataClass(): Class<InputStream> = InputStream::class.java
        override fun getDataSource(): DataSource = DataSource.REMOTE
    }
}
