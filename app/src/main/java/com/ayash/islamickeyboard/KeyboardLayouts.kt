package com.ayash.islamickeyboard

/** One key: what it shows, what it does and how wide it is next to its neighbours. */
data class Key(
    val label: String,
    val code: Int = CHAR,
    val text: String = label,
    val weight: Float = 1f,
    val special: Boolean = false,
    /** Shown on long press. */
    val alternates: List<String> = emptyList(),
) {
    companion object {
        const val CHAR = 0
        const val BACKSPACE = 1
        const val SHIFT = 2
        const val ENTER = 3
        const val SPACE = 4
        const val LANGUAGE = 5
        const val SYMBOLS = 6
        const val SYMBOLS_MORE = 7
        const val LETTERS = 8
        const val PASTE = 9
    }
}

enum class KeyboardMode { ARABIC, ENGLISH, SYMBOLS, SYMBOLS_MORE }

/** The five rows of every page: numbers, three rows of characters, and the bottom row. */
object KeyboardLayouts {

    private val HARAKAT = listOf("\u064E", "\u064B", "\u064F", "\u064C", "\u0650", "\u064D", "\u0652", "\u0651")

    private val ARABIC_ALTERNATES = mapOf(
        "ا" to listOf("أ", "إ", "آ", "ٱ"),
        "ي" to listOf("ئ", "ى"),
        "ى" to listOf("ئ", "ي"),
        "و" to listOf("ؤ"),
        "ه" to listOf("ة", "هـ"),
        "ل" to listOf("لا", "لأ", "لإ", "لآ"),
        "ء" to listOf("ئ", "ؤ", "أ", "إ"),
        "ك" to listOf("گ"),
        "ب" to listOf("پ"),
        "ج" to listOf("چ"),
        "ف" to listOf("ڤ"),
        "ز" to listOf("ژ"),
    )

    private fun chars(row: String, alternates: Map<String, List<String>> = emptyMap()): List<Key> =
        row.split(' ').map { Key(it, alternates = alternates[it] ?: emptyList()) }

    private val backspace = Key("", Key.BACKSPACE, weight = 1.5f, special = true)

    fun rows(mode: KeyboardMode, shifted: Boolean, pasteLabel: String, spaceLabel: String): List<List<Key>> = when (mode) {
        KeyboardMode.ARABIC -> listOf(
            chars("١ ٢ ٣ ٤ ٥ ٦ ٧ ٨ ٩ ٠"),
            chars("ض ص ث ق ف غ ع ه خ ح ج", ARABIC_ALTERNATES),
            chars("ش س ي ب ل ا ت ن م ك ط", ARABIC_ALTERNATES),
            chars("ذ ء ؤ ر ى ة و ز ظ د", ARABIC_ALTERNATES) + backspace,
            bottom("؟١٢٣", Key.SYMBOLS, "EN", "،", HARAKAT + listOf("؛", "ـ"), pasteLabel, spaceLabel),
        )

        KeyboardMode.ENGLISH -> {
            fun letters(row: String) = row.split(' ').map { Key(if (shifted) it.uppercase() else it) }
            listOf(
                chars("1 2 3 4 5 6 7 8 9 0"),
                letters("q w e r t y u i o p"),
                letters("a s d f g h j k l"),
                listOf(Key("", Key.SHIFT, weight = 1.5f, special = true)) + letters("z x c v b n m") + backspace,
                bottom("?123", Key.SYMBOLS, "ع", ",", listOf(";", ":", "'", "\""), pasteLabel, spaceLabel),
            )
        }

        KeyboardMode.SYMBOLS -> listOf(
            chars("1 2 3 4 5 6 7 8 9 0"),
            chars("@ # $ % & - + ( ) /"),
            chars("* \" ' : ; ! ? ؟ ؛ ـ"),
            listOf(Key("=\\<", Key.SYMBOLS_MORE, weight = 1.5f, special = true)) + chars("« » ﴿ ﴾ ، … _") + backspace,
            bottom("أ ب", Key.LETTERS, "EN", "،", emptyList(), pasteLabel, spaceLabel),
        )

        KeyboardMode.SYMBOLS_MORE -> listOf(
            chars("٠ ١ ٢ ٣ ٤ ٥ ٦ ٧ ٨ ٩"),
            chars("~ ` | • √ π ÷ × = ^"),
            chars("£ € ¥ ° { } [ ] < >"),
            listOf(Key("؟١٢٣", Key.SYMBOLS, weight = 1.5f, special = true)) + chars("ﷺ ﷻ ۝ ۞ \\ © ®") + backspace,
            bottom("أ ب", Key.LETTERS, "EN", "،", emptyList(), pasteLabel, spaceLabel),
        )
    }

    private fun bottom(
        switchLabel: String,
        switchCode: Int,
        languageLabel: String,
        comma: String,
        commaAlternates: List<String>,
        pasteLabel: String,
        spaceLabel: String,
    ): List<Key> = listOf(
        Key(switchLabel, switchCode, weight = 1.5f, special = true),
        Key(languageLabel, Key.LANGUAGE, weight = 1.1f, special = true),
        Key(comma, alternates = commaAlternates),
        Key(spaceLabel, Key.SPACE, text = " ", weight = 3.6f),
        Key(".", alternates = listOf("؟", "!", ":", "?")),
        Key(pasteLabel, Key.PASTE, weight = 1.3f, special = true),
        Key("", Key.ENTER, weight = 1.5f, special = true),
    )
}
