package io.github.mangi.eta.agent.voice

import java.text.Normalizer

/** Only an explicit, single, untimed create request can become a write candidate. */
internal sealed interface LockedWakeTodoCommand {
    data class Create(val title: String) : LockedWakeTodoCommand
    enum class Reminder : LockedWakeTodoCommand { TIME_REQUIRED, SCHEDULING_UNAVAILABLE }
    data object Unsupported : LockedWakeTodoCommand

    companion object {
        private const val TITLE_CHARS = "㐀-䶿一-鿿A-Za-z0-9 "
        private const val PAUSE = "[ ,、:]*"
        private const val REQUEST = "(?:(?:[请請]|麻[烦煩]|[劳勞][驾駕])$PAUSE)?(?:[帮幫给給]我$PAUSE)?"
        private const val ITEM = "(?:一?[个個条條项項笔筆]$PAUSE)?"
        private const val LIST = "(?:待[办辦](?:事[项項])?(?:清[单單])?|清[单單])"
        private const val ADD = "(?:新[建增]|[创創]建|添加[到至]?|加[入到上进進至]?|[记記][录錄]?[下到入上进進至]?)(?:一下)?"
        private const val LABEL = "(?:(?:[标標][题題]|[内內]容|名字)(?:是|[为為])?|叫(?:做|作)?)"
        private val datedList = Regex(",的(?=$LIST)")
        private val leading = Regex("$REQUEST$ADD$PAUSE$ITEM$LIST$PAUSE(?:$LABEL$PAUSE)?")
        private val listFirst = Regex("$REQUEST[在往向]?$LIST[里裡中]?$PAUSE$ADD$PAUSE$ITEM(?:$LABEL$PAUSE)?")
        private val embedded = Regex("$REQUEST$ADD$PAUSE$ITEM(.+?)的?$PAUSE$LIST")
        private val trailing = Regex("$REQUEST(?:(?:把|[将將])$PAUSE)?(.+?)$PAUSE$REQUEST$ADD$PAUSE$ITEM$LIST[里裡中]?")
        private val remind = Regex("$REQUEST(?:提醒我|(?:新[增建]|添加|[设設](?:置|定)?)$PAUSE${ITEM}提醒)$PAUSE")
        private val remindEnd = Regex("$REQUEST(.+?)$PAUSE${REQUEST}提醒我")
        private const val NUM = "[0-9零〇一二两兩三四五六七八九十百千]+"
        private const val COUNT = "(?:$NUM|半) *(?:[个個] *)?"
        private val legacyEnd = Regex("[结結]束待[办辦]$")
        private val sentenceEnd = Regex("[。.]$")
        private val titleChars = Regex("[$TITLE_CHARS]{1,24}")
        private val timedChars = Regex("(?:[$TITLE_CHARS]|(?<=[0-9])[:/.-](?=[0-9])){1,64}")
        private val cjkSpace = Regex("(?<=[㐀-䶿一-鿿]) +(?=[㐀-䶿一-鿿0-9])|(?<=[0-9]) +(?=[㐀-䶿一-鿿])")
        private val actionHint = Regex(
            "清[单單]|待[办辦]|提醒|[闹鬧][钟鐘]|[计計][时時]|倒[数數]|to-?do|alarm|timer|countdown|remind", RegexOption.IGNORE_CASE,
        )
        private val unsafe = Regex(
            "不(?:再|用|必|要|需|想|能|可)?$|勿|清[单單]|[删刪]|[换換]成|更改|改掉|改一下|改名|撤回|清空|去掉|[别別勿]|[吗嗎呢]|可以|要不要|需不需要|[哪谁誰]|[为為]何|[几幾][点點]|能[够夠]|[没沒]有|[还還]要|" +
                "^(?:想|我想|我不|我能|我可|能|请|請|要不|要[帮幫]|[没沒]|禁止|麻[烦煩]|把|[将將]|完成|改|查[询詢]|看看|有没有|有沒有|[标標][题題]|[内內]容|叫|的|[这這那]个)|" +
                "^(?:是|为|為|里|裡|中|内容|內容|名字|事项|事項|一?[个個条條项項]|啊|嗯|吧|了|一下|[帮幫给給]我|新增|添加|新建|[记記][录錄]?|加[到入]?)$|[还還又]要|[还還]有|接下[来來去]|" +
                "待[办辦]|[闹鬧][钟鐘]|[计計][时時]|倒[数數]|查天[气氣]|[帮幫给給]我|" +
                "[顺順]便|同[时時]|然[后後]|接[着著]|另外|[还還]要|以及|[并並]|再|或者|[还還]是|(?<=.)[和与與]|" +
                "^[不别別勿]|不要|不用|不必|[无無]需|什[么麼]|怎[么麼]|如何|是否|能否|可否|[吗嗎呢]$|([㐀-䶿一-鿿])不\\1|" +
                "修改|更新|[删刪][除掉]|取消|清除|移除|撤[销銷]|改[成到为為]|[标標][成为為记記]|重命名|[这這那]一?[条條]|" +
                "\\b(and|then|also|or|not|never|what|when|how)\\b",
            RegexOption.IGNORE_CASE,
        )
        // These cues distinguish two local notices, not a date parser or a scheduling commitment.
        private val clockTime = Regex(
            "(?<![0-9])(?:[01]?[0-9]|2[0-3]):[0-5][0-9](?![0-9])|$NUM *[点點]|" +
                "$NUM *[时時](?:半|${NUM}分)|$COUNT(?:小[时時]|分[钟鐘]?|秒[钟鐘]?) *[以之]?[后後]|" +
                "\\b(?:[0-9]{1,2} *(?:am|pm)|noon|midnight)\\b",
            RegexOption.IGNORE_CASE,
        )
        private const val VAGUE_DAYS = "[几幾数數些][天日]"
        private val timeHint = Regex(
            "稍[后後]|一[会會][儿兒]?|晚[点點]|[过過]一[阵陣]|[时時][间間]|[时時]候|[几幾][点點]|提醒|截止|到期|最[早晚]|[定准準][时時]|[尽儘]快|[今明][天日早晚夜晨年月]|[后後次当當隔翌][天日年]|" +
                "星期|[礼禮]拜|[周週][一二三四五六日天末]|[上下本每](?:[个個])?[周週日月年]|[年月][初末底]|[上中下]旬|每天|工作日|(?:[饭飯餐]|下班)[前后後]|" +
                "(?:[过過](?:[个個])?|[这這那隔]|未[来來])$VAGUE_DAYS|$VAGUE_DAYS[之以]?[前后後内內]|" +
                "^[几幾][天日]|" +
                "[早晚]上|[上中下]午|凌晨|傍晚|午夜|早晨|晚些|半[点點]|$COUNT(?:[年月日天周週号號点點时時]|分[钟鐘]|秒|小[时時])|" +
                "[0-9] *[:/.-] *[0-9]|\\b(today|tomorrow|tonight|morning|afternoon|evening|monday|tuesday|wednesday|" +
                "thursday|friday|saturday|sunday|deadline|remind(?:er)?|next +(day|week|month|year)|in +[0-9]+ +(days?|weeks?|hours?|minutes?))\\b|\\bat +[0-9]",
            RegexOption.IGNORE_CASE,
        )

        private data class Result(val command: LockedWakeTodoCommand, val item: Pair<String, String>? = null)

        // Activity checks both routes independently. A failed schedule must never become a plain write.
        fun recognize(text: String): LockedWakeTodoCommand? = classify(text)?.command
        fun timedItem(text: String): Pair<String, String>? = classify(text)?.item

        private fun classify(text: String): Result? {
            val line = Normalizer.normalize(text, Normalizer.Form.NFKC).trim(' ')
            if (!actionHint.containsMatchIn(line.filterNot(Char::isWhitespace))) return null
            val rejected = Result(Unsupported)
            if (text.length > 128 || line.length > 128 || line.any(Char::isISOControl)) return rejected
            val command = sentenceEnd.replace(line, "").trimEnd(' ').replace(cjkSpace, "")
            val body = legacyEnd.replace(command, "").trimEnd(' ')
            if (body.isEmpty()) return rejected
            val tokens = LockedReminderCommand.timeTokens
            val times = tokens.findAll(body).map { it.value }.toList()
            // Keep a separator at each time position: never splice two title fragments together.
            val frame = tokens.replace(body, ",").replace(datedList, ",").trim(' ', ',', '、')
            val start = leading.matchAt(frame, 0) ?: listFirst.matchAt(frame, 0)
            val reminder = remind.matchAt(frame, 0)
            val plain = when {
                start != null -> frame.substring(start.range.last + 1)
                reminder != null -> frame.substring(reminder.range.last + 1)
                else -> (embedded.matchEntire(frame) ?: trailing.matchEntire(frame) ?: remindEnd.matchEntire(frame))
                    ?.groupValues?.get(1) ?: return rejected
            }
            val isReminder = "提醒" in body
            if (isReminder && command != body) return rejected
            val title = if (start != null && times.isNotEmpty()) plain.removeSuffix("提醒我").trimEnd(' ', ',', '、') else plain
            if (title.isBlank() || unsafe.containsMatchIn(title) || "提醒" in title) return rejected
            val concrete = clockTime.containsMatchIn(body)
            val residual = timeHint.containsMatchIn(title) || clockTime.containsMatchIn(title)
            if (!isReminder && times.isEmpty() && !concrete && !residual) {
                return if (titleChars.matches(title)) Result(Create(title)) else rejected
            }
            if (!timedChars.matches(title)) return rejected
            val notice = if (concrete) Reminder.SCHEDULING_UNAVAILABLE else Reminder.TIME_REQUIRED
            if (residual || times.isEmpty() || !titleChars.matches(title)) return Result(notice)
            val whenText = times.joinToString("")
            if (!LockedReminderCommand.validSequence(times)) return rejected
            return Result(notice, whenText to title)
        }
    }
}
