package krd.kurdishai

import java.util.Locale

/**
 * Sound keys for app names, so «تلیگرام», «telegram» and a misheard «تێلێگرام» all meet.
 * Kurdish (Arabic script) and Latin letters become the same consonant code; vowels and weak letters
 * (ا ە ی ێ و ۆ ئ ه، a e i o u w y h) are dropped and doubled sounds count once.
 */
object Phon {

    fun key(s: String): String {
        val x = s.lowercase(Locale.ROOT)
        val sb = StringBuilder()
        var i = 0
        while (i < x.length) {
            val c = x[i]
            val n = if (i + 1 < x.length) x[i + 1] else ' '
            var two = true
            val code: String? = when ("$c$n") {
                "sh" -> "S"
                "ch" -> "C"
                "kh" -> "x"
                "gh" -> "g"
                "ph" -> "f"
                "ck" -> "k"
                "th" -> "t"
                else -> {
                    two = false
                    when (c) {
                        'c' -> if (n == 'e' || n == 'i' || n == 'y') "s" else "k"
                        'b', 'ب' -> "b"
                        'p', 'پ' -> "p"
                        't', 'ت', 'ط' -> "t"
                        'd', 'د' -> "d"
                        'k', 'q', 'ک', 'ق', 'ك' -> "k"
                        'g', 'گ', 'غ' -> "g"
                        'f', 'v', 'ف', 'ڤ' -> "f"
                        's', 'س', 'ص', 'ث' -> "s"
                        'z', 'ز', 'ذ', 'ض', 'ظ' -> "z"
                        'ش' -> "S"
                        'چ' -> "C"
                        'j', 'ج', 'ژ' -> "j"
                        'x' -> "ks"
                        'خ' -> "x"
                        'r', 'ر', 'ڕ' -> "r"
                        'l', 'ل', 'ڵ' -> "l"
                        'm', 'م' -> "m"
                        'n', 'ن' -> "n"
                        in '0'..'9' -> c.toString()
                        in '٠'..'٩' -> ('0' + (c - '٠')).toString()
                        else -> null // vowels, weak letters, spaces and signs
                    }
                }
            }
            if (code != null && !sb.endsWith(code)) sb.append(code)
            i += if (two) 2 else 1
        }
        return sb.toString()
    }

    fun distance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    /**
     * How well a spoken or typed name [q] fits an app name [label], 0…1.
     * Short keys (one or two sounds) only count when they are equal.
     */
    fun score(q: String, label: String): Float {
        val a = key(q)
        val b = key(label)
        if (a.isEmpty() || b.isEmpty()) return 0f
        if (a == b) return 1f
        if (a.length <= 2 || b.length <= 2) return 0f
        val sim = 1f - distance(a, b).toFloat() / maxOf(a.length, b.length)
        // «گووگڵ» for «Google Drive»: the start of a longer name counts a little less
        val pre = if (a.length >= 4 && b.startsWith(a)) 0.86f else 0f
        return maxOf(sim, pre)
    }

    /** The best of [names] for [q] when it is close enough, with its score. */
    fun <T> best(q: String, items: List<T>, names: (T) -> List<String>): Pair<T, Float>? {
        var top: T? = null
        var topScore = 0f
        for (it in items) {
            val s = names(it).maxOfOrNull { n -> score(q, n) } ?: 0f
            if (s > topScore) { top = it; topScore = s }
        }
        val need = if (key(q).length <= 3) 1f else 0.78f
        return if (top != null && topScore >= need) top to topScore else null
    }
}
