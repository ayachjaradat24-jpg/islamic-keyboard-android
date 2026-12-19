package com.ayash.islamickeyboard

import android.content.Context
import android.util.JsonReader
import java.io.InputStreamReader

/** One chip in the results strip. `insert` is what goes into the text field; null for an azkar chapter. */
class ResultItem(
    val title: String,
    val subtitle: String,
    val insert: String?,
    val azkarChapter: Int = -1,
)

/**
 * Reads the bundled data files in assets/ and searches them. Each file is read once, on first use, and kept in
 * memory. Every function here does file or CPU work: call it off the main thread.
 *
 *   quran.json   the whole Quran with full tashkeel (Tanzil)
 *   hadith.json  hadith collections with each hadith's grade
 *   fatwa.json   fatwa titles, question summaries and links (Islamweb)
 *   azkar.json   Hisn al-Muslim
 */
object ContentRepository {

    private class Ayah(val surah: String, val surahNumber: Int, val number: Int, val text: String, val norm: String)
    private class Hadith(val book: String, val number: Int, val grade: String, val text: String)
    private class Fatwa(val id: Int, val title: String, val question: String, val url: String, val norm: String)
    private class Zikr(val text: String, val count: Int, val norm: String)
    private class Chapter(val title: String, val norm: String, val items: List<Zikr>)

    private var ayahs: List<Ayah>? = null
    private var surahNames: List<String> = emptyList()
    private var hadiths: List<Hadith>? = null
    private var fatwas: List<Fatwa>? = null
    private var chapters: List<Chapter>? = null

    private const val LIMIT = 30

    // ───────────────────────── Quran ─────────────────────────

    @Synchronized
    private fun quran(context: Context): List<Ayah> {
        ayahs?.let { return it }
        val list = ArrayList<Ayah>(6236)
        val names = ArrayList<String>(114)
        open(context, "quran.json").use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                if (reader.nextName() != "surahs") { reader.skipValue(); continue }
                reader.beginArray()
                while (reader.hasNext()) {
                    var number = 0
                    var name = ""
                    val texts = ArrayList<String>()
                    reader.beginObject()
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "number" -> number = reader.nextInt()
                            "name" -> name = reader.nextString()
                            "ayahs" -> {
                                reader.beginArray()
                                while (reader.hasNext()) texts.add(reader.nextString())
                                reader.endArray()
                            }
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()
                    names.add(ArabicText.normalize(name).removePrefix("ال"))
                    texts.forEachIndexed { i, text -> list.add(Ayah(name, number, i + 1, text, ArabicText.normalize(text))) }
                }
                reader.endArray()
            }
            reader.endObject()
        }
        surahNames = names
        ayahs = list
        return list
    }

    /**
     * Ayahs holding the words typed, with or without tashkeel. An ayah holding the exact phrase comes before one that
     * only holds every word. "البقرة 255" or "2:255" goes straight to that ayah.
     */
    fun searchQuran(context: Context, query: String, attachSource: Boolean, surahWord: String): List<ResultItem> {
        val all = quran(context)
        val q = ArabicText.normalize(query)
        if (q.length < 2) return emptyList()

        reference(q)?.let { (surah, ayah) ->
            val hit = all.firstOrNull { it.surahNumber == surah && it.number == ayah }
            return if (hit == null) emptyList() else listOf(ayahItem(hit, attachSource, surahWord))
        }

        val words = q.split(' ')
        val exact = ArrayList<ResultItem>()
        val loose = ArrayList<ResultItem>()
        for (ayah in all) {
            if (ayah.norm.contains(q)) {
                exact.add(ayahItem(ayah, attachSource, surahWord))
                if (exact.size >= LIMIT) break
            } else if (words.size > 1 && loose.size < LIMIT && words.all { ayah.norm.contains(it) }) {
                loose.add(ayahItem(ayah, attachSource, surahWord))
            }
        }
        return (exact + loose).take(LIMIT)
    }

    private fun reference(q: String): Pair<Int, Int>? {
        Regex("^(\\d{1,3}) (\\d{1,3})$").find(q)?.let { return it.groupValues[1].toInt() to it.groupValues[2].toInt() }
        val named = Regex("^(?:سوره )?(.+?) (\\d{1,3})$").find(q) ?: return null
        val index = surahNames.indexOf(named.groupValues[1].removePrefix("ال"))
        return if (index < 0) null else (index + 1) to named.groupValues[2].toInt()
    }

    private fun ayahItem(ayah: Ayah, attachSource: Boolean, surahWord: String): ResultItem {
        val source = "$surahWord ${ayah.surah}: ${ArabicText.arabicDigits(ayah.number)}"
        val insert = if (attachSource) "﴿${ayah.text}﴾ [${ayah.surah}: ${ayah.number}]" else "﴿${ayah.text}﴾"
        return ResultItem(ayah.text, source, insert)
    }

    // ───────────────────────── Hadith ─────────────────────────

    @Synchronized
    private fun hadith(context: Context): List<Hadith> {
        hadiths?.let { return it }
        val books = HashMap<String, String>()
        val list = ArrayList<Hadith>(13000)
        open(context, "hadith.json").use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "books" -> {
                        reader.beginArray()
                        while (reader.hasNext()) {
                            var id = ""
                            var name = ""
                            reader.beginObject()
                            while (reader.hasNext()) {
                                when (reader.nextName()) {
                                    "id" -> id = reader.nextString()
                                    "name" -> name = reader.nextString()
                                    else -> reader.skipValue()
                                }
                            }
                            reader.endObject()
                            books[id] = name
                        }
                        reader.endArray()
                    }
                    "hadiths" -> {
                        reader.beginArray()
                        while (reader.hasNext()) {
                            var book = ""
                            var number = 0
                            var grade = ""
                            var text = ""
                            reader.beginObject()
                            while (reader.hasNext()) {
                                when (reader.nextName()) {
                                    "b" -> book = reader.nextString()
                                    "n" -> number = reader.nextInt()
                                    "g" -> grade = reader.nextString()
                                    "t" -> text = reader.nextString()
                                    else -> reader.skipValue()
                                }
                            }
                            reader.endObject()
                            list.add(Hadith(books[book] ?: book, number, grade, text))
                        }
                        reader.endArray()
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
        }
        hadiths = list
        return list
    }

    /**
     * What a hadith's chip shows: the text from a little before the first word typed, because a hadith opens with
     * its chain of narrators and the words searched for would otherwise be cut off the chip.
     */
    private fun snippet(text: String, firstWord: String): String {
        val tokens = text.split(' ')
        val at = tokens.indexOfFirst { ArabicText.normalize(it).contains(firstWord) }
        if (at <= 3) return text
        return "… " + tokens.subList(at - 2, tokens.size).joinToString(" ")
    }

    /** Hadiths holding the words typed, each with its book, number and grade. */
    fun searchHadith(
        context: Context,
        query: String,
        attachSource: Boolean,
        gradeLabel: String,
        gradeInText: String,
    ): List<ResultItem> {
        val all = hadith(context)
        val q = ArabicText.normalize(query)
        if (q.length < 3) return emptyList()
        val words = q.split(' ')
        val exact = ArrayList<ResultItem>()
        val loose = ArrayList<ResultItem>()
        for (h in all) {
            // Normalised on the fly: keeping a second copy of every hadith would double the memory the keyboard holds.
            val norm = ArabicText.normalize(h.text)
            val isExact = norm.contains(q)
            if (!isExact && (words.size < 2 || loose.size >= LIMIT || !words.all { norm.contains(it) })) continue
            val reference = "${h.book} ${h.number}"
            val grade = h.grade.ifEmpty { gradeInText }
            val insert = if (attachSource) {
                if (h.grade.isEmpty()) "${h.text}\n($reference)" else "${h.text}\n($reference — $gradeLabel: ${h.grade})"
            } else {
                h.text
            }
            val item = ResultItem(snippet(h.text, words[0]), "$grade · $reference", insert)
            if (isExact) {
                exact.add(item)
                if (exact.size >= LIMIT) break
            } else {
                loose.add(item)
            }
        }
        return (exact + loose).take(LIMIT)
    }

    // ───────────────────────── Fatwa ─────────────────────────

    @Synchronized
    private fun fatwa(context: Context): List<Fatwa> {
        fatwas?.let { return it }
        val list = ArrayList<Fatwa>(1200)
        open(context, "fatwa.json").use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                if (reader.nextName() != "fatwas") { reader.skipValue(); continue }
                reader.beginArray()
                while (reader.hasNext()) {
                    var id = 0
                    var title = ""
                    var question = ""
                    var category = ""
                    var url = ""
                    reader.beginObject()
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "id" -> id = reader.nextInt()
                            "title" -> title = reader.nextString()
                            "question" -> question = reader.nextString()
                            "category" -> category = reader.nextString()
                            "url" -> url = reader.nextString()
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()
                    list.add(Fatwa(id, title, question, url, ArabicText.normalize("$title $category $question")))
                }
                reader.endArray()
            }
            reader.endObject()
        }
        fatwas = list
        return list
    }

    /** Fatwas whose title, category or question holds the words typed; a match in the title comes first. */
    fun searchFatwa(
        context: Context,
        query: String,
        attachSource: Boolean,
        siteName: String,
        numberLabel: String,
    ): List<ResultItem> {
        val all = fatwa(context)
        val q = ArabicText.normalize(query)
        if (q.length < 2) return emptyList()
        val words = q.split(' ')
        val inTitle = ArrayList<ResultItem>()
        val elsewhere = ArrayList<ResultItem>()
        for (f in all) {
            if (!words.all { f.norm.contains(it) }) continue
            val source = "$siteName · $numberLabel ${f.id}"
            val insert = if (attachSource) "${f.title}\n${f.url}\n($siteName، $numberLabel ${f.id})" else "${f.title}\n${f.url}"
            val item = ResultItem(f.title, source, insert)
            if (ArabicText.normalize(f.title).contains(q)) inTitle.add(item) else elsewhere.add(item)
        }
        return (inTitle + elsewhere).take(LIMIT)
    }

    // ───────────────────────── Azkar ─────────────────────────

    @Synchronized
    private fun azkar(context: Context): List<Chapter> {
        chapters?.let { return it }
        val list = ArrayList<Chapter>(140)
        open(context, "azkar.json").use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                if (reader.nextName() != "chapters") { reader.skipValue(); continue }
                reader.beginArray()
                while (reader.hasNext()) {
                    var title = ""
                    val items = ArrayList<Zikr>()
                    reader.beginObject()
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "title" -> title = reader.nextString()
                            "items" -> {
                                reader.beginArray()
                                while (reader.hasNext()) {
                                    var text = ""
                                    var count = 1
                                    reader.beginObject()
                                    while (reader.hasNext()) {
                                        when (reader.nextName()) {
                                            "text" -> text = reader.nextString()
                                            "count" -> count = reader.nextInt()
                                            else -> reader.skipValue()
                                        }
                                    }
                                    reader.endObject()
                                    items.add(Zikr(text, count, ArabicText.normalize(text)))
                                }
                                reader.endArray()
                            }
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()
                    list.add(Chapter(title, ArabicText.normalize(title), items))
                }
                reader.endArray()
            }
            reader.endObject()
        }
        chapters = list
        return list
    }

    /**
     * No query and no chapter: the chapters. A chapter: its azkar. A query: the chapters whose title holds the words,
     * then the azkar that hold them.
     */
    fun searchAzkar(
        context: Context,
        query: String,
        chapter: Int,
        attachSource: Boolean,
        sourceName: String,
        timesWord: String,
    ): List<ResultItem> {
        val all = azkar(context)
        val q = ArabicText.normalize(query)

        fun zikrItem(zikr: Zikr, chapterTitle: String): ResultItem {
            val count = if (zikr.count > 1) " · ${ArabicText.arabicDigits(zikr.count)} $timesWord" else ""
            val insert = if (attachSource) "${zikr.text}\n($sourceName — $chapterTitle)" else zikr.text
            return ResultItem(zikr.text, chapterTitle + count, insert)
        }

        if (q.length < 2) {
            if (chapter in all.indices) return all[chapter].items.map { zikrItem(it, all[chapter].title) }
            return all.mapIndexed { i, c -> ResultItem(c.title, "", null, i) }
        }

        val words = q.split(' ')
        val out = ArrayList<ResultItem>()
        all.forEachIndexed { i, c -> if (words.all { c.norm.contains(it) }) out.add(ResultItem(c.title, "", null, i)) }
        for (c in all) {
            for (zikr in c.items) {
                if (out.size >= LIMIT * 2) return out
                if (words.all { zikr.norm.contains(it) }) out.add(zikrItem(zikr, c.title))
            }
        }
        return out
    }

    /** Frees the largest file when the system is short of memory; it is read again on the next hadith search. */
    @Synchronized
    fun trimMemory() {
        hadiths = null
    }

    private fun open(context: Context, file: String): JsonReader =
        JsonReader(InputStreamReader(context.assets.open(file), Charsets.UTF_8))
}
