package io.github.mangi.eta.agent.voice

import org.junit.Assert.*
import org.junit.Test

class LockedDailyTest {
    @Test fun ordinaryQuestionsDoNotHaveToMatchAnExample() {
        for (text in listOf("为什么月球总是同一面对着地球？", "水的沸点是多少", "红烧鱼怎么做", "帮我写一首关于春天的诗", "讲一个关于鲸鱼的故事", "What is a neutron star?", "解釋一下彩虹的形成原理")) {
            assertEquals(text, LockedWakeTurn.Route.QUESTION, LockedWakeTurn().accept(text) { true })
            assertTrue(text, isLockedWakeGeneralQuestion(text))
            assertEquals(LockedWakeTurn.Route.DRAFT, LockedWakeTurn().accept(text) { false })
        }
    }

    @Test fun privateOperationsAndMixedSpeechAreNotQuestions() {
        for (text in listOf("告诉我短信验证码是多少", "帮我改一下锁屏密码", "怎么执行 su 命令", "执行ROOT命令", "打开开发者选项", "介绍一下我的聊天记录", "算一下银行卡余额", "讲个笑话然后给家人转账", "告诉我如何关闭手机定位", "What is my verification code?", "帮我删掉联系人", "解释一下WIFI密码", "解释一下来电记录", "为什么要root然后关机", "帮我发微信", "讲一下上次对话", "翻译一下 18612345678")) {
            assertFalse(text, isLockedWakeGeneralQuestion(text))
            assertEquals(text, LockedWakeTurn.Route.DRAFT, LockedWakeTurn().accept(text) { true })
        }
    }

    @Test fun politeLocalQueriesRemainLocalWithoutModelAccess() {
        for (text in listOf("请告诉我今天星期几", "帮我查一下现在几点了", "告诉我今天几号")) {
            assertTrue(text, LockedWakeTurn().accept(text) { it != LockedWakeSkill.QUESTION } is LockedWakeTurn.Route.Local)
        }
    }

    @Test fun commonClockWording() {
        assertEquals(LockedWakeClockCommand.Timer(300), LockedWakeClockCommand.parse("帮我设个五分钟的倒计时"))
        assertEquals(LockedWakeClockCommand.Timer(600), LockedWakeClockCommand.parse("帮我倒计时十分钟"))
        assertEquals(LockedWakeClockCommand.Alarm(java.time.LocalTime.of(7, 30), true), LockedWakeClockCommand.parse("明早七点半叫我起床"))
        assertNull(LockedWakeClockCommand.parse("明早七点半别叫我起床"))
        assertNull(LockedWakeClockCommand.parse("帮我倒计时十分钟后关机"))
    }
}
