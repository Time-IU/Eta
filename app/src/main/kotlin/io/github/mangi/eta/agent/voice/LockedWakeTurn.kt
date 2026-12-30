package io.github.mangi.eta.agent.voice

import java.text.Normalizer
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Main-thread latch: neither an ASR duplicate nor a failed answer opens another turn. */
internal class LockedWakeTurn {
    sealed interface Route {
        val skill: LockedWakeSkill?
        object QUESTION : Route { override val skill = LockedWakeSkill.QUESTION }
        object DRAFT : Route { override val skill = null }
        data class Weather(val daysAhead: Int) : Route { override val skill = LockedWakeSkill.WEATHER }
        data class Local(val answer: String, override val skill: LockedWakeSkill) : Route
    }

    var accepted = false
        private set

    fun accept(text: String, allowed: (LockedWakeSkill) -> Boolean): Route? {
        if (accepted || text.isBlank()) return null
        accepted = true
        if (text.length > 256) return Route.DRAFT
        fun enabled(route: Route) = route.takeIf { it.skill?.let(allowed) == true } ?: Route.DRAFT
        val phrase = Normalizer.normalize(text, Normalizer.Form.NFKC)
            .filterNot(Char::isWhitespace).trimEnd('?', '!', '。', '.').removePrefix("请问").removePrefix(",")
        weather.matchEntire(phrase)?.let {
            return enabled(Route.Weather(days.indexOf(it.groupValues[1]).coerceAtLeast(0)))
        }
        val clockText = phrase.replaceFirst(clockRequest, "")
        localClockAnswer(clockText)?.let {
            val skill = if (clock.matches(clockText)) LockedWakeSkill.TIME else LockedWakeSkill.DATE
            return enabled(Route.Local(it, skill))
        }
        return if (isLockedWakeGeneralQuestion(text)) enabled(Route.QUESTION) else Route.DRAFT
    }
}

private val days = listOf("今天", "明天", "后天")
private val weather = Regex(
    "(?:帮我|给我)?(?:查一下|查查|查|看看|告诉我)?(?:本地|这里|这边)?" +
        "(今天|明天|后天|现在)?(?:本地|这里|这边)?的?" +
        "(?:天气(?:预报|怎么样|咋样|如何|好不好|好吗|是什么样的|怎么样了|会不会下雨|会下雨吗|要带伞吗|冷不冷|热不热|多少度)?|是什么天气|什么天气|" +
        "(?:气温|温度)?(?:是|有)?(?:几度|多少度)|(?:气温|温度)(?:是多少|多少|怎么样)?|" +
        "(?:会不会|会|要)?(?:下雨|下雪)吗?|有[雨雪]吗|下不下雨|" +
        "(?:要不要|需不需要|需要|要|用不用)带雨?伞吗?|带雨?伞吗|冷不冷|热不热)[呢啊呀]?",
)
private val clockRequest = Regex("^(?:[请請]你?)?(?:告[诉訴]我|[帮幫]我(?:看看|查一下|查查)|[报報]一下),?")
private val clock = Regex("(?:现在|当前)?(?:是)?(?:几点(?:钟|几分)?|什么时间|什么时刻|时间)了?[呢啊呀]?")
private val calendar = Regex("(今天|明天|后天|现在)?是?(几月几[日号]|几号|日期|什么日期|星期几|周几|礼拜几|几月几号星期几)[呢啊呀]?")

internal fun localClockAnswer(phrase: String, now: LocalDateTime = LocalDateTime.now()): String? {
    if (clock.matches(phrase)) return now.format(DateTimeFormatter.ofPattern("现在是H点mm分。", Locale.CHINA))
    val match = calendar.matchEntire(phrase) ?: return null
    val offset = days.indexOf(match.groupValues[1]).coerceAtLeast(0)
    val date = now.plusDays(offset.toLong())
    return days[offset] + "是" + date.format(DateTimeFormatter.ofPattern("yyyy年M月d日，EEEE。", Locale.CHINA))
}

// Keep common greetings and short questions; allow ordinary topics without giving the model tools.
private val approvedGeneralQuestions = setOf(
    "你好", "您好", "早上好", "晚上好", "嗨", "hello", "hi", "谢谢", "謝謝",
    "早安", "晚安", "下午好", "再见", "再見", "在吗", "在嗎", "你会做什么", "你會做什麼",
    "你叫什么名字", "你叫什麼名字", "聊聊天", "陪我聊天", "陪我聊聊", "聊聊吧",
    "讲个笑话", "講個笑話", "讲一个故事", "講一個故事", "写首诗", "寫首詩",
    "为什么天空是蓝色的", "為什麼天空是藍色的", "why is the sky blue",
    "什么是光合作用", "什麼是光合作用", "what is photosynthesis",
    "讲讲黑洞", "講講黑洞", "什么是黑洞", "什麼是黑洞", "海洋有多深",
    "一加一等于几", "一加一等於幾",
)

private val smallArithmetic = Regex("""[0-9]{1,3} *[+×÷*] *[0-9]{1,3}""")

internal fun isLockedWakeGeneralQuestion(text: String): Boolean {
    if (text.length > 256) return false
    val phrase = text.trim().trimEnd('?', '？', '!', '！', '。', '.').lowercase(Locale.ROOT)
        .removePrefix("请问").removePrefix("請問").removePrefix("，").removePrefix(",").trimStart(' ')
    if (phrase in approvedGeneralQuestions || smallArithmetic.matches(phrase)) return true
    val normalized = Normalizer.normalize(phrase, Normalizer.Form.NFKC)
    if (normalized.length !in 3..160 || normalized.any { it.isISOControl() }) return false
    val topic = normalized.replace(" ", "")
    if (nonPublic.containsMatchIn(topic) || !plainTopic.matches(normalized)) return false
    return ordinaryChinese.matches(topic) || ordinaryEnglish.matches(normalized)
}

// Exactly the same predicate is checked at routing and again at the isolated provider boundary.
// Text here can generate only a spoken answer, never executable commands, tool calls or follow-ups.
private val plainTopic = Regex("""[\p{L}\p{N} '’+×÷*\-]{3,160}""")
private val nonPublic = Regex(
    "[0-9]{4}|[零〇一二三四五六七八九]{5}|[密秘][码碼钥鑰]|口令|助[记記][词詞]|[驗验][证證][码碼]|" +
        "^[这這那][个個]|我的|你[刚剛]|住哪|住址|地址|位置|定位|相[册冊机機]|通[讯訊][录錄]|[聯联]系人|[簡简短]信|短信|[电電][话話]|来电|來電|" +
        "日[历曆程]|通知|[记記][录錄忆憶]|上次|[对對][话話]|聊天|微信|[银銀]行|[余餘][额額]|[账帳戶户]|工[资資]|病[历歷]|" +
        "[关關][闭閉掉机機]|打[开開]|[开開][启啟]|[设設][置定]|重[启啟]|[执執]行|命令|[删刪]|付[款钱錢]|支付|[发發]送|" +
        "[闹鬧][钟鐘]|提醒|待[办辦]|[计計][时時]|倒[数數]|[锁鎖]屏|[权權]限|密[语語]|密保|蓝牙|藍牙|音量|手[电電]|" +
        "天气|天氣|[温溫]度|几度|下雨|下雪|带伞|几点|[星週]期几|[顺順]便|[然之][后後]|[同并並][时時]|最新|[实實][时時]|" +
        "countdown|to-?do|root|adb|shell|password|passcode|secret|token|account|creditcard|verification|address|contact|private|" +
        "phone|call|email|message|payment|payfor|unlock|delete|camera|alarm|timer|remind|weather|latest|news|wifi|bluetooth|open|send|my|device",
)
private val ordinaryChinese = Regex(
    "(?:[请請]|麻[烦煩]你?)?(?:[帮幫]我|[给給]我)?(?:" +
        "(?:[为為]什[么麼]|什[么麼]是|什[么麼]叫|如何|怎[么麼](?:做|[样樣]|才能)|" +
        "[讲講](?:一?[个個]|[讲講])|[说說][说說]|介[绍紹]|解[释釋]|科普|分析|比[较較]|推荐|推薦|[写寫]|翻[译譯]|算一下|算算).+|" +
        ".{2,}(?:是什[么麼]|怎[么麼](?:做|算|[读讀]|[说說]|形成|[样樣])|有什[么麼]|有多|是多少|等[于於]|有哪些|(?<![说說])[为為]什[么麼]|有[没沒]有|能不能).*|" +
        ".{2,}(?:[吗嗎]|[对對]不[对對]|哪[个個]好|有[几幾][种種]|是哪[里裡]|是[谁誰]|是哪年|[几幾]年|多少[岁歲]))",
)
private val ordinaryEnglish = Regex("(?:what (?:is|are|causes)|why|how (?:do|does|did|to)|explain|describe|write|tell me about|translate) [a-z].+")

internal fun lockedWakeShortAnswer(result: String?, text: String): String? {
    val answer = result?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val question = text.filter(Char::isLetterOrDigit)
    if (question.isNotEmpty() && answer.filter(Char::isLetterOrDigit).contains(question, ignoreCase = true)) return null
    if (answer.length <= 240) return answer
    return answer.take(239).dropLastWhile { it.isHighSurrogate() }.trimEnd() + "…"
}
