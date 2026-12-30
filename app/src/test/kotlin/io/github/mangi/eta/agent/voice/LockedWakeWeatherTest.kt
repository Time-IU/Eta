package io.github.mangi.eta.agent.voice

import io.github.mangi.eta.agent.device.DeviceLocationProvider.Result.Available
import io.github.mangi.eta.agent.voice.LockedWakeWeather.withWeatherAuthorization
import java.io.IOException
import java.lang.reflect.Proxy
import java.time.Instant
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LockedWakeWeatherTest {
    private val location = Available(31.23678, -121.47891, 8f, 3_600_000L)
    private val now = Instant.parse("2026-12-31T16:01:00Z")
    private val response = """{
        "timezone":"Asia/Shanghai", "latitude":31.2, "daily":{
            "time":["2027-01-01","2027-01-02","2027-01-03"],
            "weather_code":[0,73,99], "temperature_2m_max":[4.6,1,8],
            "temperature_2m_min":[-2.2,-3,0], "precipitation_probability_max":[0,80,100]
        }}"""

    @Test fun fixedAnonymousCoarseGet() {
        val request = requireNotNull(LockedWakeWeather.requestFor(location))
        assertEquals("GET", request.method)
        assertNull(request.body)
        assertEquals(0, request.headers.size)
        assertEquals(
            "https://api.open-meteo.com/v1/forecast?latitude=31.2&longitude=-121.5&timezone=auto&forecast_days=3" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max",
            request.url.toString(),
        )
    }

    @Test fun rejectsStaleAndInvalidFixes() {
        for (fix in listOf(location.copy(ageMillis = 3_600_001), location.copy(ageMillis = -1),
            location.copy(latitude = Double.NaN), location.copy(longitude = 181.0))) {
            assertNull(LockedWakeWeather.requestFor(fix))
        }
    }

    @Test fun usesForecastTimezoneAndOnlySpeaksWeather() {
        assertEquals("今天晴，最高5度，最低-2度，降水概率0%。", LockedWakeWeather.describe(response, 0, now))
        assertEquals("明天中雪，最高1度，最低-3度，降水概率80%。", LockedWakeWeather.describe(response, 1, now))
        assertEquals("后天雷暴伴冰雹，最高8度，最低0度，降水概率100%。", LockedWakeWeather.describe(response, 2, now))
    }

    @Test fun rejectsWrongDateMissingValuesAndBadRanges() {
        for (bad in listOf("{}", response.replace("01-02", "01-03"), response.replace("73", "null"),
            response.replace("73", "74"), response.replace("73", "73.5"), response.replace("80", "null"),
            response.replace("80", "101"), response.replace("-3", "null"), response.replace("-3", "2"),
            response.replace("4.6,1", "4.6,null"), response.replace("Asia/Shanghai", "UTC"))) {
            assertNull(LockedWakeWeather.describe(bad, 1, now))
        }
        assertNull(LockedWakeWeather.describe(response, 3, now))
    }

    @Test fun rechecksPermissionAtNetworkWriteAndDeniesMissingGuard() {
        val request = requireNotNull(LockedWakeWeather.requestFor(location))
        var enabled = true
        var writes = 0
        val tagged = request.withWeatherAuthorization { enabled }
        fun networkWrite(input: Request) = LockedWakeWeather.sendGuard.intercept(
            Proxy.newProxyInstance(Interceptor.Chain::class.java.classLoader, arrayOf(Interceptor.Chain::class.java)) { _, method, _ ->
                when (method.name) {
                    "request" -> input
                    "proceed" -> {
                        writes++
                        Response.Builder().request(input).protocol(Protocol.HTTP_1_1).code(200).message("OK").build()
                    }
                    else -> error("unexpected chain method: ${method.name}")
                }
            } as Interceptor.Chain,
        )
        assertEquals(200, networkWrite(tagged).code)
        enabled = false
        assertThrows(IOException::class.java) { networkWrite(tagged) }
        assertThrows(IOException::class.java) { networkWrite(request) }
        assertEquals(1, writes)
    }

    @Test fun revocationBlocksStartAndDiscardsResult() = runBlocking {
        assertNull(LockedWakeWeather.guarded({ false }) { error("must not start") })
        var enabled = true
        assertNull(LockedWakeWeather.guarded({ enabled }) { enabled = false; "discard" })
    }

    @Test fun revocationCancelsPendingRead() = runBlocking {
        var enabled = true
        var cancelled = false
        withTimeout(2_000L) {
            assertNull(LockedWakeWeather.guarded({ enabled }) {
                enabled = false
                try { awaitCancellation() } finally { cancelled = true }
            })
        }
        assertTrue(cancelled)
    }
}
