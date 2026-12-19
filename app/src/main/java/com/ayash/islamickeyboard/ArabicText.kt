package com.ayash.islamickeyboard

/** Arabic text helpers shared by every search. */
object ArabicText {

    /** Harakat, Quranic annotation marks, the dagger alif, tatweel and invisible direction marks. */
    private fun isMark(c: Char): Boolean =
        c in '\u0610'..'\u061A' || c in '\u064B'..'\u065F' || c == '\u0670' ||
            c in '\u06D6'..'\u06ED' || c == '\u0640' || c == '\u200E' || c == '\u200F' || c == '\uFEFF'

    /** The text without diacritics, letters untouched. */
    fun stripTashkeel(text: String): String {
        val out = StringBuilder(text.length)
        for (c in text) if (!isMark(c)) out.append(c)
        return out.toString()
    }

    /**
     * Folds text to what people type: no diacritics, one form of alif, ya, ha and hamza seats, Western digits,
     * punctuation as single spaces. Two texts that normalise to the same string are the same words to a search,
     * so a query typed with or without tashkeel finds the same ayah.
     */
    fun normalize(text: String): String {
        val out = StringBuilder(text.length)
        var pendingSpace = false
        for (raw in text) {
            if (isMark(raw)) continue
            val c = when (raw) {
                '\u0622', '\u0623', '\u0625', '\u0671' -> '\u0627' // آ أ إ ٱ → ا
                '\u0649' -> '\u064A' // ى → ي
                '\u0629' -> '\u0647' // ة → ه
                '\u0624' -> '\u0648' // ؤ → و
                '\u0626' -> '\u064A' // ئ → ي
                in '\u0660'..'\u0669' -> '0' + (raw - '\u0660')
                else -> raw
            }
            val keep = c in '\u0621'..'\u064A' || c in '0'..'9' || c in 'a'..'z' || c in 'A'..'Z'
            if (keep) {
                if (pendingSpace && out.isNotEmpty()) out.append(' ')
                pendingSpace = false
                out.append(c.lowercaseChar())
            } else {
                pendingSpace = true
            }
        }
        return out.toString()
    }

    private const val ARABIC_DIGITS = "٠١٢٣٤٥٦٧٨٩"

    /** 255 → ٢٥٥ */
    fun arabicDigits(number: Int): String =
        number.toString().map { if (it in '0'..'9') ARABIC_DIGITS[it - '0'] else it }.joinToString("")
}
