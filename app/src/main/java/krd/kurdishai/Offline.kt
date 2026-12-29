package krd.kurdishai

import android.content.Context
import android.os.BatteryManager
import android.os.Build
import org.json.JSONObject
import java.util.Calendar

/**
 * Everyday Kurdish (and simple English) commands understood on the phone itself:
 * no API key and no internet needed. [parse] reads a sentence, [run] does it on the agent thread
 * and returns a short Kurdish answer.
 */
object Offline {

    class Cmd(val kind: String, val a: String = "", val b: String = "", val c: String = "", val n: Int = 0, val m: Int = 0) {
        /** Simple phone commands are done here even when there is an API key: faster and free. */
        val always: Boolean get() = kind in ALWAYS
    }

    private val ALWAYS = setOf("key", "torch", "vol", "battery", "time", "date", "timer", "alarm", "camera", "settings", "scroll")

    // ---------------------------------------------------------------- text preparation

    /** Kurdish-keyboard letters, ASCII digits, single spaces, no end punctuation. Used for the slots too. */
    fun clean(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            when (ch) {
                in '٠'..'٩' -> sb.append('0' + (ch - '٠'))
                in '۰'..'۹' -> sb.append('0' + (ch - '۰'))
                'ي', 'ى' -> sb.append('ی')
                'ك' -> sb.append('ک')
                'ة' -> sb.append('ە')
                '‌', '‎', '‏', 'ـ' -> {}
                else -> sb.append(ch)
            }
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim().trimEnd('.', '!', '؟', '?', '،', ',').trim()
    }

    /**
     * Same length as [o], one letter for one letter, so a match in the folded text points at the same place
     * in the original: lower case, and ڕ ڵ ێ ۆ written as ر ل ی و (people often type them that way).
     */
    private fun fold(o: String): String {
        val sb = StringBuilder(o.length)
        for (i in o.indices) {
            val ch = o[i]
            sb.append(
                when (ch) {
                    'ڕ' -> 'ر'
                    'ڵ' -> 'ل'
                    'ێ' -> 'ی'
                    'ۆ' -> 'و'
                    'ه' -> if (i == o.length - 1 || o[i + 1] == ' ') 'ە' else 'ه'
                    else -> ch.lowercaseChar()
                }
            )
        }
        return sb.toString()
    }

    /** A sentence with its folded twin; groups are returned from the original. */
    private class T(val o: String) {
        val f = fold(o)
        val words = o.split(' ').size
        var last: MatchResult? = null
        fun find(re: Regex): Boolean { last = re.find(f); return last != null }
        fun whole(re: Regex): Boolean { last = re.matchEntire(f); return last != null }
        fun has(re: Regex) = re.containsMatchIn(f)
        operator fun get(i: Int): String {
            val r = last?.groups?.get(i)?.range ?: return ""
            return o.substring(r.first, r.last + 1).trim()
        }
    }

    private fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    // ---------------------------------------------------------------- patterns (written in folded letters)

    private val GREET = rx("^(سلاو|سلام|های|hi|hello|hey|بەیانی باش|ئیوارە باش|شەو باش|چونی|چونی باشی|باشی)( (گیان|برا|زیرەک|زیرەکی کوردی))?$")
    private val THANKS = rx("^(سوپاس|زور سوپاس|زور زور سوپاس|دەستت خوش|ماندوو نەبیت|thanks|thank you|ئافەرین|دەست خوش)( .{0,24})?$")
    private val HELP = rx("(یارمەتی|چی دەتوانیت بکەیت|چی دەتوانی بکەی|چی دەکەیت|فەرمانەکان|چی دەزانیت|^help$)")

    private val WA = rx("(واتساپ|واتسئاپ|وەتساپ|واتسەپ|واتس ئەپ|واتساب|whatsapp)")
    private val TG = rx("(تلیگرام|تیلیگرام|تلگرام|تەلەگرام|تیلگرام|telegram)")
    private val SMS = rx("(\\bsms\\b|ئیس ئیم ئیس|اس ام اس|مەسج|کورتەنامە|نامەی کورت)")
    private val SAY_VERB = rx("(?:^| )(بلی|بلیت|بنووسە|بنووسی|بنیرە|بنیری)(?: کە| بەم شیوەیە)?(?: ?: ?| |$)")
    private val CHANNEL_PHRASE = rx("(?:^| )(?:(?:لە|بە|لەسەر|بە ریگەی|لە ریگەی) )?(?:واتساپ|واتسئاپ|وەتساپ|واتسەپ|واتس ئەپ|واتساب|whatsapp|تلیگرام|تیلیگرام|تلگرام|تەلەگرام|تیلگرام|telegram|sms|ئیس ئیم ئیس|اس ام اس|مەسج|کورتەنامە|نامەی کورت)(?:ەوە|دا|ەکە)?(?= |$)")
    private val TO_WHO = rx("(?:^| )(?:بە|بو|to) (.+)$")
    private val BODY_WHO = rx("^(?:بە|بو|to) (.+?)(?: ?[:،] ?| بلی | کە )(.+)$")

    private val NOTIFS = rx("(کی نامەی بو ناردووم|کی نامەی ناردووە|کی نامەی بوم ناردووە|نامە نوییەکان|نامەی نوی|ئاگادارییەکان|ئاگادارییەکانم|نامەکانم بخوینەوە|نامەکان بخوینەوە|چ نامەیەکم هەیە|نامەم هەیە|نامەم بو هاتووە|notifications|new messages)")
    private val REPLY = rx("^وەلام(?:ی (.+?))? بدەرەوە(?: و)?(?: بلی| بنووسە)?(?: ?: ?| )(.+)$")

    private val CALL1 = rx("^(?:تکایە )?(?:پەیوەندی|پەیوەندیەک|تەلەفون|زەنگ|کول|کال|call)(?: بکە| لیبدە| بدە| بگرە)? (?:بە|بو|لە|to) (.+)$")
    private val CALL2 = rx("^(?:تکایە )?پەیوەندی (?:بە|بو) (.+?) (?:بکە|بگرە)$")
    private val CALL3 = rx("^(?:تکایە )?(?:بە|بو) (.+?) (?:پەیوەندی|تەلەفون|زەنگ|کول|کال) ?(?:بکە|لیبدە|بدە|بگرە)$")
    private val CALL4 = rx("^(?:call|ring|phone|dial) (.+)$")

    private val ALARM = rx("(ئالارم|ئەلارم|زەنگی ئاگادارکردنەوە|alarm|لە خەو|هەلمستینە|هەلمسینە|بەئاگام بینە|خەبەرم بکەرەوە|بیدارم بکەرەوە|ئاگام بکەرەوە)")
    private val CLOCK = rx("(\\d{1,2}) ?[:.] ?(\\d{2})")
    private val HOUR = rx("(?:^| )(\\d{1,2}|یەک|دوو|سی|چوار|پینج|شەش|حەوت|هەشت|نو|دە|یازدە|دوازدە)(?= |$|ی )")
    private val PM = rx("(ئیوارە|ئیواری|شەو|دوای نیوەرو|پاش نیوەرو|عەسر|\\bpm\\b)")
    private val AM = rx("(بەیانی|بەیانیان|سبەینی زوو|\\bam\\b)")

    private val TIMER = rx("(تایمەر|کاتژمیری پیچەوانە|کاتی پیچەوانە|timer|ئاگادارم بکەرەوە|بیرم بخەرەوە|بانگم بکە|ئاگادارم کە)")
    private val DUR = rx("(\\d+|نیو|یەک|دوو|سی|چوار|پینج|شەش|حەوت|هەشت|نو|دە|پازدە|پانزە|بیست|سی و پینج|چل|چل و پینج|پەنجا|شەست) ?(چرکە|ثانیە|خولەک|خولەکی|دەقیقە|دقیقە|کاتژمیر|سەعات|seconds?|secs?|minutes?|mins?|hours?)( و نیو)?")

    private val TORCH = rx("(چرا|چراکە|لایت|لایتەکە|فلاش|فلاشەکە|تورچ|flashlight|torch)")
    private val ON = rx("(هەلبکە|هەلکە|دابگیرسینە|بکەرەوە|بکەوە|روشن|\\bon\\b|چالاک)")
    private val OFF = rx("(بکوژینەوە|بکوژەوە|بیکوژینەوە|کپ بکە|دابخە|\\boff\\b|ناچالاک)")

    private val VOL = rx("(دەنگ|volume|ساوند)")
    private val MUTE = rx("(بیدەنگ|\\bmute\\b|ببرە|کپ بکە|سایلینت|silent)")
    private val UNMUTE = rx("(دەنگ بکەرەوە|دەنگەکە بکەرەوە|unmute|دەنگ بگەرینەوە)")
    private val UP = rx("(زیاد|بەرز|زورتر|\\bup\\b|بلند)")
    private val DOWN = rx("(کەم|نزم|هیواش|\\bdown\\b)")
    private val PCT = rx("(\\d{1,3}) ?(%|٪|لە سەد|لەسەد)?")

    private val BATTERY = rx("(باتری|شەحن|شارژ|battery|charge)")
    private val TIME = rx("^(?:ئیستا )?(?:کاتژمیر|سەعات) (?:چەندە|چەندە ئیستا|ئیستا چەندە)$|what time|what's the time")
    private val DATE = rx("^(?:ئەمرو|بەرواری ئەمرو|بەروار|ریکەوت|ریکەوتی ئەمرو)(?: چەندە| چییە| چ روژیکە| چ روژیە| چ رۆژێکە)$|^ئەمرو چ روژیکە$|today's date|what day")

    private val BACK = rx("^(بگەریوە|بگەرەوە|دواوە|بچو دواوە|برو دواوە|بگەریوە دواوە|گەرانەوە|back|go back)$")
    private val HOME = rx("^(?:بچو |برو )?(?:بو )?(مالەوە|شاشەی سەرەکی|هوم|home|go home)$")
    private val RECENTS = rx("^(ئەپە کراوەکان|ئەپە کراوەکانم|ئەپە دواییەکان|recents|recent apps)( پیشان بدە| نیشان بدە)?$")
    private val SHOT = rx("(سکرین ?شوت|سکرینشات|سکرین شات|screenshot|وینەی شاشە)")
    private val LOCK = rx("^(موبایلەکە|موبایلەکەم|شاشەکە|شاشە|موبایل) (قوفل بکە|قفل بکە|دابخە|داخە|بکوژینەوە)$|^lock( the)?( phone| screen)?$")
    private val SCROLL = rx("^(?:سکرول|بجولینە|بیجولینە|scroll)(?: بکە)?(?: بو)? (خوارەوە|سەرەوە|down|up)$|^(?:برو|بچو) (?:بو )?(خوارەوە|سەرەوە)$")

    private val PHOTO = rx("^(?:وینە|وینەیەک|سیلفی|selfie)(?: بگرە| بکیشە| بگرە بوم)?$|^take a (photo|picture|selfie)$")
    private val VIDEO = rx("^(?:ڤیدیو|ڤیدیویەک|ڤیدیوی|video)(?: بگرە| تومار بکە| بکیشە)$|^record a video$")

    private val PAGES = listOf(
        "wifi" to rx("(وایفای|وای فای|wi-?fi|وایەرلیس)"),
        "bluetooth" to rx("(بلوتوز|بلووتوز|bluetooth)"),
        "internet" to rx("(ئینتەرنیت|موبایل داتا|داتای موبایل|\\bdata\\b|\\bداتا\\b)"),
        "display" to rx("(رووناکی|برایتنەس|brightness)"),
        "location" to rx("(شوین|لوکەیشن|location|\\bgps\\b|جی پی ئیس)"),
        "sound" to rx("(ریکخستنی دەنگ|رینگتون|ringtone)"),
        "battery" to rx("(پاشەکەوتی باتری|battery saver)")
    )

    private val YT = rx("(یوتیوب|یووتیوب|یوتوب|youtube)")
    private val SONG = rx("^(?:گورانی|گورانیی|گورانییەکی|song) (.+?) (?:لیبدە|بخوینە|دابنی|play)$")
    private val YT_STOP = setOf(
        "لە", "لەسەر", "بو", "دا", "play", "on", "in", "لیبدە", "بگەری", "بدوزەرەوە", "پیشان", "نیشان", "بدە",
        "search", "بکەرەوە", "ببینم", "دابنی", "بخوینە", "کە", "بەدوای", "دوای",
        "برو", "بچو", "سەر", "ناو", "بکەوە", "تکایە", "go", "to", "open"
    )

    private val NAV1 = rx("^(?:ریگای|ریگەی|ریگا|رینیشاندان|رینیشاندانی|رینمایی ریگا)(?: بو)? (.+?)(?: نیشان بدە| پیشان بدە| بدوزەرەوە| بکە| بدە)?$")
    private val NAV2 = rx("^(?:بمبە بو|بمگەیەنە بو|بمبە|بمگەیەنە) (.+)$|^(?:navigate|directions|take me) to (.+)$")
    private val MAPS = rx("^(.+?) لە (?:نەخشە|ماپ|گووگل ماپ)(?:دا)? (?:نیشان بدە|پیشان بدە|بدوزەرەوە)$|^(?:لە نەخشە|لە ماپ)(?:دا)? (?:بگەری بو|بدوزەرەوە) (.+)$")

    private val SEARCH1 = rx("^(?:لە )?(?:گووگل|گوگل|google)(?:دا)? (?:بگەری|سیرچ بکە|search)(?: بو| بەدوای)? (.+)$")
    private val SEARCH2 = rx("^(.+?) (?:لە )?(?:گووگل|گوگل|google)(?:دا)? (?:بگەری|سیرچ بکە)$")
    private val SEARCH3 = rx("^(?:بگەری|سیرچ بکە) (?:بو|بەدوای|بە دوای) (.+)$|^(?:search|google) (?:for )?(.+)$")

    private val TAP1 = rx("^(?:دوگمەی|لەسەر|دەست لە) (.+?) (?:دابگرە|کلیک بکە|لیبدە|بدە)$")
    private val TAP2 = rx("^(?:دەست بدە لە|کلیک بکە لە|tap|click) (.+)$")

    // ---------------------------------------------------------------- understanding

    fun parse(raw: String): Cmd? {
        val o = clean(raw)
        if (o.isEmpty()) return null
        val t = T(o)

        if (t.whole(GREET)) return Cmd("greet")
        if (t.whole(THANKS)) return Cmd("thanks")
        if (t.words <= 5 && t.has(HELP)) return Cmd("help")

        message(t)?.let { return it }

        if (t.find(REPLY)) return Cmd("reply", t[1], t[2])
        if (t.words <= 7 && t.has(NOTIFS)) {
            val app = when {
                t.has(WA) -> "whatsapp"
                t.has(TG) -> "telegram"
                t.has(rx("(فەیسبوک|فەیسبووک|مەسنجەر|messenger)")) -> "messenger"
                t.has(rx("(ئینستا|instagram)")) -> "instagram"
                t.has(rx("(ڤایبەر|ڤایبر|viber)")) -> "viber"
                else -> ""
            }
            return Cmd("notifs", app)
        }

        for (re in listOf(CALL2, CALL3, CALL1, CALL4)) {
            if (t.whole(re)) {
                val who = t[1].ifEmpty { t[2] }
                if (who.isNotEmpty() && who.split(' ').size <= 5) return Cmd("call", who)
            }
        }

        if (t.has(ALARM)) {
            // «ئالارم بۆ ١٠ خولەکی تر» is a countdown, not a clock time
            val countdown = timer(t)
            if (countdown != null && t.has(rx("(خولەک|دەقیقە|دقیقە|چرکە|minute|second)"))) return countdown
            return alarm(t)
        }
        if (t.has(TIMER) || t.f.startsWith("دوای ")) timer(t)?.let { return it }

        if (t.words <= 6 && t.has(TORCH)) {
            if (t.has(OFF)) return Cmd("torch", n = 0)
            if (t.has(ON)) return Cmd("torch", n = 1)
        }

        if (t.words <= 6 && t.has(VOL)) {
            if (t.has(UNMUTE)) return Cmd("vol", "unmute")
            if (t.has(MUTE)) return Cmd("vol", "mute")
            if (t.find(PCT)) {
                val v = t[1].toIntOrNull()
                if (v != null && v in 0..100) return Cmd("vol", "set", n = v)
            }
            if (t.has(UP)) return Cmd("vol", "up")
            if (t.has(DOWN)) return Cmd("vol", "down")
        }

        if (t.words <= 6 && t.has(BATTERY) && !t.has(rx("(پاشەکەوت|saver)"))) return Cmd("battery")
        if (t.has(TIME)) return Cmd("time")
        if (t.has(DATE)) return Cmd("date")

        if (t.whole(BACK)) return Cmd("key", "back")
        if (t.whole(HOME)) return Cmd("key", "home")
        if (t.whole(RECENTS)) return Cmd("key", "recents")
        if (t.words <= 5 && t.has(SHOT) && !t.has(rx("(چییە|چیە|چی تیدایە|ڕوون|روونی)"))) return Cmd("key", "screenshot")
        if (t.whole(LOCK)) return Cmd("key", "lock")
        if (t.whole(SCROLL)) {
            val d = t[1].ifEmpty { t[2] }
            return Cmd("scroll", if (fold(d).let { it.startsWith("سەر") || it == "up" }) "up" else "down")
        }

        if (t.whole(PHOTO)) return Cmd("camera", n = 0)
        if (t.whole(VIDEO)) return Cmd("camera", n = 1)

        if (t.words <= 5) {
            for ((page, re) in PAGES) if (t.has(re)) return Cmd("settings", page, if (t.has(ON) || t.has(OFF)) "toggle" else "")
        }

        if (t.whole(SONG)) return Cmd("youtube", "گۆرانی " + t[1])
        if (t.has(YT)) {
            val q = o.split(' ').filter { w ->
                val fw = fold(w)
                !YT.containsMatchIn(fw) && fw !in YT_STOP
            }.joinToString(" ").trim()
            if (q.isNotEmpty()) return Cmd("youtube", q)
        }

        if (t.whole(MAPS)) return Cmd("maps", t[1].ifEmpty { t[2] })
        if (t.whole(NAV2)) {
            val d = t[1].ifEmpty { t[2] }
            if (d.isNotEmpty() && !rx("^(خوارەوە|سەرەوە|مالەوە)$").matches(fold(d))) return Cmd("nav", d)
        }
        if (t.whole(NAV1)) return Cmd("nav", t[1])

        for (re in listOf(SEARCH1, SEARCH2, SEARCH3)) if (t.whole(re)) return Cmd("search", t[1].ifEmpty { t[2] })

        if (t.whole(TAP1) || t.whole(TAP2)) return Cmd("tap", t[1])
        return null
    }

    /** «بە واتساپ بە ئەحمەد بڵێ دەگەمەوە», «لە تلیگرام بنووسە بۆ ئەحمەد: سڵاو», «SMS بۆ ٠٧٥٠… بنێرە: دێم» */
    private fun message(t: T): Cmd? {
        val channel = when {
            t.has(WA) -> "wa"
            t.has(TG) -> "tg"
            t.has(SMS) -> "sms"
            else -> ""
        }
        val v = SAY_VERB.find(t.f)
        var head: String
        var body: String
        if (v != null) {
            head = t.o.substring(0, v.range.first)
            body = t.o.substring(v.range.last + 1)
        } else {
            val colon = t.o.indexOf(':')
            if (colon < 0 || channel.isEmpty()) return null
            head = t.o.substring(0, colon)
            body = t.o.substring(colon + 1)
        }
        head = stripChannel(head)
        body = stripChannel(body).trim().trimStart(':', ' ')
        var who = ""
        val hf = fold(head)
        TO_WHO.find(hf)?.let { m -> who = head.substring(m.groups[1]!!.range.first).trim() }
        if (who.isEmpty()) {
            val bm = BODY_WHO.matchEntire(fold(body))
            if (bm != null) {
                val r1 = bm.groups[1]!!.range
                val r2 = bm.groups[2]!!.range
                who = body.substring(r1.first, r1.last + 1).trim()
                body = body.substring(r2.first).trim()
            }
        }
        who = who.replace(Regex("\\s*(نامە|نامەیەک|پەیام)$"), "").trim()
        if (who.isEmpty() || body.isEmpty() || who.split(' ').size > 4) return null
        if (channel.isEmpty() && v == null) return null
        // without an app named, only «بە X بڵێ …» is a message; «… بۆ X بنووسە» usually asks me to write something
        if (channel.isEmpty() && v != null && v.groupValues[1] !in setOf("بلی", "بلیت")) return null
        return Cmd("msg", channel, who, body)
    }

    /** Removes «بە واتساپ», «لە تلیگرامەوە», «SMS» … keeping the rest of the original text. */
    private fun stripChannel(s: String): String {
        var out = s
        while (true) {
            val m = CHANNEL_PHRASE.find(fold(out)) ?: break
            out = (out.substring(0, m.range.first) + " " + out.substring(m.range.last + 1)).replace(Regex("\\s+"), " ").trim()
        }
        return out
    }

    private val NUMS = mapOf(
        "یەک" to 1.0, "دوو" to 2.0, "چوار" to 4.0, "پینج" to 5.0, "شەش" to 6.0, "حەوت" to 7.0, "هەشت" to 8.0, "نو" to 9.0,
        "دە" to 10.0, "یازدە" to 11.0, "دوازدە" to 12.0, "پازدە" to 15.0, "پانزە" to 15.0, "بیست" to 20.0, "چل" to 40.0,
        "پەنجا" to 50.0, "شەست" to 60.0, "نیو" to 0.5, "سی و پینج" to 35.0, "چل و پینج" to 45.0
    )

    /** "٧", "پێنج", "سێ" (3) / "سی" (30). [orig] keeps ێ so سێ and سی can be told apart. */
    private fun number(orig: String): Double? {
        val o = orig.trim()
        o.toDoubleOrNull()?.let { return it }
        val f = fold(o)
        if (f == "سی") return if (o.contains('ێ')) 3.0 else 30.0
        return NUMS[f]
    }

    private fun alarm(t: T): Cmd {
        var h = -1
        var m = 0
        if (t.find(CLOCK)) {
            h = t[1].toIntOrNull() ?: -1
            m = t[2].toIntOrNull() ?: 0
        } else if (t.find(HOUR)) {
            val word = t[1]
            h = number(if (fold(word) == "سی") "سێ" else word)?.toInt() ?: -1
            when {
                t.has(rx(" و نیو")) -> m = 30
                t.has(rx("(کەم چارەک|چارەک کەم|چارەکی کەم)")) -> { m = 45; h -= 1 }
                t.has(rx(" و چارەک")) -> m = 15
            }
        } else if (t.has(rx("نیوەرو"))) {
            h = 12
        }
        if (h < 0 || h > 23 || m !in 0..59) return Cmd("say", "کاتەکەی بڵێ، بۆ نموونە: «ئالارم بۆ کاتژمێر ٦:٣٠ ی بەیانی».")
        if (h <= 12) {
            when {
                t.has(PM) -> {
                    val night = t.has(rx("شەو"))
                    if (h == 12) h = if (night) 0 else 12
                    else if (!(night && h <= 4)) h += 12
                }
                t.has(AM) && h == 12 -> h = 0
            }
        }
        if (h == 24) h = 0
        return Cmd("alarm", n = h, m = m)
    }

    private fun timer(t: T): Cmd? {
        var total = 0.0
        for (m in DUR.findAll(t.f)) {
            val r = m.groups[1]!!.range
            val v = number(t.o.substring(r.first, r.last + 1)) ?: continue
            val unit = m.groups[2]!!.value
            val mul = when {
                unit.startsWith("چرکە") || unit.startsWith("ثانیە") || unit.startsWith("sec") -> 1.0
                unit.startsWith("کاتژمیر") || unit.startsWith("سەعات") || unit.startsWith("hour") -> 3600.0
                else -> 60.0
            }
            total += v * mul
            if (m.groups[3] != null) total += 0.5 * mul
        }
        val s = total.toInt()
        if (s <= 0) return null
        return Cmd("timer", n = s)
    }

    // ---------------------------------------------------------------- doing (agent thread)

    fun run(ctx: Context, c: Cmd): String = when (c.kind) {
        "greet" -> "سڵاو! چیت بۆ بکەم؟"
        "thanks" -> "شایانی نییە. هەر کاتێک ویستت لێرەم."
        "help" -> help(false)
        "say" -> c.a
        "key" -> key(c.a)
        "scroll" -> screen { it.scroll(JSONObject().put("direction", c.a)) }.let { if (it == null) A11Y_OFF else if (it.error) "نەمتوانی بیجوڵێنم." else "جوڵاندم." }
        "tap" -> screen { it.tap(JSONObject().put("text", c.a)) }.let {
            when {
                it == null -> A11Y_OFF
                it.note == Agent.declined().note -> "باشە، دەستم لێ نەدا."
                it.error -> "«${c.a}» م لەسەر شاشەکە نەدۆزییەوە."
                else -> "دەستم لە «${c.a}» دا."
            }
        }
        "torch" -> Agent.tool("flashlight", JSONObject().put("on", c.n == 1)).let {
            if (it.error) "نەمتوانی چرا ${if (c.n == 1) "هەڵبکەم" else "بکوژێنمەوە"}." else if (c.n == 1) "چرا هەڵکرا." else "چرا کوژایەوە."
        }
        "vol" -> volume(c)
        "battery" -> battery(ctx)
        "time" -> {
            val now = Calendar.getInstance()
            "ئێستا کاتژمێر ${clock(now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE))}."
        }
        "date" -> date()
        "timer" -> Agent.tool("set_timer", JSONObject().put("seconds", c.n)).let {
            if (it.error) "نەمتوانی کاتژمێری پێچەوانە دابنێم." else "کاتژمێری پێچەوانە بۆ ${duration(c.n)} دانرا."
        }
        "alarm" -> Agent.tool("set_alarm", JSONObject().put("hour", c.n).put("minute", c.m)).let {
            if (it.error) "نەمتوانی ئالارم دابنێم." else "ئالارم بۆ کاتژمێر ${clock(c.n, c.m)} دانرا."
        }
        "camera" -> Agent.tool("open_camera", JSONObject().put("video", c.n == 1)).let {
            if (it.error) "ئەپی کامێرا نەدۆزرایەوە." else "کامێرا کرایەوە."
        }
        "settings" -> Agent.tool("open_settings", JSONObject().put("page", c.a)).let {
            val name = PAGE_NAMES[c.a] ?: c.a
            when {
                it.error -> "نەمتوانی لاپەڕەی $name بکەمەوە."
                c.b == "toggle" -> "لاپەڕەی $name م کردەوە. ئەندرۆید ڕێگە نادات ئەپ خۆی هەڵی بکات یان بیکوژێنێتەوە، بۆیە لێرە دەستی لێبدە."
                else -> "لاپەڕەی $name کرایەوە."
            }
        }
        "youtube" -> Agent.tool("play_youtube", JSONObject().put("query", c.a)).let {
            if (it.error) "نەمتوانی یوتیوب بکەمەوە." else "لە یوتیوب «${c.a}» م کردەوە."
        }
        "nav" -> Agent.tool("navigate", JSONObject().put("destination", c.a)).let {
            if (it.error) "نەمتوانی ڕێنیشاندان دەست پێبکەم." else "ڕێنیشاندان بۆ ${c.a} دەستی پێکرد."
        }
        "maps" -> Agent.tool("show_search", JSONObject().put("query", c.a).put("engine", "maps")).let {
            if (it.error) "نەمتوانی نەخشە بکەمەوە." else "«${c.a}» م لە نەخشەدا کردەوە."
        }
        "search" -> Agent.tool("show_search", JSONObject().put("query", c.a).put("engine", "google")).let {
            if (it.error) "نەمتوانی بگەڕێم." else "گەڕانم بۆ «${c.a}» کرد."
        }
        "notifs" -> notifications(ctx, c.a)
        "reply" -> reply(ctx, c.a, c.b)
        "call" -> call(ctx, c.a)
        "msg" -> message(ctx, c)
        else -> help(true)
    }

    private const val A11Y_OFF = "بۆ ئەمە «کۆنترۆڵی شاشە» پێویستە. لە ⚙ ← ڕێگەپێدانەکان چالاکی بکە."

    private fun screen(block: (AgentService) -> ActResult): ActResult? {
        val svc = AgentService.instance ?: return null
        return block(svc)
    }

    private val PAGE_NAMES = mapOf(
        "wifi" to "Wi-Fi", "bluetooth" to "Bluetooth", "internet" to "ئینتەرنێت", "display" to "ڕووناکیی شاشە",
        "location" to "شوێن (Location)", "sound" to "دەنگ", "battery" to "پاشەکەوتی باتری", "main" to "ڕێکخستنەکان"
    )

    private fun key(k: String): String {
        val svc = AgentService.instance ?: return A11Y_OFF
        if ((k == "screenshot" || k == "lock") && Build.VERSION.SDK_INT < 28) return "ئەمە ئەندرۆید 9 یان نوێتری پێویستە."
        val r = svc.press(k)
        return if (r.error) "نەمتوانی." else when (k) {
            "back" -> "گەڕامەوە."
            "home" -> "چوومە شاشەی سەرەکی."
            "recents" -> "ئەپە کراوەکان."
            "screenshot" -> "وێنەی شاشە گیرا."
            "lock" -> "شاشەکە قوفڵ کرا."
            else -> "باشە."
        }
    }

    private fun volume(c: Cmd): String {
        val input = JSONObject().put("action", c.a)
        if (c.a == "set") input.put("level", c.n)
        var r = Agent.tool("volume", input)
        if (!r.error && (c.a == "up" || c.a == "down")) r = Agent.tool("volume", input) // two steps feel like one change
        if (r.error) return "نەمتوانی دەنگ بگۆڕم."
        val pct = Regex("(\\d+)%").find(r.text)?.groupValues?.get(1)?.toIntOrNull()
        return when (c.a) {
            "mute" -> "بێدەنگ کرا."
            "unmute" -> "دەنگ گەڕایەوە${if (pct != null) " (٪${ku(pct)})" else ""}."
            else -> if (pct != null) "دەنگ گەیشتە ٪${ku(pct)}." else "دەنگ گۆڕدرا."
        }
    }

    private fun battery(ctx: Context): String = try {
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        "باتری ٪${ku(level)} ماوە${if (bm.isCharging) " و شەحن دەکرێت" else ""}."
    } catch (e: Exception) {
        "نەمتوانی باتری بخوێنمەوە."
    }

    private val MONTHS = listOf(
        "کانوونی دووەم", "شوبات", "ئازار", "نیسان", "ئایار", "حوزەیران",
        "تەممووز", "ئاب", "ئەیلوول", "تشرینی یەکەم", "تشرینی دووەم", "کانوونی یەکەم"
    )
    private val DAYS = listOf("یەکشەممە", "دووشەممە", "سێشەممە", "چوارشەممە", "پێنجشەممە", "هەینی", "شەممە")

    private fun date(): String {
        val c = Calendar.getInstance()
        val day = DAYS[c.get(Calendar.DAY_OF_WEEK) - 1]
        return "ئەمڕۆ ${day}یە، ${ku(c.get(Calendar.DAY_OF_MONTH))} ی ${MONTHS[c.get(Calendar.MONTH)]}ی ${ku(c.get(Calendar.YEAR))}."
    }

    // ---------------------------------------------------------------- people and messages

    private val RELATIONS = mapOf(
        "دایکم" to listOf("دایکم", "دایە", "دایک", "mom", "mother", "mama", "ماما"),
        "دایە" to listOf("دایە", "دایکم", "mom", "mama"),
        "باوکم" to listOf("باوکم", "باوە", "بابە", "بابا", "dad", "father", "papa"),
        "بابە" to listOf("بابە", "باوکم", "بابا", "dad"),
        "خوشکەکەم" to listOf("خوشکم", "خوشک", "sister"),
        "خوشکم" to listOf("خوشکم", "خوشک", "sister"),
        "براکەم" to listOf("برام", "برا", "brother"),
        "برام" to listOf("برام", "برا", "brother"),
        "هاوسەرەکەم" to listOf("هاوسەر", "ژنەکەم", "مێردەکەم", "wife", "husband"),
        "ژنەکەم" to listOf("ژنەکەم", "هاوسەر", "wife"),
        "مێردەکەم" to listOf("مێردەکەم", "هاوسەر", "husband")
    )

    private class Who(val name: String?, val number: String?, val problem: String?)

    /** A name or a number → one phone number, or a Kurdish sentence saying why not. */
    private fun resolve(ctx: Context, who: String): Who {
        val digits = who.filter { it.isDigit() || it == '+' }
        if (digits.count { it.isDigit() } >= 5 && who.count { it.isLetter() } <= 2) return Who(null, digits, null)
        val tries = RELATIONS[Actions.norm(who)] ?: listOf(who)
        var found: Comms.Search? = null
        for (q in tries) {
            val s = Comms.searchContacts(ctx, q) ?: return Who(null, null, "ڕێگەی «ناوەکان» نەدراوە. لە ⚙ ← ڕێگەپێدانەکان چالاکی بکە، یان ژمارەکە بڵێ.")
            if (s.hits.isNotEmpty() && !s.close) { found = s; break }
            if (found == null && s.hits.isNotEmpty()) found = s
        }
        val s = found ?: return Who(null, null, "کەسێک بە ناوی «$who» لە ناوەکانتدا نەدۆزرایەوە.")
        val exact = s.hits.filter { Actions.norm(it.first) == Actions.norm(who) }
        val pick = when {
            exact.size == 1 -> exact[0]
            s.hits.size == 1 && !s.close -> s.hits[0]
            else -> null
        }
        if (pick == null) {
            val names = s.hits.take(4).joinToString("، ") { it.first }
            return Who(null, null, if (s.close) "«$who» نەدۆزرایەوە. مەبەستت ئەمانەیە؟ $names" else "چەند کەسێک هەن: $names. ناوی تەواو بڵێ.")
        }
        return Who(pick.first, pick.second.firstOrNull(), null)
    }

    private fun call(ctx: Context, who: String): String {
        val w = resolve(ctx, who)
        val num = w.number ?: return w.problem ?: "ژمارەکە نەدۆزرایەوە."
        val label = w.name ?: num
        val r = Agent.tool("call", JSONObject().put("number", num))
        return when {
            r.note == Agent.declined().note -> "باشە، پەیوەندیم نەکرد."
            r.error -> "نەمتوانی پەیوەندی بکەم."
            r.text.startsWith("Calling") -> "پەیوەندی بە $label دەکەم."
            else -> "ژمارەی $label ئامادەیە؛ دوگمەی پەیوەندی دابگرە."
        }
    }

    private fun message(ctx: Context, c: Cmd): String {
        if (c.a.isEmpty()) {
            return "بە چی بینێرم؟ بۆ نموونە بڵێ: «بە واتساپ بە ${c.b} بڵێ ${c.c}» یان «لە تلیگرام…» یان «SMS…»."
        }
        val w = resolve(ctx, c.b)
        val num = w.number ?: return w.problem ?: "ژمارەکە نەدۆزرایەوە."
        val label = w.name ?: num
        val r = when (c.a) {
            "wa" -> Agent.tool("whatsapp_message", JSONObject().put("number", num).put("text", c.c).put("send", true))
            "tg" -> Comms.telegram(Agent.phoneActions(ctx), num, label, c.c)
            else -> Agent.tool("send_sms", JSONObject().put("number", num).put("text", c.c))
        }
        val app = when (c.a) { "wa" -> "واتساپ"; "tg" -> "تلیگرام"; else -> "SMS" }
        return when {
            r.note == Agent.declined().note -> "باشە، نەمنارد."
            r.note?.contains("نێردرا") == true -> "نامەکە بە $app بۆ $label نێردرا."
            !r.error -> "$app کرایەوە و نامەکە بۆ $label ئامادەیە؛ خۆت دوگمەی ناردن دابگرە."
            r.text.contains("not installed") -> "$app لەسەر مۆبایلەکەت دانەمەزراوە."
            r.text.contains("Screen control is off") -> "$app کرایەوە، بەڵام بۆ ناردنی خۆکار «کۆنترۆڵی شاشە» پێویستە (⚙ ← ڕێگەپێدانەکان)."
            else -> "نەمتوانی نامەکە بە $app بنێرم. ${if (c.a == "tg") "لەوانەیە ئەم ژمارەیە لە تلیگرامدا نەبێت." else ""}".trim()
        }
    }

    private fun notifications(ctx: Context, app: String): String {
        if (!NotifService.enabled(ctx)) return "ڕێگەی «ئاگادارییەکان» نەدراوە. لە ⚙ ← ڕێگەپێدانەکان چالاکی بکە."
        val items = NotifService.items().filter { app.isEmpty() || Actions.norm(it.app).contains(app) || it.pkg.contains(app) }.take(6)
        if (items.isEmpty()) return if (app.isEmpty()) "هیچ نامە یان ئاگادارییەکی نوێت نییە." else "هیچ نامەیەکی نوێی ئەو ئەپەت نییە."
        val sb = StringBuilder("${ku(items.size)} ئاگاداریی نوێ:")
        items.forEach { sb.append("\n• ").append(it.app).append(" — ").append(it.title).append(": ").append(it.text.replace('\n', ' ').take(140)) }
        if (items.any { it.canReply }) sb.append("\nبۆ وەڵامدانەوە بڵێ: «وەڵامی ${items.first { it.canReply }.title} بدەرەوە: …»")
        return sb.toString()
    }

    private fun reply(ctx: Context, who: String, text: String): String {
        if (!NotifService.enabled(ctx)) return "ڕێگەی «ئاگادارییەکان» نەدراوە. لە ⚙ ← ڕێگەپێدانەکان چالاکی بکە."
        val q = Actions.norm(who)
        val item = NotifService.items().firstOrNull { it.canReply && (q.isEmpty() || Actions.norm(it.title).contains(q)) }
            ?: return if (q.isEmpty()) "هیچ نامەیەکی نوێ نییە کە بتوانم وەڵامی بدەمەوە." else "نامەیەکی نوێی $who نییە کە بتوانم وەڵامی بدەمەوە."
        if (!Agent.allow("وەڵامی ${item.title} بدەمەوە؟\n«$text»")) return "باشە، نەمنارد."
        return if (NotifService.reply(ctx, item, text)) "وەڵامەکە بۆ ${item.title} نێردرا." else "${item.app} وەڵامەکەی وەرنەگرت؛ ئەپەکە بکەرەوە."
    }

    // ---------------------------------------------------------------- words

    fun ku(n: Int): String = n.toString().map { if (it in '0'..'9') '٠' + (it - '0') else it }.joinToString("")

    /** 7:30 → «٧:٣٠ ی بەیانی». */
    fun clock(h: Int, m: Int): String {
        val h12 = if (h % 12 == 0) 12 else h % 12
        val part = when (h) {
            in 4..11 -> "ی بەیانی"
            12 -> "ی نیوەڕۆ"
            in 13..16 -> "ی دوای نیوەڕۆ"
            in 17..20 -> "ی ئێوارە"
            else -> "ی شەو"
        }
        return "${ku(h12)}:${ku(m).padStart(2, '٠')} $part"
    }

    fun duration(s: Int): String {
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        val parts = ArrayList<String>()
        if (h > 0) parts.add("${ku(h)} کاتژمێر")
        if (m > 0) parts.add("${ku(m)} خولەک")
        if (sec > 0) parts.add("${ku(sec)} چرکە")
        return parts.joinToString(" و ")
    }

    fun help(unknown: Boolean): String = (if (unknown) "ئەمە بەبێ کلیلی API تێناگەم.\n" else "") + """
بەبێ کلیل ئەمانە دەکەم:
• «تلیگرام بکەرەوە»
• «پەیوەندی بکە بە ئەحمەد»
• «بە واتساپ بە ئەحمەد بڵێ دەگەمەوە»
• «لە تلیگرام بە ئەحمەد بنووسە سڵاو»
• «SMS بۆ ئەحمەد بنێرە: دێم»
• «کێ نامەی بۆ ناردووم؟» / «وەڵامی ئەحمەد بدەرەوە: باشە»
• «ئالارم بۆ ٦:٣٠ ی بەیانی» / «تایمەر ١٠ خولەک»
• «چرا هەڵبکە» / «دەنگ زیاد بکە» / «بێدەنگ بکە»
• «باتری چەندە؟» / «کاتژمێر چەندە؟» / «ئەمڕۆ چ ڕۆژێکە؟»
• «لە یوتیوب گۆرانی کوردی لێبدە» / «لە گووگڵ بگەڕێ بۆ …»
• «ڕێگای هەولێر نیشان بدە»
• «وایفای» / «بلوتوز» / «وێنە بگرە» / «بگەڕێوە» / «سکرینشۆت بگرە»
بۆ گفتوگۆی ئازاد و کاری ئاڵۆز، کلیلی API لە ⚙ دابنێ.""".trim()
}
