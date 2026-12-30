package io.github.mangi.eta.agent.voice

import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class LockedReminderCommandTest {
    private val now = ZonedDateTime.parse("2026-12-30T20:38:00+08:00[Asia/Shanghai]")
    @Test fun dateAndTitleStayFixedUntilASingleTimeOnlyReply() {
        for (phrase in listOf("提醒我2天后买鱼", "提醒我两天后买鱼。", "帮我两天后提醒我买鱼", "请提醒我，后天买鱼", "新建待办后天买鱼", "帮我提醒我 2 天后 买鱼")) {
            val command = requireNotNull(LockedReminderCommand.parse(phrase, now)) { phrase }
            assertEquals("买鱼", command.title)
            assertEquals("2027-01-01", command.day.toString())
            assertNull(command.at)
            val slot = LockedReminderFollowUp(command)
            val plan = slot.take("早上八点。", now.plusSeconds(9), true)
            assertEquals(ZonedDateTime.parse("2027-01-01T08:00:00+08:00[Asia/Shanghai]"), plan?.at)
            assertNull(slot.take("晚上十点", now.plusSeconds(10), true))
        }
    }

    @Test fun invalidRevokedAndAmbiguousRepliesNeverBecomeFreshCommands() {
        val command = requireNotNull(LockedReminderCommand.parse("提醒我两天后买鱼", now))
        for (text in listOf("八点", "早上八点取消", "取消", "早上八点再定个闹钟", "打开手电筒", "明早八点", "晚上八点吗", "08:00？", "25:00", "设置闹钟07:45", "早上八点改成晚上九点")) {
            val slot = LockedReminderFollowUp(command)
            assertNull(text, slot.take(text, now, true))
            assertNull(slot.take("早上八点", now, true))
        }
        assertNull(LockedReminderFollowUp(command).take("08:00", now, false))
        assertNull(LockedReminderFollowUp(command).take("08:00", now.withZoneSameInstant(java.time.ZoneOffset.UTC), true))
        assertNull(LockedReminderFollowUp(command).take("早上八点", now.plusDays(2), true))
    }

    @Test fun completeUtterancesUseTheLocalDayAndNoAmbiguousOrCompositeWrites() {
        for (phrase in listOf("提醒我后天早上八点半买鱼", "后天上午8点30分提醒我买鱼", "提醒我 2 天后 08:30 买鱼", "提醒我兩天後早上八點半買魚")) {
            assertEquals(phrase, now.plusDays(2).withHour(8).withMinute(30), LockedReminderCommand.parse(phrase, now)?.at)
        }
        assertEquals(now.plusMinutes(30), LockedReminderCommand.parse("提醒我30分钟后买鱼", now)?.at)
        assertEquals(now.plusDays(1).withHour(8).withMinute(0), LockedReminderCommand.parse("明早八点提醒我买鱼", now)?.at)
        for (text in listOf("提醒我今天上午八点买鱼", "提醒我明天买鱼再转账", "不要提醒我后天买鱼", "提醒我两天后取消待办", "提醒我后天买鱼吗", "提醒我过几天交材料", "提醒我明天买菜和买鱼", "提醒我明天买鱼后天交报告", "提醒我明天九点六十分买鱼", "提醒我后天关机然后清除数据", "提醒我后天下午25点买鱼", "提醒我明天买鱼？", "提醒我两天后", "提醒我明天早上八点", "明天买鱼", "提醒我今天八点半买鱼", "提醒我明晚早上八点买鱼")) {
            assertNull(text, LockedReminderCommand.parse(text, now))
        }
    }

    @Test fun missingTitleCannotStealMinuteDigits() {
        assertNull(LockedReminderCommand.parse("提醒我明天早上八点三十", now))
        assertEquals("买鱼", LockedReminderCommand.parse("提醒我明天早上八点三十买鱼", now)?.title)
    }

    @Test fun nonexistentAndAmbiguousLocalTimesAreNotScheduled() {
        for (day in listOf("2026-03-28T12:00:00+01:00[Europe/Berlin]", "2026-10-24T12:00:00+02:00[Europe/Berlin]")) {
            val start = ZonedDateTime.parse(day)
            assertNull(LockedReminderCommand.parse("提醒我明天02:30买鱼", start))
        }
    }
}
