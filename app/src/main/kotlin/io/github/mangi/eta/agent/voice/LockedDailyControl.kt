package io.github.mangi.eta.agent.voice

import java.text.Normalizer

internal enum class LockedDailyControl {
    TORCH_ON, TORCH_OFF, VOLUME_UP, VOLUME_DOWN, PLAY, PAUSE, NEXT, PREVIOUS, BATTERY;

    companion object {
        private val command = Regex("(?:[请請])?(?:[帮幫给給]我)?(.+)")
        fun parse(text: String): LockedDailyControl? {
            if (text.length > 64 || text.any(Char::isISOControl)) return null
            val s = Normalizer.normalize(text, Normalizer.Form.NFKC).replace(" ", "").removeSuffix("。").removeSuffix(".")
            return when (command.matchEntire(s)?.groupValues?.get(1)) {
                "打开手电筒", "打开手电", "开手电筒", "打開手電筒", "開手電筒", "开启手电筒", "把手电筒打开" -> TORCH_ON
                "关闭手电筒", "关掉手电筒", "关手电筒", "關閉手電筒", "關掉手電筒", "关手电", "把手电筒关掉" -> TORCH_OFF
                "调高音量", "音量调高", "声音大一点", "声音大点", "音量加一格", "調高音量", "聲音大一點" -> VOLUME_UP
                "调低音量", "音量调低", "声音小一点", "声音小点", "音量减一格", "調低音量", "聲音小一點" -> VOLUME_DOWN
                "继续播放", "播放音乐", "继续播放音乐", "繼續播放", "播放音樂" -> PLAY
                "暂停", "暂停播放", "暂停音乐", "暫停", "暫停播放", "暫停音樂" -> PAUSE
                "下一首", "下一首歌", "切歌", "播放下一首" -> NEXT
                "上一首", "上一首歌", "播放上一首" -> PREVIOUS
                "电量", "还有多少电", "手机还有多少电", "还剩多少电", "电量多少", "剩余电量", "手機還有多少電", "還有多少電" -> BATTERY
                else -> null
            }
        }
    }
}
