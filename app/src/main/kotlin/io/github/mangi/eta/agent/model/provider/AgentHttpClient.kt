package io.github.mangi.eta.agent.model.provider

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * 模块全局 OkHttp 客户端。
 *
 * 模型流与普通 HTTP 请求共享连接池，但独立设置读取等待与重试策略。
 */
internal object AgentHttpClient {

    private const val CONNECT_TIMEOUT_MS = 15_000L
    private const val READ_TIMEOUT_MS = 60_000L
    private const val WRITE_TIMEOUT_MS = 30_000L

    const val MODEL_READ_TIMEOUT_MS = 300_000L

    val modelClient: OkHttpClient by lazy {
        client.newBuilder()
            .readTimeout(MODEL_READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    private val compactionClient: OkHttpClient by lazy {
        modelClient.newBuilder()
            .callTimeout(MODEL_READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
    }

    fun modelClient(purpose: ProviderRequestPurpose): OkHttpClient =
        if (purpose == ProviderRequestPurpose.COMPACTION) compactionClient else modelClient

    fun modelClient(request: ProviderRequest): OkHttpClient {
        val client = modelClient(request.purpose)
        if (request.purpose != ProviderRequestPurpose.LOCKED_WAKE_QUESTION) return client
        // 在鉴权、建连之后，每次真正写请求前重新确认，包含 401 刷新后的重发。
        val allowed = request.sendAllowed
        return client.newBuilder()
            .followRedirects(false)
            .addNetworkInterceptor { chain ->
                if (allowed?.invoke() != true) throw java.io.IOException("locked_wake_denied")
                chain.proceed(chain.request())
            }
            .build()
    }

    fun vertexClient(client: OkHttpClient): OkHttpClient = client.newBuilder()
        .followRedirects(false)
        .build()

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .writeTimeout(WRITE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
    }
}
