package io.github.mangi.eta.agent.voice

import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class LockedFlexibleTodoTest {
    private val now = ZonedDateTime.parse("2026-12-30T20:38:00+08:00[Asia/Shanghai]")

    // Old prefix-only grammar rejected combined requests and suffixes, missed 清单
    // entirely, and treated 事项 as part of the title.
    @Test fun explicitSingleItemFrames() {
        for (text in listOf("请，帮我新增一条待办事项，买鱼", "麻烦帮我记录一个待办：买鱼",
            "把买鱼加入待办清单", "买鱼，帮我记到清单里", "新建一个买鱼的待办",
            "请给我添加一项清单，买鱼", "帮我在待办清单里加一条，买鱼", "新增待办事项，标题是买鱼")) {
            assertEquals(text, LockedWakeTodoCommand.Create("买鱼"), LockedWakeTodoCommand.recognize(text))
            assertNull(text, LockedReminderCommand.parse(text, now))
        }
        assertEquals(LockedWakeTodoCommand.Create("買魚"), LockedWakeTodoCommand.recognize("請幫我記錄一條待辦事項，買魚"))
    }

    // Previously no reminder draft for a trailing date or a split date and clock.
    @Test fun routedDatesAndTimes() {
        for (text in listOf("请帮我新增一个待办，买鱼，后天", "两天后，帮我把买鱼加到清单",
            "帮我记录一条后天买鱼的待办事项", "买鱼，后天提醒我")) {
            assertEquals(text, LockedWakeTodoCommand.Reminder.TIME_REQUIRED, LockedWakeTodoCommand.recognize(text))
            val draft = requireNotNull(LockedReminderCommand.parse(text, now)) { text }
            assertEquals("买鱼", draft.title)
            assertEquals(now.toLocalDate().plusDays(2), draft.day)
            assertNull(draft.at)
        }
        for (text in listOf("后天，帮我新增待办，买鱼，上午八点半", "添加待办买鱼后天08:30提醒我",
            "請幫我記錄待辦清單，後天，早上八點半，買魚", "新建一个后天早上八点半的待办，买鱼")) {
            assertFalse(text, LockedWakeTodoCommand.recognize(text) is LockedWakeTodoCommand.Create)
            assertEquals(text, now.plusDays(2).withHour(8).withMinute(30), LockedReminderCommand.parse(text, now)?.at)
        }
    }

    @Test fun neitherActivityWritePathAcceptsPartialOrUnsafeCommands() {
        for (text in listOf("请帮我新增待办事项", "把明天加入清单", "新增待办明天早上八点半",
            "记录一条待办，标题是", "可以帮我记录待办买鱼吗", "别把买鱼加入待办", "买鱼暂时不加到待办", "买鱼不要加入清单", "买鱼待办改为买菜",
            "请帮我新增待办，删除买鱼", "新增待办买鱼，开灯", "把买鱼然后开灯加入清单",
            "新增待办后天买鱼明天", "请新增待办，买鱼，上午25点", "新增待办买鱼，明天八点半再开灯",
            "新增待办买鱼明天下午", "买鱼，帮我加入清单吗", "新增待办明天08:30买鱼09:00")) {
            assertFalse(text, LockedWakeTodoCommand.recognize(text) is LockedWakeTodoCommand.Create)
            assertNull(text, LockedReminderCommand.parse(text, now))
        }
    }
}
