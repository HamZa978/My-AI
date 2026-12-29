package krd.kurdishai

import java.text.Normalizer

/**
 * Sorani text for the on-device Kurdish voice: what the speech model can read
 * (letters it knows, numbers as words, Latin words in Kurdish letters) and what
 * the listening model writes (Arabic look-alike letters folded to Kurdish ones).
 */
object KurdishText {

    // ---------------------------------------------------------------- numbers

    private val ONES = arrayOf(
        "سفر", "یەک", "دوو", "سێ", "چوار", "پێنج", "شەش", "حەوت", "هەشت", "نۆ",
        "دە", "یازدە", "دوازدە", "سێزدە", "چواردە", "پازدە", "شازدە", "حەڤدە", "هەژدە", "نۆزدە"
    )
    private val TENS = arrayOf("", "", "بیست", "سی", "چل", "پەنجا", "شەست", "حەفتا", "هەشتا", "نەوەد")

    /** 125 → «سەد و بیست و پێنج», 2000 → «دوو هەزار». */
    fun numberWords(n: Long): String {
        if (n < 0) return "سالب " + numberWords(-n)
        if (n < 20) return ONES[n.toInt()]
        val parts = ArrayList<String>()
        fun group(v: Long, name: String, oneAlone: Boolean) {
            if (v <= 0) return
            parts.add(if (v == 1L && oneAlone) name else numberWords(v) + " " + name)
        }
        var r = n
        group(r / 1_000_000_000_000L, "ترلیۆن", false); r %= 1_000_000_000_000L
        group(r / 1_000_000_000L, "ملیار", false); r %= 1_000_000_000L
        group(r / 1_000_000L, "ملیۆن", false); r %= 1_000_000L
        group(r / 1000L, "هەزار", true); r %= 1000L
        val h = r / 100; r %= 100
        if (h > 0) parts.add(if (h == 1L) "سەد" else ONES[h.toInt()] + " سەد")
        if (r > 0) {
            if (r < 20) parts.add(ONES[r.toInt()])
            else {
                parts.add(TENS[(r / 10).toInt()])
                if (r % 10 != 0L) parts.add(ONES[(r % 10).toInt()])
            }
        }
        return parts.joinToString(" و ")
    }

    private fun digitsAscii(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) sb.append(
            when (ch) {
                in '٠'..'٩' -> '0' + (ch - '٠')
                in '۰'..'۹' -> '0' + (ch - '۰')
                '٫' -> '.'
                '٬' -> ','
                else -> ch
            }
        )
        return sb.toString()
    }

    private fun digitByDigit(d: String) = d.map { ONES[it - '0'] }.joinToString(" ")

    private val NUM = Regex("""(\d{1,3}(?:,\d{3})+|\d+)(?:\.(\d+))?(\s*%)?""")
    private val TIME = Regex("""\b(\d{1,2}):(\d{2})\b""")

    /** Writes every number out as Kurdish words. Phone numbers are read digit by digit. */
    fun numbersToWords(text: String): String {
        var s = digitsAscii(text).replace('٪', '%')
        s = TIME.replace(s) { m ->
            val h = m.groupValues[1].toLong(); val mi = m.groupValues[2].toLong()
            if (mi == 0L) numberWords(h) else numberWords(h) + " و " + numberWords(mi)
        }
        val src = s
        return NUM.replace(src) { m ->
            val whole = m.groupValues[1]
            val frac = m.groupValues[2]
            val pct = m.groupValues[3].isNotBlank()
            val plain = whole.replace(",", "")
            val spoken = when {
                plain.length > 1 && plain.startsWith("0") -> digitByDigit(plain)
                plain.length > 12 -> digitByDigit(plain)
                else -> numberWords(plain.toLong())
            } + when {
                frac.isEmpty() -> ""
                frac.startsWith("0") -> " پۆینت " + digitByDigit(frac)
                frac.length > 6 -> " پۆینت " + digitByDigit(frac)
                else -> " پۆینت " + numberWords(frac.toLong())
            }
            val words = if (pct) "لە سەدا $spoken" else spoken
            val before = src.getOrNull(m.range.first - 1)
            val after = src.getOrNull(m.range.last + 1)
            val lead = if (before != null && before.isLetter()) " " else ""
            // a Kurdish ending stays on the number: «٢٩ی» → «بیست و نۆی», «٣ەم» → «سێیەم»
            if (after != null && after.isLetter() && !pct) {
                lead + words + (if (after in "ەا" && words.last() in "ێۆیاە") "ی" else "")
            } else lead + words + " "
        }
    }

    // ---------------------------------------------------------------- Latin words

    private val WORDS = mapOf(
        "whatsapp" to "واتسئاپ", "telegram" to "تێلیگرام", "google" to "گووگڵ", "youtube" to "یوتیوب",
        "facebook" to "فەیسبووک", "instagram" to "ئینستاگرام", "tiktok" to "تیکتۆک", "snapchat" to "سناپچات",
        "viber" to "ڤایبەر", "messenger" to "مێسنجەر", "gmail" to "جیمەیڵ", "email" to "ئیمەیڵ",
        "claude" to "کلۆد", "anthropic" to "ئەنسرۆپیک", "ai" to "ئەی ئای", "api" to "ئەی پی ئای",
        "wifi" to "وای فای", "wi-fi" to "وای فای", "bluetooth" to "بلووتووس", "ok" to "ئۆکەی", "okay" to "ئۆکەی",
        "iphone" to "ئایفۆن", "android" to "ئەندرۆید", "app" to "ئەپ", "apps" to "ئەپەکان",
        "zip" to "زیپ", "pdf" to "پی دی ئێف", "sms" to "ئێس ئێم ئێس", "gps" to "جی پی ئێس", "usb" to "یو ئێس بی",
        "html" to "ئێچ تی ئێم ئێڵ", "css" to "سی ئێس ئێس", "javascript" to "جاڤاسکریپت", "python" to "پایسۆن",
        "kotlin" to "کۆتلین", "java" to "جاڤا", "online" to "ئۆنلاین", "offline" to "ئۆفلاین",
        "kurdish" to "کوردی", "vekol" to "ڤەکۆڵ"
    )
    private val DIGRAPHS = listOf(
        "sh" to "ش", "ch" to "چ", "th" to "س", "ph" to "ف", "kh" to "خ", "gh" to "غ",
        "oo" to "وو", "ee" to "ی", "ou" to "او", "ck" to "ک", "qu" to "کو"
    )
    private val LETTERS = mapOf(
        'a' to "ا", 'b' to "ب", 'c' to "ک", 'd' to "د", 'e' to "ێ", 'f' to "ف", 'g' to "گ", 'h' to "ه",
        'i' to "ی", 'j' to "ج", 'k' to "ک", 'l' to "ل", 'm' to "م", 'n' to "ن", 'o' to "ۆ", 'p' to "پ",
        'q' to "ک", 'r' to "ر", 's' to "س", 't' to "ت", 'u' to "و", 'v' to "ڤ", 'w' to "و", 'x' to "کس",
        'y' to "ی", 'z' to "ز"
    )
    private val LATIN_WORD = Regex("""[A-Za-z][A-Za-z\-]*""")

    /** «WhatsApp» → «واتسئاپ»; other Latin words are spelled out in Kurdish letters. */
    fun latinToKurdish(text: String): String = LATIN_WORD.replace(text) { m ->
        val w = m.value.lowercase()
        WORDS[w] ?: run {
            if (w.length in 2..4 && m.value.all { it.isUpperCase() }) {
                // acronyms: letter by letter
                return@run m.value.lowercase().map { LETTER_NAMES[it] ?: "" }.joinToString(" ")
            }
            val sb = StringBuilder()
            if (w[0] in "aeiou") sb.append("ئ")
            var i = 0
            while (i < w.length) {
                val two = if (i + 1 < w.length) w.substring(i, i + 2) else ""
                val d = DIGRAPHS.firstOrNull { it.first == two }
                if (d != null) { sb.append(d.second); i += 2; continue }
                // a doubled consonant is one sound: «hello» → «هێلۆ»
                if (i > 0 && w[i] == w[i - 1] && w[i] !in "aeiou") { i++; continue }
                sb.append(LETTERS[w[i]] ?: ""); i++
            }
            sb.toString()
        }
    }
    private val LETTER_NAMES = mapOf(
        'a' to "ئەی", 'b' to "بی", 'c' to "سی", 'd' to "دی", 'e' to "ئی", 'f' to "ئێف", 'g' to "جی", 'h' to "ئێچ",
        'i' to "ئای", 'j' to "جەی", 'k' to "کەی", 'l' to "ئێڵ", 'm' to "ئێم", 'n' to "ئێن", 'o' to "ئۆ", 'p' to "پی",
        'q' to "کیو", 'r' to "ئاڕ", 's' to "ئێس", 't' to "تی", 'u' to "یو", 'v' to "ڤی", 'w' to "دەبڵیو", 'x' to "ئێکس",
        'y' to "وای", 'z' to "زێد"
    )

    // ---------------------------------------------------------------- letters

    /** Arabic and Persian look-alikes onto the Kurdish letters. Keeps ئ (the speech model knows it). */
    fun foldLetters(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            val next = if (i + 1 < s.length) s[i + 1] else ' '
            when {
                // «ه» typed with a joiner-breaker is the vowel ە
                ch == 'ه' && next == '‌' -> { sb.append('ە'); i += 2; continue }
                ch == 'ك' -> sb.append('ک')
                ch == 'ي' || ch == 'ى' -> sb.append('ی')
                ch == 'ة' || ch == 'ۀ' -> sb.append('ە')
                ch == 'ھ' -> sb.append('ه')
                ch == 'أ' || ch == 'إ' || ch == 'آ' || ch == 'ٱ' -> sb.append('ا')
                ch == 'ؤ' -> sb.append('و')
                ch == 'ـ' || ch == '‌' || ch == '‍' || ch == '‏' || ch == '‎' -> {}
                ch in 'ً'..'ْ' || ch == 'ٰ' -> {}
                else -> sb.append(ch)
            }
            i++
        }
        return sb.toString()
    }

    private val SPACES = Regex("""[ \t ]+""")

    /**
     * Turns any answer into text the speech model reads well: no markdown, links, emoji or code,
     * numbers as words, Latin words in Kurdish letters, Kurdish punctuation.
     */
    fun forSpeech(raw: String): String {
        var s = raw
            .replace(Regex("""```[\s\S]*?```"""), " ")
            .replace(Regex("""https?://\S+"""), " ")
            .replace(Regex("""[*_#>`|~]+"""), " ")
            .replace(Regex("""\[([^\]]*)]\([^)]*\)"""), "$1")
        s = foldLetters(s)
        s = numbersToWords(s)
        s = latinToKurdish(s)
        val sb = StringBuilder(s.length)
        for (ch in s) sb.append(
            when (ch) {
                ',' -> '،'
                '?' -> '؟'
                ';' -> '؛'
                '«', '»', '“', '”' -> '"'
                '(', ')', '[', ']', '{', '}' -> '،'
                '…' -> '.'
                '–', '—' -> '-'
                '\r' -> ' '
                else -> ch
            }
        )
        return sb.toString()
            .replace(SPACES, " ")
            .replace(Regex("""\s*\n\s*"""), "\n")
            .replace(Regex(""" +([،.؟!:؛])"""), "$1")
            .replace(Regex("""(?:،\s*)+([.؟!؛])"""), "$1")
            .replace(Regex("""([،.؟!؛])(?:\s*،)+"""), "$1")
            .replace(Regex("""^،+\s*"""), "")
            .replace(Regex("""([،؛])(?=[^\s\d])"""), "$1 ")
            .trim()
    }

    /**
     * Sentences of a comfortable length for one pass of the speech model
     * (very long inputs make it ramble at the end).
     */
    fun chunks(text: String, max: Int = 180): List<String> {
        val out = ArrayList<String>()
        val sentences = Regex("""[^.!؟?\n؛]+[.!؟?؛]*|\n""").findAll(text).map { it.value.trim() }.filter { it.isNotEmpty() }
        var cur = StringBuilder()
        fun flush() { if (cur.isNotBlank()) out.add(cur.toString().trim()); cur = StringBuilder() }
        for (sen in sentences) {
            var s = sen
            while (s.length > max) {
                var cut = s.lastIndexOf('،', max)
                if (cut < max / 3) cut = s.lastIndexOf(' ', max)
                if (cut < max / 3) cut = max
                flush(); out.add(s.substring(0, cut + if (cut < s.length && s[cut] == '،') 1 else 0).trim())
                s = s.substring(minOf(s.length, cut + 1)).trim()
            }
            if (cur.length + s.length + 1 > max) flush()
            if (cur.isNotEmpty()) cur.append(' ')
            cur.append(s)
            if (cur.length > max * 2 / 3) flush()
        }
        flush()
        return out.filter { t -> t.any { it.isLetter() } }
    }

    /**
     * Ids for the Piper speech model: start, then each letter followed by the pad, then end.
     * Letters are split the way the model was trained (NFD: ئ becomes ي + hamza); unknown signs are skipped.
     */
    fun piperIds(text: String, idMap: Map<String, Int>): LongArray {
        val d = Normalizer.normalize(text, Normalizer.Form.NFD)
        val pad = (idMap["_"] ?: 0).toLong()
        val ids = ArrayList<Long>(d.length * 2 + 3)
        ids.add((idMap["^"] ?: 1).toLong())
        ids.add(pad)
        var i = 0
        while (i < d.length) {
            val cp = d.codePointAt(i)
            val key = String(Character.toChars(cp))
            i += Character.charCount(cp)
            val id = idMap[key] ?: continue
            ids.add(id.toLong()); ids.add(pad)
        }
        ids.add((idMap["$"] ?: 2).toLong())
        return ids.toLongArray()
    }

    // ---------------------------------------------------------------- what the listening model writes

    /** The listening model's text, cleaned the way its training text was. */
    fun cleanHeard(raw: String): String {
        val n = Normalizer.normalize(raw, Normalizer.Form.NFC)
        return digitsAscii(foldLetters(n)).replace(SPACES, " ").replace(Regex("""\s+"""), " ").trim()
    }
}
