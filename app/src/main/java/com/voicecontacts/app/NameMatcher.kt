package com.voicecontacts.app

/** One saved contact, with its name prepared for matching. */
class Contact(val id: Long, val lookupKey: String, val name: String) {
    val norm: String = NameMatcher.normalize(name)
    val normNoSpace: String = norm.replace(" ", "")
    val words: List<String> = norm.split(' ').filter { it.isNotBlank() }
    val skel: String = NameMatcher.skeleton(norm)
    val wordSkels: List<String> = words.map { NameMatcher.skeleton(it) }
}

class Match(val contact: Contact, val score: Double)

/**
 * Finds the contact whose name sounds closest to what was said.
 *
 * Two comparisons are made:
 *  1. Letter by letter, after cleaning the Arabic spelling
 *     (أ/إ/آ → ا, ة → ه, ى → ي, no tashkeel).
 *  2. By "sound skeleton": both Arabic and English names are turned into the
 *     same rough consonant code, so "محمد" ≈ "Mohamed" ≈ "Mohammed".
 */
object NameMatcher {

    // Words people say around the name ("اتصل بـ ...", "كلم ...") that should be ignored.
    private val fillerWords = setOf(
        "اتصل", "اتصلي", "اتصال", "كلم", "كلملي", "كلمني", "عايز", "عاوز", "عايزه", "عاوزه",
        "رقم", "نمره", "هات", "هاتلي", "افتح", "دور", "دورلي", "علي", "يا", "بتاع", "بتاعت",
        "call", "phone", "the", "number"
    )

    fun normalize(input: String): String {
        val sb = StringBuilder()
        for (ch in input.lowercase()) {
            val c = when (ch) {
                'أ', 'إ', 'آ', 'ٱ' -> 'ا'
                'ة' -> 'ه'
                'ى' -> 'ي'
                'ؤ' -> 'و'
                'ئ' -> 'ي'
                else -> ch
            }
            when {
                c in 'ً'..'ٟ' || c == 'ٰ' || c == 'ـ' -> {} // tashkeel / tatweel
                c.isLetterOrDigit() -> sb.append(c)
                else -> sb.append(' ')
            }
        }
        return sb.toString().trim().replace(Regex("\\s+"), " ")
    }

    /** Rough sound code shared by Arabic and English spellings. */
    fun skeleton(normalized: String): String {
        var s = normalized.replace(" ", "")
        s = s.replace("x", "ks")
            .replace("sh", "x").replace("ch", "x")
            .replace("kh", "k").replace("gh", "g")
            .replace("th", "s").replace("dh", "z").replace("ph", "f")
            .replace("ou", "w").replace("oo", "w")

        val out = StringBuilder()
        for (ch in s) {
            val mapped: String = when (ch) {
                // Arabic
                'ب' -> "b"; 'ت' -> "t"; 'ث' -> "s"; 'ج' -> "g"; 'ح' -> "h"; 'خ' -> "k"
                'د' -> "d"; 'ذ' -> "z"; 'ر' -> "r"; 'ز' -> "z"; 'س' -> "s"; 'ش' -> "x"
                'ص' -> "s"; 'ض' -> "d"; 'ط' -> "t"; 'ظ' -> "z"; 'غ' -> "g"; 'ف' -> "f"
                'ق' -> "k"; 'ك' -> "k"; 'ل' -> "l"; 'م' -> "m"; 'ن' -> "n"; 'ه' -> "h"
                'و' -> "w"
                'ا', 'ي', 'ع', 'ء' -> ""
                // English
                'a', 'e', 'i', 'o', 'u', 'y' -> ""
                'w' -> "w"
                'j' -> "g"; 'q' -> "k"; 'c' -> "k"; 'v' -> "f"; 'p' -> "b"
                'b', 'd', 'f', 'g', 'h', 'k', 'l', 'm', 'n', 'r', 's', 't', 'z', 'x' -> ch.toString()
                else -> if (ch.isDigit()) ch.toString() else ""
            }
            for (m in mapped) {
                if (out.isEmpty() || out.last() != m) out.append(m) // "mm" → "m"
            }
        }
        // Ending ة / ه / h is often dropped in one spelling: "فاطمه" vs "Fatma"
        if (out.length > 2 && out.last() == 'h') out.setLength(out.length - 1)
        return out.toString()
    }

    /** What the person said, cleaned, in a few possible readings. */
    private fun spokenVariants(spoken: String): List<String> {
        val words = normalize(spoken).split(' ').filter { it.isNotBlank() }
        val kept = words.filter { it !in fillerWords }
        val result = mutableListOf<String>()
        if (kept.isNotEmpty()) result.add(kept.joinToString(" "))
        // "اتصل بمحمد" → also try "محمد"
        if (kept.size < words.size && kept.isNotEmpty()) {
            val first = kept[0]
            if ((first.startsWith("ب") || first.startsWith("ل")) && first.length > 3) {
                result.add((listOf(first.substring(1)) + kept.drop(1)).joinToString(" "))
            }
        }
        if (result.isEmpty() && words.isNotEmpty()) result.add(words.joinToString(" "))
        return result
    }

    private fun similarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        val d = levenshtein(a, b)
        return 1.0 - d.toDouble() / maxOf(a.length, b.length)
    }

    private fun levenshtein(a: String, b: String): Int {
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

    private fun score(spoken: String, c: Contact): Double {
        if (spoken == c.norm) return 1.0
        val sNoSpace = spoken.replace(" ", "")
        val sSkel = skeleton(spoken)
        val useSkel = sSkel.length >= 2

        var best = similarity(sNoSpace, c.normNoSpace)
        if (useSkel) best = maxOf(best, 0.92 * similarity(sSkel, c.skel))

        // People often say only the first name, so compare against each word too.
        for (i in c.words.indices) {
            best = maxOf(best, 0.95 * similarity(sNoSpace, c.words[i]))
            if (useSkel) best = maxOf(best, 0.88 * similarity(sSkel, c.wordSkels[i]))
        }
        return best
    }

    /** Best matches first. The first recognition result counts a little more. */
    fun rank(spokenResults: List<String>, contacts: List<Contact>, limit: Int = 4): List<Match> {
        val variants = mutableListOf<Pair<String, Double>>()
        spokenResults.forEachIndexed { i, text ->
            val weight = if (i == 0) 1.0 else 0.97
            spokenVariants(text).forEach { variants.add(it to weight) }
        }
        if (variants.isEmpty()) return emptyList()

        return contacts
            .map { c -> Match(c, variants.maxOf { (v, w) -> w * score(v, c) }) }
            .filter { it.score > 0.3 }
            .sortedByDescending { it.score }
            .distinctBy { it.contact.name + "|" + it.contact.id }
            .take(limit)
    }
}
