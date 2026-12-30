package io.github.mangi.eta.agent.voice

import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LockedRelativeAlarmTest {
    private val now = ZonedDateTime.parse("2026-04-05T10:15:00+08:00[Asia/Shanghai]")

    private fun checkAlarm(text: String, start: ZonedDateTime, target: ZonedDateTime, day: Int) {
        val result = LockedWakeClockCommand.recognize(text, start)
        val alarm = LockedWakeClockCommand.Alarm(target.toLocalTime(), explicitDay = true)
        assertEquals(text, alarm, result.command)
        assertEquals(text, day, result.dayOffset)
        assertEquals(text, target, alarm.nextOccurrence(start))
        assertNull(text, result.alarmIssue)
    }

    @Test fun relativeFormsUseTheSuppliedClock() {
        for (text in listOf(
            "新建一个三分钟后的闹钟", "帮我设个3分钟之后的闹钟", "三分钟后叫醒我", "闹钟定在三分钟后",
            "請，幫我設一個鬧鐘，定在３分鐘後。", "三分鐘以後，叫我起床", "新建一个，三分钟后，闹钟",
        )) checkAlarm(text, now, now.plusMinutes(3), 0)
    }

    @Test fun ceilingAndMidnight() {
        checkAlarm("三分钟后叫我", now.plusNanos(1), now.plusMinutes(4), 0)
        val late = now.withHour(23).withMinute(56)
        checkAlarm("设个三分钟后的闹钟", late.plusSeconds(30), late.plusMinutes(4), 1)
        checkAlarm("一分三十秒后叫醒我", now.plusSeconds(30), now.plusMinutes(2), 0)
    }

    @Test fun spokenDurationsKeepTimerAndAlarmDistinct() {
        for ((phrase, minutes) in listOf("半小时" to 30, "一刻鐘" to 15, "一个半小时" to 90, "兩個半小時" to 150)) {
            checkAlarm("设${phrase}后的闹钟", now, now.plusMinutes(minutes.toLong()), 0)
            for (text in listOf("幫我，開始倒數計時，$phrase", "设${phrase}的倒计时", "启动${phrase}的计时器")) {
                assertEquals(text, LockedWakeClockCommand.Timer(minutes * 60), LockedWakeClockCommand.parse(text))
            }
        }
    }

    @Test fun rejectUnsafeOrAmbiguousTargets() {
        val berlin = ZonedDateTime.parse("2026-10-25T01:30:00+02:00[Europe/Berlin]")
        assertNull(LockedWakeClockCommand.recognize("一小时后叫醒我", berlin).command)
        assertNull(LockedWakeClockCommand.recognize("24小时后叫醒我", now.plusSeconds(1)).command)
        assertNull(LockedWakeClockCommand.recognize("一秒后叫醒我", now.plusSeconds(58)).command)
        assertEquals(LockedWakeClockCommand.AlarmIssue.DAY_PART_REQUIRED,
            LockedWakeClockCommand.recognize("设个七点半的闹钟", now).alarmIssue)
        for (text in listOf(
            "不要设三分钟后的闹钟", "把闹钟定在三分钟后", "三分钟后叫醒我吗", "三分钟后叫我吃饭",
            "三时后叫醒我", "设个三分钟的闹钟", "闹钟定在七点后", "明天三分钟后叫醒我",
            "三，分钟后叫醒我", "零分钟后叫醒我", "25小时后叫醒我", "三分钟五分钟后叫醒我",
            "倒计时一个半小时然后关机", "倒计时半小时？", "计时一小时60分钟", "计时三秒两分钟",
        )) assertEquals(text, LockedWakeClockCommand.Recognition(), LockedWakeClockCommand.recognize(text, now))
    }
}
