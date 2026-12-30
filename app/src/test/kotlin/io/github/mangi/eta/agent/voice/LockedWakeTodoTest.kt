package io.github.mangi.eta.agent.voice

import org.junit.Assert.*
import org.junit.Test

class LockedWakeTodoTest {
    @Test fun acceptsShortCreateCommandsAndKeepsLegacyFraming() {
        for ((phrase, title) in listOf(
            "新建待办：取快递 结束待办。" to "取快递",
            "新增待辦 取包裹 結束待辦" to "取包裹",
            "新建待办买鱼" to "买鱼",
            "新建待办买几本书" to "买几本书",
            "新增待辦買幾本書" to "買幾本書",
            "新建待办数数鱼" to "数数鱼",
            "新建待办数日历上的红圈" to "数日历上的红圈",
            "新增待辦數天上的星星" to "數天上的星星",
            "新建待办数天花板上的螺丝" to "数天花板上的螺丝",
            "新建待办数天台上的花盆" to "数天台上的花盆",
            "帮我加个待办，买鱼" to "买鱼",
            "幫我加個待辦，買魚。" to "買魚",
            "新建待办买不粘锅" to "买不粘锅",
            "新建待办：跟进 QA 2" to "跟进 QA 2",
        )) {
            assertEquals(phrase, LockedWakeTodoCommand.Create(title), LockedWakeTodoCommand.recognize(phrase))
        }
    }

    @Test fun incompleteOrUnsafeActionsStayLocalWithoutCreatingATitle() {
        for (text in listOf(
            "新建待办", "新建待办 结束待办", "想新建待办 取快递 结束待办",
            "新建待办 买菜然后设闹钟 结束待办", "新建待办 买菜 然 后 发短信 结束待办",
            "新建待办 买菜，开灯 结束待办", "新建待办 买菜 结束待办再告诉我天气",
            "新建待办 ${"字".repeat(25)} 结束待办", "新建待办 买菜 结束待办？",
            "帮我加个待办，买鱼吗", "新建待办买不买鱼", "新建待办买什么鱼",
            "别新建待办买鱼", "新建待办不要买鱼", "新建待办买鱼和买菜",
            "新建待办 买鱼然后开灯", "新建待办 买鱼\n开灯", "把买鱼待办改成买肉", "完成买鱼待办",
            "新建待办把买鱼标为完成", "不要提醒我明天八点买鱼", "提醒我明天八点买鱼吗",
            "提醒我明天八点买鱼然后开灯", "提醒我买鱼提醒我买菜", "Can you start a timer?",
        )) {
            assertEquals(text, LockedWakeTodoCommand.Unsupported, LockedWakeTodoCommand.recognize(text))
        }
        assertNull(LockedWakeTodoCommand.recognize("明天天气怎么样"))
    }

    @Test fun reminderOrDeadlineWithoutAClockTimeNeedsSpecificTime() {
        for (text in listOf(
            "提醒我2天后买鱼", "提醒我买鱼", "請提醒我，星期五買魚", "帮我设个提醒，明早买鱼",
            "新建待办当日买鱼结束待办", "新建待办星期五买鱼结束待办", "新建待办 周五前交报告",
            "新建待办半点拿药", "新建待办两天内交报告", "新建待办下个月交报告", "新建待办月底交报告",
            "新建待办今年换护照", "新建待办下班后买鱼", "新建待办 12月30日取快递", "新建待办 取快递明早提醒我", "新建待办 buy fish in 2 days",
        )) {
            assertEquals(text, LockedWakeTodoCommand.Reminder.TIME_REQUIRED, LockedWakeTodoCommand.recognize(text))
        }
    }

    @Test fun vagueRelativeDaysAreLocalReminderNotUntimedWrites() {
        for (phrase in listOf(
            "新建待办过几天买鱼", "新建待办数天后买鱼", "新建待办几天后买鱼", "新建待办买鱼几天内",
            "新建待办过些天交材料", "新建待办下旬前交材料", "新建待办每天喂鱼",
            "新增待辦過幾天買魚", "新建待办过个几日买鱼", "新建待办这几天买鱼", "新建待办未来几天买鱼",
        )) {
            assertEquals(phrase, LockedWakeTodoCommand.Reminder.TIME_REQUIRED, LockedWakeTodoCommand.recognize(phrase))
        }
    }

    @Test fun reminderWithClockTimeIsExplicitlyUnavailableNeverAnUntimedTitle() {
        for (text in listOf(
            "提醒我后天早上八点半买鱼", "提醒我 2 天后上午 8 点买鱼", "提醒我2天后０８：３０买鱼",
            "提醒我30分钟后买鱼", "新建待办2分后买鱼", "新建待办明天七点半买鱼结束待办", "新建待办 取快递 明早8:30提醒我",
        )) {
            assertEquals(text, LockedWakeTodoCommand.Reminder.SCHEDULING_UNAVAILABLE, LockedWakeTodoCommand.recognize(text))
        }
    }

    @Test fun handoffExpiresIsConsumedAndCannotConsumeAnotherLaunch() {
        var now = 10L
        val bank = LockedWriteWakeProofs { now }
        val rev = LockedWriteRevision(1, mapOf(LockedWriteSkill.TODO to 2L))
        val old = bank.offer(rev)
        val current = bank.offer(rev)
        assertNull(bank.take(old))
        assertEquals(rev, bank.take(current))
        assertNull(bank.take(current))
        val expired = bank.offer(rev)
        now += 5_000L
        assertNull(bank.take(expired))
        val removed = bank.offer(rev)
        assertNull(bank.offer(null))
        assertNull(bank.take(removed))
    }

    @Test fun writePermitIsOneShotEvenWhenDenied() {
        val revision = LockedWriteRevision(2, mapOf(LockedWriteSkill.TODO to 5L))
        data class Case(val current: LockedWriteRevision, val command: Long, val waited: Boolean, val focused: Boolean, val pass: Boolean)
        val cases = listOf(
            Case(revision, 2, true, true, true), Case(revision, 2, false, true, false),
            Case(revision, 2, true, false, false), Case(revision, 1, true, true, false),
            Case(revision.copy(speaker = 3), 2, true, true, false), Case(revision.copy(optIns = mapOf(LockedWriteSkill.TODO to 7L)), 2, true, true, false),
        )
        for (case in cases) {
            val permit = LockedWritePermit(revision, case.command, LockedWriteSkill.TODO)
            assertEquals(case.pass, permit.take(case.current, case.waited) { case.focused })
            assertFalse(permit.take(revision, true) { true })
        }
    }
}
