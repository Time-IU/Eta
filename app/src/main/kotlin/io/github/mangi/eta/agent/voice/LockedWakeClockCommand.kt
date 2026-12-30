package io.github.mangi.eta.agent.voice

import java.text.Normalizer
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.Locale

internal sealed interface LockedWakeClockCommand {
    data class Alarm(val time: LocalTime, val explicitDay: Boolean) : LockedWakeClockCommand {
        // The vendor accepts only local hour/minute. Reject DST gaps/overlaps and avoid a race at the minute boundary.
        fun nextOccurrence(now: ZonedDateTime): ZonedDateTime? {
            val today = now.toLocalDate().atTime(time)
            val todayOffset = now.zone.rules.getValidOffsets(today).singleOrNull() ?: return null
            val todayTime = ZonedDateTime.ofStrict(today, todayOffset, now.zone)
            val target = if (todayTime.isAfter(now)) todayTime else {
                val tomorrow = today.plusDays(1)
                val offset = now.zone.rules.getValidOffsets(tomorrow).singleOrNull() ?: return null
                ZonedDateTime.ofStrict(tomorrow, offset, now.zone)
            }
            return target.takeIf {
                it.toInstant().isAfter(now.toInstant().plusSeconds(5))
            }
        }
    }

    data class Timer(val seconds: Int) : LockedWakeClockCommand

    enum class AlarmIssue { TIME_REQUIRED, DAY_PART_REQUIRED, DATE_UNSUPPORTED }

    data class Recognition(
        val command: LockedWakeClockCommand? = null, val alarmIssue: AlarmIssue? = null, val dayOffset: Int? = null,
    )

    companion object {
        internal const val MAX_TIMER_SECONDS = 86_400
        private const val NUM = "[0-9]{1,3}|[零〇一二两兩三四五六七八九十]{1,3}"
        private const val DAY = "今天|今日|明天|明日|今早|明早|今晚|明晚|[今明](?=早上|晚上)"
        private const val PART = "凌晨|早上|上午|中午|下午|傍晚|晚上"
        // After NFKC, only named slot boundaries accept ASR pauses; never strip punctuation across the phrase.
        private const val PAUSE = " *(?:[,、] *)?"
        private const val REQUEST = "(?:(?:[请請]|麻[烦煩]你?)$PAUSE)?(?:(?:[帮幫]我|[给給]我)$PAUSE)?"
        // Do not consume 一个 as a classifier in 设一个半小时 or 设一个小时.
        private const val COUNT = "(?:一[个個](?!半?小[时時])|[个個])?"
        private const val CREATE = "$REQUEST(?:新建|新增|[设設][置定]|[设設定加])${COUNT}$PAUSE"
        private const val NOUN = "(?:一次性)?[闹鬧][钟鐘]"
        private const val FRONT_LINK = " *(?:[,、:] *)?(?:(?:定在|[设設]在|在)$PAUSE)?"
        private const val TIME_ZH = "(?=(?:$DAY|$PART|$NUM))(?:(?:($DAY)(?:$PAUSE($PART))?|($PART))$PAUSE)?" +
            "(?:([0-9]{1,2}):([0-9]{2})|($NUM)[点點时時](半|一刻|三刻|(?:$NUM)分?)?)?"
        private const val EN_CREATE = "set (?:an? )?(?:one[- ]time )?alarm"
        private val enAlarm = Regex("$EN_CREATE (?:for |at )?(?:(today|tomorrow) (?:at )?)?([0-9]{1,2}):([0-9]{2})(?: ?(am|pm))?(?: (today|tomorrow))?")
        private val enAlarmWithoutTime = Regex("$EN_CREATE(?: for| at)?")
        private val zhAlarmFront = Regex("$CREATE$NOUN(?:$FRONT_LINK$TIME_ZH)?")
        private val zhAlarmBack = Regex("$CREATE${TIME_ZH}的?$PAUSE$NOUN")
        private val wakeMe = Regex("$REQUEST${TIME_ZH}$PAUSE(?:叫醒我|叫我起床)")
        private const val AFTER = "(?:之|以)?[后後]"
        private const val RELATIVE = "(.+?)$AFTER"
        private const val SET_AT = "(?:定在|[设設](?:置|定)?在)"
        private val relativeAlarms = listOf(
            Regex("$CREATE${RELATIVE}的?$PAUSE$NOUN"),
            Regex("$CREATE$NOUN$FRONT_LINK$RELATIVE"),
            Regex("$REQUEST$NOUN$PAUSE$SET_AT$PAUSE$RELATIVE"),
            Regex("$REQUEST$RELATIVE$PAUSE(?:叫醒我|叫我起床|叫我)"),
        )
        private const val TIMER = "(?:倒[计計][时時]|[计計][时時]器|倒[数數](?:[计計][时時])?)"
        private const val START_TIMER = "$REQUEST(?:启动|啟動|开始|開始|开|開)$COUNT$PAUSE"
        private val timerBack = Regex("(?:$CREATE|$START_TIMER)(.+?)的?$PAUSE$TIMER")
        private val zhTimer = Regex("(?:$CREATE|$START_TIMER|$REQUEST)(?:$TIMER|[计計][时時]) *(?:[,、:] *)?(.+)")
        private val halfHours = Regex("(?:(?:($NUM)[个個])?半小[时時]|($NUM)[个個]?小[时時]半)")
        private val quarters = Regex("([一二两兩三123])刻[钟鐘]")
        private val bareHour = Regex("(?<!小)[时時]")
        private val enTimer = Regex("(?:start|set) (?:a )?timer (?:for )?(.+)")
        private val enUnit = Regex("([0-9]{1,5}) (hours?|minutes?|seconds?)(?: |$)")
        private val zhUnit = Regex("($NUM)(?:个|個)?(小时|小時|分钟|分鐘|秒钟|秒鐘|时|時|分|秒)")
        private val cjkSpace = Regex("(?<=[㐀-鿿]) +| +(?=[㐀-鿿])")

        private val alarmHint = Regex("[闹鬧][钟鐘]|\\balarm\\b", RegexOption.IGNORE_CASE)

        // Hint only: never parse or execute a partial match.
        fun isAlarmLike(text: String): Boolean {
            val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).replace(cjkSpace, "")
            return alarmHint.containsMatchIn(normalized)
        }

        fun parse(text: String): LockedWakeClockCommand? = recognize(text).command

        fun recognize(text: String, now: ZonedDateTime = ZonedDateTime.now()): Recognition {
            if (text.length > 128) return Recognition()
            val line = Normalizer.normalize(text.trim(), Normalizer.Form.NFKC).lowercase(Locale.ROOT)
                .removeSuffix("。").removeSuffix(".")
            if (line.any(Char::isISOControl)) return Recognition()
            enAlarm.matchEntire(line)?.let { match ->
                val (day1, hour, minute, part, day2) = match.destructured
                if (day1.isNotEmpty() && day2.isNotEmpty()) return Recognition()
                val explicitDay = day1.isNotEmpty() || day2.isNotEmpty()
                val h = hour.toInt()
                val m = minute.toInt()
                if (part.isEmpty() && hour.length == 1 && h in 1..9 && m in 0..59) {
                    return needAlarmTime(AlarmIssue.DAY_PART_REQUIRED, explicitDay)
                }
                val clock = if (part.isEmpty()) h.takeIf { hour.length == 2 }
                    else h.takeIf { it in 1..12 }?.let { it % 12 + if (part == "pm") 12 else 0 }
                return Recognition(alarm(clock, m, explicitDay), dayOffset = when (day1.ifEmpty { day2 }) {
                    "today" -> 0
                    "tomorrow" -> 1
                    else -> null
                })
            }
            if (enAlarmWithoutTime.matches(line)) return needAlarmTime(AlarmIssue.TIME_REQUIRED)
            enTimer.matchEntire(line)?.let { return Recognition(duration(it.groupValues[1], enUnit)) }
            val compact = line.replace(cjkSpace, "")
            (zhAlarmFront.matchEntire(compact) ?: zhAlarmBack.matchEntire(compact) ?: wakeMe.matchEntire(compact))?.let { return recognizeZhAlarm(it) }
            for (pattern in relativeAlarms) {
                val match = pattern.matchEntire(compact) ?: continue
                return relativeAlarm(match.groupValues[1], now)
            }
            val timer = timerBack.matchEntire(compact) ?: zhTimer.matchEntire(compact)
            return Recognition(timer?.let { zhDuration(it.groupValues[1]) })
        }

        private fun zhDuration(text: String): Timer? {
            halfHours.matchEntire(text)?.let { match ->
                val (before, after) = match.destructured
                val hours = before.ifEmpty { after }
                if (hours.isEmpty()) return Timer(1800)
                return number(hours)?.takeIf { it in 1..23 }?.let { Timer(it * 3600 + 1800) }
            }
            quarters.matchEntire(text)?.let { return number(it.groupValues[1])?.let { n -> Timer(n * 900) } }
            return duration(text, zhUnit)
        }

        private fun relativeAlarm(text: String, now: ZonedDateTime): Recognition {
            // 三时 can be a clock reading; require 小时 for elapsed hours.
            if (bareHour.containsMatchIn(text)) return Recognition()
            val delay = zhDuration(text) ?: return Recognition()
            val due = now.plusSeconds(delay.seconds.toLong())
            val minute = due.withSecond(0).withNano(0)
            val target = if (minute.isBefore(due)) minute.plusMinutes(1) else minute
            val days = target.toLocalDate().toEpochDay() - now.toLocalDate().toEpochDay()
            val alarm = Alarm(target.toLocalTime(), explicitDay = true)
            if (days !in 0L..1L || alarm.nextOccurrence(now) != target) return Recognition()
            return Recognition(alarm, dayOffset = days.toInt())
        }

        private fun recognizeZhAlarm(match: MatchResult): Recognition {
            val (day, datedPart, undatedPart, h24, m24, spokenHour, spokenMin) = match.destructured
            val explicitDay = day.isNotEmpty()
            val impliedPart = when (day) {
                "今早", "明早" -> "早上"
                "今晚", "明晚" -> "晚上"
                else -> ""
            }
            val part = datedPart.ifEmpty { undatedPart }.let { if (it == "上午") "早上" else it }
            if (impliedPart.isNotEmpty() && part.isNotEmpty() && part != impliedPart) return Recognition()
            val dayPart = part.ifEmpty { impliedPart }
            val hour = h24.ifEmpty { spokenHour }
            if (hour.isEmpty()) return needAlarmTime(AlarmIssue.TIME_REQUIRED, explicitDay)
            val h = number(hour) ?: return Recognition()
            val m = when (spokenMin) {
                "半" -> 30
                "一刻" -> 15
                "三刻" -> 45
                else -> number(m24.ifEmpty { spokenMin.removeSuffix("分") }.ifEmpty { "0" }) ?: return Recognition()
            }
            if (m !in 0..59) return Recognition()
            if (dayPart.isEmpty() && h24.length != 2) {
                return if (h in 1..12) needAlarmTime(AlarmIssue.DAY_PART_REQUIRED, explicitDay) else Recognition()
            }
            val clock = when (dayPart) {
                "凌晨" -> h.takeIf { it in 0..6 }
                "早上" -> h.takeIf { it in 1..11 }
                "中午" -> h.takeIf { it == 12 }
                "下午", "傍晚", "晚上" -> when {
                    h in 1..11 -> h + 12
                    h24.isNotEmpty() && h in 13..23 -> h
                    else -> null
                }
                else -> h
            }
            return Recognition(alarm(clock, m, explicitDay), dayOffset = when (day.firstOrNull()) {
                '今' -> 0
                '明' -> 1
                else -> null
            })
        }

        private fun needAlarmTime(issue: AlarmIssue, explicitDay: Boolean = false) =
            Recognition(alarmIssue = if (explicitDay) AlarmIssue.DATE_UNSUPPORTED else issue)

        private fun alarm(hour: Int?, minute: Int?, explicitDay: Boolean): Alarm? =
            if (hour != null && hour in 0..23 && minute != null && minute in 0..59)
                Alarm(LocalTime.of(hour, minute), explicitDay) else null

        private fun duration(text: String, unit: Regex): Timer? {
            var at = 0
            var seconds = 0L
            var previous = Int.MAX_VALUE
            while (at < text.length) {
                val match = unit.matchAt(text, at) ?: return null
                val value = number(match.groupValues[1].trim())?.takeIf { it > 0 } ?: return null
                val factor = when (match.groupValues[2]) {
                    "hour", "hours", "小时", "小時", "时", "時" -> 3600
                    "minute", "minutes", "分钟", "分鐘", "分" -> 60
                    else -> 1
                }
                if (factor >= previous || previous != Int.MAX_VALUE && value > 59) return null
                seconds += value.toLong() * factor
                previous = factor
                at = match.range.last + 1
            }
            return seconds.takeIf { it in 1..MAX_TIMER_SECONDS.toLong() }?.let { Timer(it.toInt()) }
        }

        internal fun number(value: String): Int? {
            value.toIntOrNull()?.let { return it }
            fun digit(c: Char) = when (c) {
                '〇' -> 0
                '两', '兩' -> 2
                else -> "零一二三四五六七八九".indexOf(c).takeIf { it >= 0 }
            }
            if (value.length == 1 && value != "十") return digit(value.single())
            val tens = Regex("([一二三四五六七八九])?十([一二三四五六七八九])?").matchEntire(value) ?: return null
            val (first, last) = tens.destructured
            return (first.firstOrNull()?.let(::digit) ?: 1) * 10 + (last.firstOrNull()?.let(::digit) ?: 0)
        }
    }
}
