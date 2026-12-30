package io.github.mangi.eta.agent.voice

import android.content.Context
import io.github.mangi.eta.agent.device.DeviceLocationProvider
import io.github.mangi.eta.agent.device.DeviceLocationProvider.AccessState
import io.github.mangi.eta.agent.device.DeviceLocationProvider.Result
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject

/** Only for explicitly classified local weather questions. Never accepts the utterance. */
internal object LockedWakeWeather {
    private const val NO_LOCATION = "没有可用的近期位置，暂时查不到本地天气。"
    private const val NETWORK_ERROR = "暂时连不上天气服务，请稍后再试。"
    private const val MAX_BYTES = 32_768L
    private val days = listOf("今天", "明天", "后天")
    private class SendAuthorization(val allowed: () -> Boolean)

    internal fun Request.withWeatherAuthorization(allowed: () -> Boolean): Request =
        newBuilder().tag(SendAuthorization::class.java, SendAuthorization(allowed)).build()

    private fun Request.maySendWeather() = tag(SendAuthorization::class.java)?.allowed?.invoke() == true

    // Runs on the OkHttp thread after connection setup, just before writing HTTP headers.
    // Cancelling after bytes have left the device cannot recall them.
    internal val sendGuard = Interceptor { chain ->
        val request = chain.request()
        if (!request.maySendWeather()) throw IOException("locked_weather_denied")
        chain.proceed(request)
    }

    private val client by lazy {
        // Separate from authenticated clients, cookies, caches and logging interceptors.
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .addNetworkInterceptor(sendGuard)
            .callTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    suspend fun forecast(context: Context, daysAhead: Int, allowed: () -> Boolean): String? {
        currentCoroutineContext().ensureActive()
        if (daysAhead !in days.indices || !allowed()) return null
        fun authorized() = allowed() && when (DeviceLocationProvider.accessState(context)) {
            AccessState.AVAILABLE, AccessState.FOREGROUND_ONLY -> true
            else -> false
        }
        var failure = NO_LOCATION
        try {
            if (DeviceLocationProvider.accessState(context) == AccessState.DENIED) return null
            val request = withContext(Dispatchers.IO) {
                (DeviceLocationProvider.latest(context) as? Result.Available)?.let(::requestFor)
            }
            if (request == null) {
                return NO_LOCATION.takeIf { allowed() && DeviceLocationProvider.accessState(context) != AccessState.DENIED }
            }
            failure = NETWORK_ERROR
            return guarded(::authorized) {
                val body = withTimeoutOrNull(5_500L) {
                    val sendContext = currentCoroutineContext()
                    val authorizedRequest = request.withWeatherAuthorization { sendContext.isActive && authorized() }
                    read(client.newCall(authorizedRequest))
                }
                if (body == null) NETWORK_ERROR else describe(body, daysAhead, Instant.now())
                    ?: "天气预报数据不完整，请稍后再试。"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            return null
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            return failure.takeIf { allowed() && DeviceLocationProvider.accessState(context) != AccessState.DENIED }
        }
    }

    // Keep the caller's guard on its own dispatcher, including while DNS/body reads are pending.
    internal suspend fun guarded(allowed: () -> Boolean, load: suspend () -> String): String? = coroutineScope {
        if (!allowed()) return@coroutineScope null
        val pending = async { if (allowed()) load() else null }
        while (!pending.isCompleted) {
            delay(100)
            if (!allowed()) {
                pending.cancel()
                return@coroutineScope null
            }
        }
        pending.await()?.takeIf { allowed() }
    }

    internal fun requestFor(location: Result.Available): Request? {
        if (location.ageMillis !in 0L..3_600_000L || location.latitude !in -90.0..90.0 ||
            location.longitude !in -180.0..180.0
        ) return null
        val coordinates = String.format(Locale.US, "latitude=%.1f&longitude=%.1f", location.latitude, location.longitude)
        return Request.Builder().url(
            "https://api.open-meteo.com/v1/forecast?$coordinates&timezone=auto&forecast_days=3" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max",
        ).build()
    }

    private suspend fun read(call: Call): String? = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        if (!continuation.isActive || !call.request().maySendWeather()) {
            continuation.resume(null)
            return@suspendCancellableCoroutine
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resume(null)

            override fun onResponse(call: Call, response: Response) {
                val body = try {
                    response.use {
                        if (it.code != 200 || it.body.source().request(MAX_BYTES + 1)) null
                        else it.body.source().readUtf8()
                    }
                } catch (_: IOException) {
                    null
                }
                continuation.resume(body)
            }
        })
    }

    internal fun describe(body: String, day: Int, now: Instant): String? {
        if (day !in days.indices) return null
        return try {
            val root = JSONObject(body)
            val today = now.atZone(ZoneId.of(root.getString("timezone"))).toLocalDate()
            val daily = root.getJSONObject("daily")
            val dates = daily.getJSONArray("time")
            if (dates.length() != 3 || days.indices.any { dates.opt(it) != today.plusDays(it.toLong()).toString() }) {
                return null
            }
            fun number(key: String): Double? {
                val values = daily.optJSONArray(key) ?: return null
                if (values.length() != 3) return null
                return (values.opt(day) as? Number)?.toDouble()?.takeIf { it.isFinite() }
            }
            val code = number("weather_code") ?: return null
            if (code != code.toInt().toDouble()) return null
            val weather = when (code.toInt()) {
                0 -> "晴"
                1 -> "大部晴朗"
                2 -> "多云"
                3 -> "阴"
                45, 48 -> "有雾"
                51, 53, 55 -> "毛毛雨"
                56, 57, 66, 67 -> "冻雨"
                61 -> "小雨"
                63 -> "中雨"
                65 -> "大雨"
                71 -> "小雪"
                73 -> "中雪"
                75 -> "大雪"
                77 -> "雪粒"
                80, 81, 82 -> "阵雨"
                85, 86 -> "阵雪"
                95 -> "雷暴"
                96, 99 -> "雷暴伴冰雹"
                else -> return null
            }
            val high = number("temperature_2m_max") ?: return null
            val low = number("temperature_2m_min") ?: return null
            val chance = number("precipitation_probability_max") ?: return null
            if (low < -100 || high > 70 || low > high || chance !in 0.0..100.0) return null
            "${days[day]}$weather，最高${high.roundToInt()}度，最低${low.roundToInt()}度，降水概率${chance.roundToInt()}%。"
        } catch (_: Exception) {
            null
        }
    }
}
