package io.github.mangi.eta.agent.voice

import java.text.Normalizer
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Main-thread latch: neither an ASR duplicate nor a failed answer opens another turn. */
internal class LockedWakeTurn {
    sealed interface Route {
        object QUESTION : Route
        object DRAFT : Route
        data class Weather(val daysAhead: Int) : Route
        data class Local(val answer: String) : Route
    }

    var accepted = false
        private set

    fun accept(text: String, enabled: Boolean): Route? {
        if (accepted || text.isBlank()) return null
        accepted = true
        if (!enabled || text.length > 256) return Route.DRAFT
        val phrase = Normalizer.normalize(text, Normalizer.Form.NFKC)
            .filterNot(Char::isWhitespace).trimEnd('?', '!', '。', '.').removePrefix("请问").removePrefix(",")
        weather.matchEntire(phrase)?.let {
            return Route.Weather(days.indexOf(it.groupValues[1]).coerceAtLeast(0))
        }
        localClockAnswer(phrase)?.let { return Route.Local(it) }
        return if (isGeneralQuestion(text)) Route.QUESTION else Route.DRAFT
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
private val clock = Regex("(?:现在|当前)?(?:是)?(?:几点(?:钟|几分)?|什么时间|什么时刻|时间)了?[呢啊呀]?")
private val calendar = Regex("(今天|明天|后天|现在)?是?(几月几[日号]|几号|日期|什么日期|星期几|周几|礼拜几|几月几号星期几)[呢啊呀]?")

internal fun localClockAnswer(phrase: String, now: LocalDateTime = LocalDateTime.now()): String? {
    if (clock.matches(phrase)) return now.format(DateTimeFormatter.ofPattern("现在是H点mm分。", Locale.CHINA))
    val match = calendar.matchEntire(phrase) ?: return null
    val offset = days.indexOf(match.groupValues[1]).coerceAtLeast(0)
    val date = now.plusDays(offset.toLong())
    return days[offset] + "是" + date.format(DateTimeFormatter.ofPattern("yyyy年M月d日，EEEE。", Locale.CHINA))
}

private val privateOrAction = Regex(
    "病历|病歷|病情|诊断书|診斷書|病人|患者|处方|處方|确诊|確診|社保|医保|醫保|卡号|卡號|银行卡|工资|薪水|私钥|私鑰|助记词|助記詞|安全码|安全碼|住在|居住|真实姓名|真實姓名|个人|個人|隐私|隱私|我的|我叫|我家|我住|我在|我是|我有|我爸|我妈|我媽|我老婆|我老公|我儿|我女|我刚|我剛|我上次|我昨天|我最近|我姓|我几|我幾|我多大|我去过|我去過|我说过|我說過|我发|我發|我收|我存|我买|我買|我订|我訂|我欠|我还剩|我還剩|我喜欢|我喜歡|我爱|我愛|姓名|名字|生日|地址|住址|位置|定位|附近|导航|導航|路线|路線|" +
        "身份证|身分證|身份證|护照|護照|号码|號碼|手机|手機|联系人|聯絡人|聯繫人|通讯录|通訊錄|电话|電話|通话|通話|拨|撥|" +
        "验证码|驗證碼|动态码|動態碼|密码|密碼|口令|密钥|金鑰|账号|帳號|賬號|账户|帳戶|銀行|银行|余额|餘額|转账|轉帳|轉賬|支付|付款|收款|汇款|匯款|" +
        "短信|簡訊|短訊|消息|訊息|通知|邮件|郵件|邮箱|信箱|微信|聊天|相册|相簿|照片|剪贴|剪貼|剪下板|文件|檔案|记录|紀錄|記錄|健康数据|心率|步数|步數|" +
        "日历|日曆|行程|日程|提醒|闹钟|鬧鐘|计时|計時|便签|備忘|订单|訂單|快递|快遞|外卖|外送|账单|帳單|" +
        "相机|相機|摄像|攝像|电量|電量|静音|靜音|飞行模式|飛航模式|重启|重啟|关机|關機|点击|點擊|滑动|滑動|打开|打開|开启|開啟|关闭|關閉|关掉|關掉|启动|啟動|应用|應用|设置|設定|调[大小高低整]|調[大小高低整]|切换|切換|锁屏|鎖屏|解锁|解鎖|截[图圖屏]|" +
        "亮度|音量|手电|手電|蓝牙|藍牙|无线|無線|热点|熱點|播放|暂停|暫停|拍照|录音|錄音|安装|安裝|删除|刪除|下载|下載|复制|複製|发送|發送|发给|發給|回复|回覆|下单|下單|" +
        "下雨|下雪|有雨|有雪|冷不冷|热不热|带伞|带雨伞|几度|温度|后天|星期几|周几|礼拜几|几号|历史对话|对话历史|上次|刚才|记忆|通讯|发条|发个|扫码|录屏|卸载|清空|购买|红包|" +
        "联网|聯網|查|搜索|搜尋|搜一下|天气|天氣|气温|氣溫|几点|幾點|日期|今天|明天|现在|現在|新闻|新聞|最新|实时|即時|股价|股價|汇率|匯率|工具|执行|執行|" +
        "wechat|whatsapp|wifi|bluetooth|email|password|passcode|verificationcode|securitycode|[0-9零〇一二三四五六七八九幺]{4,}",
)
private val englishRisk = Regex(
    """\b(i|me|my|mine|our|personal|private|address|location|nearby|phone|number|contacts?|calls?|dial|texts?|sms|messages?|mail|inbox|notifications?|photos?|files?|clipboard|history|code|otp|pin|secret|token|account|bank|balance|transfer|pay|payment|money|send|reply|order|buy|calendar|schedule|remind|reminder|alarm|timer|notes?|open|close|launch|start|stop|turn|switch|enable|disable|set|change|delete|install|run|execute|play|pause|unlock|apps?|settings|volume|brightness|flashlight|battery|search|find|check|look up|weather|news|today|tomorrow|now|current|latest|time|date)\b""",
)
private val general = Regex(
    "^(你好|您好|早上好|晚上好|嗨|hello|hi|下次再见|谢谢|謝謝|聊聊天|早安|晚安|下午好|早上好呀|在吗|在不在|最近怎么样|你怎么样|你会做什么|陪我聊聊|聊聊吧|讲个笑话|再见)$|科普一下|讲讲|说说|聊聊|简述|描述一下|推荐一本书|来个笑话|来个故事|背首诗|有何|有什么|有哪些|在哪儿|哪儿|哪天|哪一年|几种|多深|多宽|多厚|多重|多强|怎么样|能不能|会不会|可不可以|好不好|对不对|写[首一]|寫[首一]|讲一个|講一個|讲故事|講故事|讲笑话|講笑話|背[一首]|为什么|為什麼|为何|為何|什么|什麼|怎么|怎麼|如何|多少|几[个年米度]|幾[個年米度]|哪[个個里裡些国國座种種位年]|多久|多高|多远|多遠|多长|多長|多大|多重|多快|几岁|幾歲|谁|誰|吗|嗎|是不是|能否|区别|區別|原理|意思|解释|解釋|介绍|介紹|翻译|翻譯|等于|等於|讲个|講個|" +
        """\b(what|why|who|where|when|which|how|is|are|does|can|explain|define|translate|describe)\b|\d+\s*[-+*/×÷]\s*\d+""",
)

// Unknown intents stay local. Check the entire utterance, not just its question prefix.
private fun isGeneralQuestion(text: String): Boolean {
    val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase()
    if ('@' in normalized || "://" in normalized || englishRisk.containsMatchIn(normalized)) return false
    val compact = normalized.filter(Char::isLetterOrDigit)
    if (compact in setOf("你叫什么名字", "聊聊天", "陪我聊天")) return true
    return !privateOrAction.containsMatchIn(compact) && (general.containsMatchIn(normalized) || general.containsMatchIn(compact))
}

internal fun lockedWakeShortAnswer(result: String?, text: String): String? {
    val answer = result?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val question = text.filter(Char::isLetterOrDigit)
    if (question.isNotEmpty() && answer.filter(Char::isLetterOrDigit).contains(question, ignoreCase = true)) return null
    if (answer.length <= 240) return answer
    return answer.take(239).dropLastWhile { it.isHighSurrogate() }.trimEnd() + "…"
}
