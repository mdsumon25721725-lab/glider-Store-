package com.example.data

import android.content.Context
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.io.File
import java.util.concurrent.TimeUnit

object GliderHttp {
    const val BROWSER_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private val browserHeadersInterceptor = Interceptor { chain ->
        val original = chain.request()
        val host = original.url.host.lowercase()
        val builder = original.newBuilder()
            .header("User-Agent", BROWSER_USER_AGENT)
            .header("Accept", "*/*")
            .header("Accept-Language", "en-US,en;q=0.9")
        if (host.contains("catbox.moe")) {
            builder.header("Referer", "https://catbox.moe/")
        }
        chain.proceed(builder.build())
    }

    val imageHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .addInterceptor(browserHeadersInterceptor)
            .build()
    }

    val downloadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .addInterceptor(browserHeadersInterceptor)
            .build()
    }

    val uploadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .connectTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(180, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .addInterceptor(browserHeadersInterceptor)
            .build()
    }

    @Volatile
    private var cachedLoader: ImageLoader? = null

    fun getImageLoader(context: Context): ImageLoader {
        cachedLoader?.let { return it }
        synchronized(this) {
            cachedLoader?.let { return it }
            val appCtx = context.applicationContext
            val loader = ImageLoader.Builder(appCtx)
                .okHttpClient(imageHttpClient)
                .respectCacheHeaders(false)
                .allowHardware(true)
                .crossfade(false)
                .memoryCache {
                    MemoryCache.Builder(appCtx)
                        .maxSizePercent(0.25)
                        .build()
                }
                .diskCache {
                    DiskCache.Builder()
                        .directory(File(appCtx.cacheDir, "glider_image_cache"))
                        .maxSizeBytes(100L * 1024L * 1024L) // 100 MB
                        .build()
                }
                .build()
            cachedLoader = loader
            return loader
        }
    }
}
