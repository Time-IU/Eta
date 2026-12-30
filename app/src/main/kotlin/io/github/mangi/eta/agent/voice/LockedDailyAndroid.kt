package io.github.mangi.eta.agent.voice

import android.content.Context
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Process
import android.view.KeyEvent
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.device.FlashlightController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal object LockedDailyAndroid {
    suspend fun perform(context: Context, control: LockedDailyControl, authorize: () -> Boolean): String? {
        val audio = context.getSystemService(AudioManager::class.java)
        val light = control == LockedDailyControl.TORCH_ON || control == LockedDailyControl.TORCH_OFF
        return try {
            val torch = if (light) withContext(Dispatchers.IO) { FlashlightController.get(context) } else null
            if (!authorize()) return null
            when (control) {
                LockedDailyControl.BATTERY -> {
                    val percent = context.getSystemService(BatteryManager::class.java)
                        ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 } ?: return null
                    context.getString(R.string.locked_daily_battery, percent)
                }
                LockedDailyControl.TORCH_ON, LockedDailyControl.TORCH_OFF -> {
                    val on = control == LockedDailyControl.TORCH_ON
                    val controller = torch ?: return null
                    val ack = controller.set(on, Process.myUid() / 100_000)
                    if (!ack.optBoolean("ok") && !ack.has("verified")) return null
                    // Torch callbacks arrive asynchronously on Main. Only poll state, never repeat the request.
                    val matched = withContext(Dispatchers.IO) {
                        repeat(12) {
                            if (controller.state().opt("enabled") == on) return@withContext true
                            delay(50L)
                        }
                        false
                    }
                    if (!matched) null else context.getString(
                        if (on) R.string.locked_daily_torch_on else R.string.locked_daily_torch_off)
                }
                LockedDailyControl.VOLUME_UP, LockedDailyControl.VOLUME_DOWN -> {
                    if (audio == null || audio.isVolumeFixed) return null
                    val stream = AudioManager.STREAM_MUSIC
                    val step = if (control == LockedDailyControl.VOLUME_UP) 1 else -1
                    val target = (audio.getStreamVolume(stream) + step).coerceIn(audio.getStreamMinVolume(stream), audio.getStreamMaxVolume(stream))
                    audio.setStreamVolume(stream, target, 0)
                    val level = audio.getStreamVolume(stream)
                    context.getString(R.string.locked_daily_volume, level, audio.getStreamMaxVolume(stream))
                }
                else -> {
                    if (audio == null || audio.mode != AudioManager.MODE_NORMAL) return null
                    val code = when (control) {
                        LockedDailyControl.PLAY -> KeyEvent.KEYCODE_MEDIA_PLAY
                        LockedDailyControl.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
                        LockedDailyControl.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
                        LockedDailyControl.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                    }
                    audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                    audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                    context.getString(R.string.locked_daily_media)
                }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
    }
}
