package io.github.mangi.eta.agent.voice

import io.github.mangi.eta.agent.voice.LockedWakeTurn.Route
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LockedWakeTurnTest {
    @Test fun onlyFirstNonBlankResultCanSubmit() {
        val turn = LockedWakeTurn()
        assertNull(turn.accept("  ") { true })
        assertEquals(Route.QUESTION, turn.accept("为什么天空是蓝色的？") { true })
        assertNull(turn.accept("为什么天空是蓝色的？") { true })
        assertNull(turn.accept("还有什么原因") { true })
    }

    @Test fun disabledStaysLocalEvenAfterSwitchChanges() {
        val turn = LockedWakeTurn()
        assertEquals(Route.DRAFT, turn.accept("一加一等于几") { false })
        assertNull(turn.accept("一加一等于几") { true })
    }

    @Test fun generalKnowledgeAndMath() {
        listOf("一加一等于几", "什麼是光合作用", "Why is the sky blue?", "12 × 3").forEach {
            assertEquals(it, Route.QUESTION, LockedWakeTurn().accept(it) { true })
        }
    }

    @Test fun shortConversationButNotPrivateFollowups() {
        for (text in listOf("你好！", "晚安", "讲讲黑洞", "海洋有多深", "陪我聊聊", "写首诗", "讲一个故事")) assertEquals(Route.QUESTION, LockedWakeTurn().accept(text) { true })
        for (text in listOf("帮我解释病历", "工资是多少", "翻译这段助记词")) assertEquals(Route.DRAFT, LockedWakeTurn().accept(text) { true })
    }

    @Test fun weatherIsOneShotAndOnlyForWholeLocalQuestions() {
        for ((text, day) in listOf(
            "今天的天气咋样" to 0, "明天天气会下雨吗" to 1, "明天是什么天气" to 1, "明天天气怎么样？" to 1, "明天会下雨吗" to 1,
            "今天几度" to 0, "后天要带伞吗" to 2, "请问，本地天气如何？" to 0,
        )) {
            val turn = LockedWakeTurn()
            assertEquals(text, Route.Weather(day), turn.accept(text) { true })
            assertNull(turn.accept(text) { true })
            assertEquals(Route.DRAFT, LockedWakeTurn().accept(text) { false })
        }
        for (text in listOf(
            "明天天气怎么样，顺便打开微信", "今天几度再告诉我密码", "后天要带伞吗并转账",
            "明天上海会下雨吗", "明天和后天天气怎么样", "讲故事然后查天气", "现在几点再设个闹钟",
            "说说上次的对话", "讲讲我的日程", "能不能帮我发条短信",
        )) assertEquals(text, Route.DRAFT, LockedWakeTurn().accept(text) { true })
    }

    @Test fun localTimeAndCalendarNeverNeedTheModel() {
        val now = LocalDateTime.of(2024, 12, 31, 9, 5)
        assertEquals("现在是9点05分。", localClockAnswer("现在几点了", now))
        assertEquals("明天是2025年1月1日，星期三。", localClockAnswer("明天星期几", now))
        for (text in listOf("几点了", "今天几月几号", "今天星期几", "现在周几")) {
            org.junit.Assert.assertTrue(text, LockedWakeTurn().accept(text) { true } is Route.Local)
        }
    }

    @Test fun sensitiveMixedAndUnknownIntentsStayLocal() {
        listOf(
            "我的地址在哪里", "驗 證 碼 是多少", "１２ ３４ ５６ 是什么", "如何转账", "短信里说了什么",
            "可以打電話嗎", "能打开微信吗", "什么是光合作用，再帮我关掉蓝牙", "北京天气怎么样", "上海会下雨吗", "广州几度", "伦敦要带伞吗",
            "What is my password?", "Can you open the camera?", "What is the latest news?", "继续",
        ).forEach { assertEquals(it, Route.DRAFT, LockedWakeTurn().accept(it) { true }) }
    }

    @Test fun questionWordsDoNotAuthorizePersonalOrUnsupportedRequests() {
        for (text in listOf("李小明住哪儿？", "能不能把空调调到二十六度？")) {
            assertEquals(text, Route.DRAFT, LockedWakeTurn().accept(text) { true })
        }
    }

    @Test fun onlyWholeApprovedQuestionsPass() {
        val approved = "为什么天空是蓝色的"
        assertEquals(Route.QUESTION, LockedWakeTurn().accept("请问，$approved？") { true })
        for (text in listOf(approved + "，张三住哪儿", "王小明说$approved",
            "怎么弄？", "这个是什么？", "1234 + 5678", "12 × 3 再记下来",
        )) {
            assertEquals(text, Route.DRAFT, LockedWakeTurn().accept(text) { error("unexpected skill: $it") })
        }
    }

    @Test fun migrateOnlyPreviouslyEffectivePermissions() {
        for (skill in LockedWakeSkill.entries) {
            assertEquals(false, skill.legacyDefault(false, false))
            assertEquals(false, skill.legacyDefault(false, true))
            assertEquals(skill != LockedWakeSkill.WEATHER, skill.legacyDefault(true, false))
            assertEquals(true, skill.legacyDefault(true, true))
        }
    }

    @Test fun eachSkillIsIndependentAndDeniedRoutesNeverFallThrough() {
        val utterances = mapOf(
            LockedWakeSkill.TIME to "现在几点了",
            LockedWakeSkill.DATE to "今天星期几",
            LockedWakeSkill.WEATHER to "明天天气怎么样",
            LockedWakeSkill.QUESTION to "为什么天空是蓝色的",
        )
        for ((skill, text) in utterances) {
            assertEquals(skill, LockedWakeTurn().accept(text) { it == skill }?.skill)
            assertEquals(Route.DRAFT, LockedWakeTurn().accept(text) { it != skill })
        }
    }

    @Test fun unsupportedAndAmbiguousActionsNeverReachQuestion() {
        listOf("能不能设一个闹钟", "能否開啟倒數", "怎么创建待办", "如何建立待辦事項",
            "How to add a to-do?", "Can we make a countdown?", "What alarms exist?",
            "几点和今天星期几", "为什么天空是蓝色的，再创建一个待办").forEach { text ->
            assertEquals(text, Route.DRAFT, LockedWakeTurn().accept(text) { error("unexpected skill: $it") })
        }
    }

    @Test fun rejectEmptyOrEchoedAnswerAndBoundDisplayAndSpeechTogether() {
        val question = "什么是光合作用？"
        assertNull(lockedWakeShortAnswer(null, question))
        assertNull(lockedWakeShortAnswer("  ", question))
        assertNull(lockedWakeShortAnswer("问题：什么是光合作用。", question))
        assertEquals("短答案", lockedWakeShortAnswer(" 短答案 ", question))
        val prefix = "字".repeat(238)
        assertEquals(prefix + "…", lockedWakeShortAnswer(prefix + "😀结束", question))
    }
}
