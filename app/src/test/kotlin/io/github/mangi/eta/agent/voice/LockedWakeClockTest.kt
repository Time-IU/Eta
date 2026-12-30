package io.github.mangi.eta.agent.voice

import io.github.mangi.eta.agent.phone.OneShotAlarmRecord
import io.github.mangi.eta.agent.phone.OneShotAlarmVerification
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class LockedWakeClockTest {
    private fun parse(text: String) = LockedWakeClockCommand.parse(text)

    @Test fun explicitAlarmTimesAndDateMarker() {
        fun alarm(hour: Int, minute: Int, day: Boolean = false) = LockedWakeClockCommand.Alarm(LocalTime.of(hour, minute), day)
        assertEquals(alarm(7, 30), parse("新建闹钟 ０７：３０。"))
        assertEquals(alarm(19, 30), parse("設定下午七點三十分的鬧鐘"))
        assertEquals(alarm(7, 30), parse("设置上午七点三十分的闹钟"))
        assertEquals(alarm(20, 5), parse("Set an alarm for 8:05 pm."))
        assertEquals(alarm(0, 0), parse("set an alarm for 12:00 am"))
        assertEquals(alarm(12, 0), parse("set an alarm for 12:00 pm"))
        assertEquals(alarm(7, 0, true), parse("设明早七点的闹钟"))
        assertEquals(alarm(21, 0, true), parse("设置今晚九点的闹钟"))
        assertEquals(alarm(21, 0, true), parse("set an alarm for tomorrow at 21:00"))
        assertEquals(alarm(21, 0, true), parse("set an alarm for 21:00 today"))
    }

    @Test fun alarmNounCanPrecedeDigitalTime() {
        assertEquals(LockedWakeClockCommand.Alarm(LocalTime.of(7, 30), false), parse("定个闹钟07:30"))
    }

    @Test fun politeCreationSupportsHalfPast() {
        assertEquals(LockedWakeClockCommand.Alarm(LocalTime.of(7, 30), false), parse("帮我定个早上七点半的闹钟"))
    }

    @Test fun creationSupportsQuarterPast() {
        assertEquals(LockedWakeClockCommand.Alarm(LocalTime.of(7, 15), false), parse("设置早上七点一刻的闹钟"))
    }

    @Test fun politePrefixesCreationVerbsAndPausesStayInsideSlots() {
        for ((text, time) in listOf(
            "帮我设个闹钟，早上七点半" to LocalTime.of(7, 30),
            "请，帮我設一個鬧鐘：上午七點三刻" to LocalTime.of(7, 45),
            "麻烦你给我加一个下午两点一刻的闹钟" to LocalTime.of(14, 15),
            "新建一个闹钟，定在早上七点半" to LocalTime.of(7, 30),
            "帮我定个闹钟，早上、七点半" to LocalTime.of(7, 30),
        )) assertEquals(text, LockedWakeClockCommand.Alarm(time, false), parse(text))
    }

    @Test fun equivalentDayWordsStillMarkAnExplicitDate() {
        for ((text, time) in listOf(
            "帮我定个明早早上七点半的闹钟" to LocalTime.of(7, 30),
            "定一个闹钟，明早，上午七点一刻" to LocalTime.of(7, 15),
            "请设今早上午七点半的闹钟" to LocalTime.of(7, 30),
            "定个闹钟，今晚上九点三刻" to LocalTime.of(21, 45),
            "定个今晚晚上21:30的闹钟" to LocalTime.of(21, 30),
        )) assertEquals(text, LockedWakeClockCommand.Alarm(time, true), parse(text))
    }

    @Test fun onlyClearCreationCanAskForAMissingTimeOrDayPart() {
        val missing = LockedWakeClockCommand.AlarmIssue.TIME_REQUIRED
        val ambiguous = LockedWakeClockCommand.AlarmIssue.DAY_PART_REQUIRED
        val dated = LockedWakeClockCommand.AlarmIssue.DATE_UNSUPPORTED
        for ((text, issue) in listOf(
            "帮我设个闹钟。" to missing, "加一个下午的闹钟" to missing, "set an alarm" to missing,
            "定个闹钟七点半" to ambiguous, "新建闹钟7:30" to ambiguous,
            "定个07点30分的闹钟" to ambiguous, "set an alarm for 7:30" to ambiguous,
            "给我定明早的闹钟" to dated, "新建闹钟，明天七点半" to dated,
        )) {
            val result = LockedWakeClockCommand.recognize(text)
            assertNull(text, result.command)
            assertEquals(text, issue, result.alarmIssue)
            assertTrue(text, LockedWakeClockCommand.isAlarmLike(text))
        }
    }

    @Test fun nonCreationAndCompositeSpeechCannotCreateOrAskForClarification() {
        for (text in listOf(
            "把闹钟定在早上七点半", "把闹钟定在七点半", "把已有的闹钟改成早上七点半",
            "不要，帮我设个闹钟，早上七点半", "帮我别定个闹钟", "不要定个闹钟",
            "帮我设个闹钟，早上七点半？", "请问能帮我设个闹钟吗", "设置闹钟吗",
            "定个闹钟，顺便启动计时器五分钟", "定个闹钟，早上七点半，下午三点",
            "定个早上七点半和八点的闹钟", "设个闹钟，早上七，点半",
            "先定个闹钟然后查天气", "设个闹钟，别忘了，早上七点半",
            "定个明早晚上的闹钟", "定个明早晚上七点半的闹钟", "定个今晚早上七点半的闹钟",
            "新建闹钟19点半", "新建闹钟七点六十分", "set an alarm for 7:60",
        )) {
            val result = LockedWakeClockCommand.recognize(text)
            assertNull(text, result.command)
            assertNull(text, result.alarmIssue)
            assertTrue(text, LockedWakeClockCommand.isAlarmLike(text))
        }
    }

    @Test fun colloquialAlarmKeepsExplicitDayAcrossNumberVariants() {
        val dated = LockedWakeClockCommand.Alarm(LocalTime.of(7, 30), explicitDay = true)
        for (text in listOf("定个明早7:30的闹钟", "定个明早7点30分的闹钟", "定个明早七点三十分的闹钟", "定個明早七點三十分的鬧鐘")) {
            assertEquals(text, dated, parse(text))
        }
        assertEquals(dated.copy(explicitDay = false), parse("定个早上七点三十分的闹钟"))
        for (text in listOf(
            "不要定个明早7:30的闹钟", "定个明早7:30的闹钟然后计时五分钟",
            "定个下周一7:30的闹钟", "定個不指定時間的鬧 鐘", "set a different alarm",
        )) {
            assertNull(text, parse(text))
            assertTrue(text, LockedWakeClockCommand.isAlarmLike(text))
        }
    }

    @Test fun isolatedDurationWithOrderedBoundedUnits() {
        for ((text, seconds) in listOf(
            "啟動計時器兩小時五分鐘" to 7500, "倒计时一分三十秒" to 90,
            "计时 15 秒" to 15, "start a timer for 1 hour 2 minutes 3 seconds." to 3723,
            "set a timer for 24 hours" to 86400, "start a timer for 1 second" to 1,
        )) assertEquals(text, LockedWakeClockCommand.Timer(seconds), parse(text))
    }

    @Test fun ambiguousOrCompositeCommandsAreRejected() {
        for (text in listOf(
            "新建闹钟七点", "set an alarm for 7:30", "set an alarm for 22:00 pm",
            "set an alarm for 00:00 am", "set an alarm for 07:60", "set an alarm for 24:00",
            "set an alarm for tomorrow 07:00 today", "每天新建闹钟 07:30",
            "如果需要就新建闹钟07:30", "设置下午七点但别建闹钟", "新建闹钟 17:30 然后启动计时器5分钟",
            "启动计时器五分钟？", "start a timer for 5 minutes and set an alarm for 07:00",
            "计时0秒", "start a timer for 25 hours", "start a timer for 1 hour 60 minutes",
            "start a timer for 1 second 2 minutes", "计时1分钟2分钟", "启动计时器1 2秒", "计时-1分钟",
        )) assertNull(text, parse(text))
    }

    @Test fun nextOccurrenceRejectsBoundaryAndDstAmbiguity() {
        val alarm = LockedWakeClockCommand.Alarm(LocalTime.of(7, 30), false)
        val morning = ZonedDateTime.parse("2026-04-05T07:00:00+08:00[Asia/Shanghai]")
        assertEquals(morning.toLocalDate(), alarm.nextOccurrence(morning)?.toLocalDate())
        assertNull(alarm.nextOccurrence(morning.plusMinutes(29).plusSeconds(57)))
        assertEquals(morning.toLocalDate().plusDays(1), alarm.nextOccurrence(morning.plusMinutes(30))?.toLocalDate())
        val dst = LockedWakeClockCommand.Alarm(LocalTime.of(2, 30), false)
        assertNull(dst.nextOccurrence(ZonedDateTime.parse("2026-03-29T00:00:00+01:00[Europe/Berlin]")))
        assertNull(dst.nextOccurrence(ZonedDateTime.parse("2026-10-25T00:00:00+02:00[Europe/Berlin]")))
    }

    @Test fun eachWriteOptInMustStayEnabledAtItsOriginalRevision() {
        val wake = LockedWriteRevision(10, mapOf(LockedWriteSkill.ALARM to 2L, LockedWriteSkill.TIMER to 4L))
        val changed = wake.copy(optIns = mapOf(LockedWriteSkill.TODO to 0L, LockedWriteSkill.ALARM to 2L, LockedWriteSkill.TIMER to 6L))
        assertEquals(mapOf(LockedWriteSkill.ALARM to 2L), wake.unchangedOptIns(changed)?.optIns)
        assertNull(wake.unchangedOptIns(changed.copy(speaker = 11)))
        val timer = LockedWritePermit(wake, 10, LockedWriteSkill.TIMER)
        assertFalse(timer.take(changed, true) { true })
        assertFalse(timer.take(wake, true) { true })
        val removed = wake.copy(optIns = mapOf(LockedWriteSkill.ALARM to 2L))
        assertFalse(LockedWritePermit(wake, 10, LockedWriteSkill.TIMER).take(removed, true) { true })
        assertFalse(LockedWritePermit(wake, 10, LockedWriteSkill.TODO).take(changed, true) { true })
        assertTrue(LockedWritePermit(wake, 10, LockedWriteSkill.ALARM).take(changed, true) { true })
    }

    @Test fun unknownTimerOutcomeConsumesPermitAndDoesNotResubmit() {
        val rev = LockedWriteRevision(10, mapOf(LockedWriteSkill.TIMER to 4L))
        val permit = LockedWritePermit(rev, 10, LockedWriteSkill.TIMER)
        var submits = 0
        fun schedule() = LockedTimerSchedule.once(5, { 234L }, { permit.take(rev, true) { true } }) {
            assertEquals(5234L, it)
            submits++
            throw IllegalStateException("lost response")
        }
        assertEquals(LockedTimerSchedule.Outcome.UNKNOWN, schedule())
        assertEquals(LockedTimerSchedule.Outcome.DENIED, schedule())
        assertEquals(1, submits)
        assertEquals(LockedTimerSchedule.Outcome.PERMISSION, LockedTimerSchedule.once(5, { 0 }, { true }) {
            throw SecurityException("permission revoked")
        })
    }

    @Test fun alarmReadbackRequiresOneFreshUniqueIdAndAnEnabledMatchingNonRepeatingRecord() {
        val original = OneShotAlarmRecord(1, 8, 5, true, 0)
        val fresh = original.copy(id = 2)
        assertTrue(OneShotAlarmVerification.hasEnabledTime(listOf(original), 8, 5))
        assertFalse(OneShotAlarmVerification.hasEnabledTime(listOf(original.copy(enabled = false)), 8, 5))
        assertFalse(OneShotAlarmVerification.hasEnabledTime(listOf(original), 8, 6))
        val before = OneShotAlarmVerification.ids(listOf(original))!!
        fun verified(id: Long, vararg rows: OneShotAlarmRecord) =
            OneShotAlarmVerification.verified(before, id, rows.toList(), 8, 5)
        assertTrue(verified(2, original, fresh))
        assertNull(OneShotAlarmVerification.ids(listOf(original, original)))
        assertFalse(verified(1, original))
        assertFalse(verified(2, original))
        assertFalse(verified(2, original, fresh, fresh))
        assertFalse(verified(2, original, fresh, fresh.copy(id = 3)))
        assertFalse(verified(2, original, fresh.copy(enabled = false)))
        assertFalse(verified(2, original, fresh.copy(repeatMask = 1)))
        assertFalse(verified(2, original, fresh.copy(repeatMask = null)))
        assertFalse(verified(2, original, fresh.copy(hour = 9)))
        assertFalse(verified(2, original, fresh.copy(minute = 9)))
    }
}
