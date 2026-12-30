package io.github.mangi.eta.agent.voice

import java.text.Normalizer
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** A missing time is a slot, not authorization to insert an untimed task. */
internal data class LockedReminderCommand(
    val title: String, val day: LocalDate, val zone: ZoneId, val at: ZonedDateTime?,
) {
    fun withTime(value: LocalTime, now: ZonedDateTime): LockedReminderCommand? {
        if (zone != now.zone || at != null) return null
        val local = day.atTime(value)
        val offset = zone.rules.getValidOffsets(local).singleOrNull() ?: return null
        val target = ZonedDateTime.ofStrict(local, offset, zone)
        return copy(at = target).takeIf { target.isAfter(now.plusSeconds(5)) }
    }

    companion object {
        private const val N = "(?:[0-9]{1,3}|[零〇一二两兩三四五六七八九十]{1,3})"
        private const val DATE = "(?:今天|今日|明天|明日|[后後]天|大[后後]天|[今明][早晚]|${N}天[之以]?[后後])"
        private const val CLOCK = "(?:(?:凌晨|早上|上午|中午|下午|傍晚|晚上)?(?:[0-9]{1,2}:[0-9]{2}|$N[点點时時](?:半|一刻|三刻|${N}分?)?)(?:整)?)"
        private const val AFTER = "(?:$N(?:[个個]?小[时時]|分[钟鐘])[之以]?[后後])"
        internal val timeTokens = Regex("$AFTER|$DATE|$CLOCK")
        private val duration = Regex("($N)([个個]?小[时時]|分[钟鐘])[之以]?[后後]")
        private val date = Regex(DATE)
        private val clock = Regex(CLOCK)
        internal fun validSequence(parts: List<String>): Boolean = parts.size == 1 ||
            (parts.size == 2 && date.matches(parts[0]) && clock.matches(parts[1]))

        private val ambiguousTitle = Regex("^(?:分|半|一刻|三刻|[零〇一二两兩三四五六七八九十0-9]+分|整|[前后後]|[吗嗎呢])|更改|[改換换]成|重[複复]|提醒|每天|每[周週]|[过過]些|[顺順]便|[时時]候")
        private val spaces = Regex("(?<=[㐀-鿿]) +| +(?=[㐀-鿿])")
        private fun normalized(text: String): String? {
            if (text.length !in 1..128 || text.any(Char::isISOControl)) return null
            return Normalizer.normalize(text, Normalizer.Form.NFKC).trim().removeSuffix("。").removeSuffix(".")
                .replace(spaces, "").takeIf { it.length <= 128 }
        }

        fun timeOnly(input: String): LocalTime? {
            val text = normalized(input)?.takeIf { clock.matches(it) }?.removeSuffix("整") ?: return null
            val alarm = LockedWakeClockCommand.parse("定个闹钟$text") as? LockedWakeClockCommand.Alarm ?: return null
            return alarm.time.takeUnless { alarm.explicitDay }
        }

        fun parse(text: String, now: ZonedDateTime): LockedReminderCommand? {
            val (whenText, title) = LockedWakeTodoCommand.timedItem(text) ?: return null
            if (ambiguousTitle.containsMatchIn(title)) return null
            duration.matchEntire(whenText)?.let { after ->
                val n = LockedWakeClockCommand.number(after.groupValues[1])?.takeIf { it > 0 } ?: return null
                val target = now.plusMinutes(n.toLong() * if ('小' in after.groupValues[2]) 60 else 1).withNano(0)
                return LockedReminderCommand(title, target.toLocalDate(), now.zone, target)
            }
            val prefix = date.matchAt(whenText, 0)?.value.orEmpty()
            val days = when (prefix) {
                "", "今天", "今日", "今早", "今晚" -> 0
                "明天", "明日", "明早", "明晚" -> 1
                "后天", "後天" -> 2
                "大后天", "大後天" -> 3
                else -> LockedWakeClockCommand.number(prefix.substringBefore('天'))?.takeIf { it in 1..365 } ?: return null
            }
            val clockText = whenText.removePrefix(prefix).removePrefix(",")
            val draft = LockedReminderCommand(title, now.toLocalDate().plusDays(days.toLong()), now.zone, null)
            if (clockText.isEmpty()) return draft.takeUnless { prefix.endsWith("早") || prefix.endsWith("晚") }
            val part = when (prefix.lastOrNull()) { '早' -> "早上"; '晚' -> "晚上"; else -> "" }
            val time = timeOnly(part + clockText) ?: return null
            val day = if (prefix.isEmpty() && !time.isAfter(now.toLocalTime())) draft.day.plusDays(1) else draft.day
            return draft.copy(day = day).withTime(time, now)
        }
    }
}

/** A second recognition may only fill the missing time. Invalid answers also consume the slot. */
internal class LockedReminderFollowUp(private val pending: LockedReminderCommand) {
    private var open = true
    fun take(text: String, now: ZonedDateTime, allowed: Boolean): LockedReminderCommand? {
        if (!open) return null
        open = false
        if (!allowed) return null
        return pending.withTime(LockedReminderCommand.timeOnly(text) ?: return null, now)
    }
}
