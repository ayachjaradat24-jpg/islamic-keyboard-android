package com.ayash.islamickeyboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.InputConnection
import android.widget.LinearLayout
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.io.FileOutputStream
import java.time.Duration

/**
 * Runs the real keyboard service with its real layouts and data files, presses its keys and reads what reaches the
 * app's text field. Pictures of each state are written to app/build/keyboard-screenshots/.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeyboardTest {

    private lateinit var controller: ServiceController<IslamicKeyboardService>
    private lateinit var service: IslamicKeyboardService
    private lateinit var view: LinearLayout
    private val committed = ArrayList<String>()
    private val keyCodes = ArrayList<Int>()

    @Before
    fun setUp() {
        controller = Robolectric.buildService(IslamicKeyboardService::class.java).create()
        service = controller.get()
        val connection: InputConnection = object : BaseInputConnection(View(RuntimeEnvironment.getApplication()), false) {
            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
                committed.add(text.toString())
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN) keyCodes.add(event.keyCode)
                return true
            }

            override fun getSelectedText(flags: Int): CharSequence? = null
        }
        ReflectionHelpers.setField(service, "mInputConnection", connection)
        view = service.onCreateInputView() as LinearLayout
    }

    @After
    fun tearDown() {
        controller.destroy()
    }

    // ───────────────────────── Helpers ─────────────────────────

    private val rowIds = listOf(R.id.row_numbers, R.id.row_1, R.id.row_2, R.id.row_3, R.id.row_bottom)

    private fun row(index: Int): LinearLayout = view.findViewById(rowIds[index])

    private fun labels(index: Int): List<String> =
        (0 until row(index).childCount).map { (row(index).getChildAt(it) as? TextView)?.text?.toString() ?: "" }

    private fun key(label: String): View {
        for (id in rowIds) {
            val r = view.findViewById<LinearLayout>(id)
            for (i in 0 until r.childCount) {
                val child = r.getChildAt(i)
                if (child is TextView && child.text.toString() == label) return child
                if (child.contentDescription?.toString() == label) return child
            }
        }
        throw AssertionError("no key \"$label\" on this page: ${rowIds.indices.map { labels(it) }}")
    }

    private fun tap(label: String) {
        assertTrue("key $label did not take the tap", key(label).performClick())
    }

    private fun typeArabic(text: String) {
        for (ch in text) tap(if (ch == ' ') "العربية" else ch.toString())
    }

    private fun message(): TextView = view.findViewById(R.id.results_message)

    private fun chips(): List<LinearLayout> {
        val container = view.findViewById<LinearLayout>(R.id.results_container)
        return (0 until container.childCount).map { container.getChildAt(it) as LinearLayout }
    }

    private fun chipTexts(chip: LinearLayout): List<String> =
        (0 until chip.childCount).map { (chip.getChildAt(it) as TextView).text.toString() }

    /** Lets the debounce timer, the search thread and its answer on the main thread all run. */
    private fun waitForSearch() {
        val searching = service.getString(R.string.searching)
        val looper = shadowOf(Looper.getMainLooper())
        looper.idleFor(Duration.ofMillis(400))
        val deadline = System.currentTimeMillis() + 60_000
        while (System.currentTimeMillis() < deadline) {
            looper.idle()
            val stillSearching = message().visibility == View.VISIBLE && message().text.toString() == searching
            if (!stillSearching) return
            Thread.sleep(20)
        }
        throw AssertionError("the search never finished")
    }

    private fun snapshot(name: String) {
        val width = 1080
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        view.layout(0, 0, width, view.measuredHeight)
        val bitmap = Bitmap.createBitmap(width, view.measuredHeight, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val dir = File("build/keyboard-screenshots")
        dir.mkdirs()
        FileOutputStream(File(dir, "$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // ───────────────────────── Typing ─────────────────────────

    @Test
    fun arabicPageHasFiveRowsWithArabicDigitsOnTop() {
        assertEquals(listOf("١", "٢", "٣", "٤", "٥", "٦", "٧", "٨", "٩", "٠"), labels(0))
        assertEquals(11, row(1).childCount)
        assertEquals(11, row(2).childCount)
        assertEquals(11, row(3).childCount)
        assertEquals(7, row(4).childCount)
        assertEquals(View.GONE, view.findViewById<View>(R.id.search_bar).visibility)
        snapshot("1-arabic")
    }

    @Test
    fun keysTypeIntoTheApp() {
        typeArabic("بسم الله")
        tap("٥")
        assertEquals("بسم الله٥", committed.joinToString(""))
    }

    @Test
    fun languageKeySwitchesToEnglishAndShiftCapitalisesOneLetter() {
        tap("EN")
        assertEquals(listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"), labels(1))
        assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"), labels(0))
        tap("Shift")
        tap("H")
        tap("i")
        assertEquals("Hi", committed.joinToString(""))
        snapshot("2-english")
        tap("ع")
        assertEquals("ض", labels(1)[0])
    }

    @Test
    fun symbolsPagesAndBackToLetters() {
        tap("؟١٢٣")
        tap("@")
        tap("﴿")
        snapshot("3-symbols")
        tap("=\\<")
        tap("ﷺ")
        tap("أ ب")
        tap("ض")
        assertEquals("@﴿ﷺض", committed.joinToString(""))
    }

    @Test
    fun pasteInsertsTheClipboard() {
        val clipboard = service.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("t", "سبحان الله"))
        tap("لصق")
        assertEquals(listOf("سبحان الله"), committed)
    }

    @Test
    fun backspaceAndEnterSendKeyEvents() {
        val backspace = key("حذف")
        backspace.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 1f, 1f, 0))
        backspace.dispatchTouchEvent(MotionEvent.obtain(0, 10, MotionEvent.ACTION_UP, 1f, 1f, 0))
        tap("إدخال")
        assertEquals(listOf(KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_ENTER), keyCodes)
    }

    // ───────────────────────── Tools ─────────────────────────

    @Test
    fun ayahSearchWithoutTashkeelInsertsTheVowelledAyahWithItsSource() {
        view.findViewById<View>(R.id.btn_ayah).performClick()
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.search_bar).visibility)
        typeArabic("الحمد لله رب العالمين")
        assertTrue("typing with a tool open must not reach the app", committed.isEmpty())
        assertEquals("الحمد لله رب العالمين▏", view.findViewById<TextView>(R.id.search_text).text.toString())
        waitForSearch()
        val first = chips().first()
        println("AYAH chips=${chips().size} first=${chipTexts(first)}")
        snapshot("4-ayah")
        first.performClick()
        val inserted = committed.single()
        println("AYAH inserted=$inserted")
        assertTrue(ArabicText.normalize(inserted).contains(ArabicText.normalize("الحمد لله رب العالمين")))
        assertNotEquals("the ayah must keep its tashkeel", ArabicText.stripTashkeel(inserted), inserted)
        assertTrue(inserted.contains("الفاتحة"))
        assertEquals(View.GONE, view.findViewById<View>(R.id.search_bar).visibility)
    }

    @Test
    fun hadithSearchShowsTheGradeAndInsertsIt() {
        view.findViewById<View>(R.id.btn_hadith).performClick()
        typeArabic("انما الاعمال بالنيات")
        waitForSearch()
        val first = chips().first()
        println("HADITH chips=${chips().size} first=${chipTexts(first)}")
        snapshot("5-hadith")
        assertTrue(chipTexts(first)[1].contains("صحيح"))
        assertTrue("the chip must show the words searched for, not only the chain of narrators",
            ArabicText.normalize(chipTexts(first)[0].take(60)).contains(ArabicText.normalize("انما الاعمال")))
        first.performClick()
        val inserted = committed.single()
        assertTrue(ArabicText.normalize(inserted).contains(ArabicText.normalize("انما الاعمال بالنيات")))
        assertTrue(inserted.contains("الدرجة: صحيح"))
    }

    @Test
    fun fatwaSearchInsertsTitleAndLink() {
        view.findViewById<View>(R.id.btn_fatwa).performClick()
        typeArabic("زكاة الفطر")
        waitForSearch()
        val first = chips().first()
        println("FATWA chips=${chips().size} first=${chipTexts(first)}")
        snapshot("6-fatwa")
        first.performClick()
        val inserted = committed.single()
        println("FATWA inserted=$inserted")
        assertTrue(inserted.contains("https://www.islamweb.net/ar/fatwa/"))
    }

    @Test
    fun azkarOpensAChapterThenInsertsAZikr() {
        view.findViewById<View>(R.id.btn_azkar).performClick()
        waitForSearch()
        val chapters = chips()
        println("AZKAR chapters=${chapters.size} first=${chipTexts(chapters.first())}")
        assertTrue(chapters.size > 20)
        snapshot("7-azkar")
        chapters.first().performClick()
        waitForSearch()
        assertTrue("opening a chapter must not insert anything", committed.isEmpty())
        chips().first().performClick()
        println("AZKAR inserted=${committed.single()}")
        assertTrue(committed.single().contains("حصن المسلم"))
    }

    @Test
    fun aSearchWithNoMatchSaysSoAndShowsNoChips() {
        for (which in listOf(R.id.btn_ayah, R.id.btn_hadith, R.id.btn_fatwa, R.id.btn_azkar)) {
            view.findViewById<View>(which).performClick()
            typeArabic("ظظظغغغضضض")
            waitForSearch()
            assertEquals("لا توجد نتائج", message().text.toString())
            assertEquals(View.VISIBLE, message().visibility)
            assertTrue(chips().isEmpty())
            view.findViewById<View>(R.id.btn_close).performClick()
        }
        snapshot("8-closed")
    }

    @Test
    fun flatStyleAndBackgroundFromSettingsAreApplied() {
        Prefs.of(service).edit().putString(Prefs.KEY_STYLE, Prefs.STYLE_FLAT).putInt(Prefs.BACKGROUND_PRESET, 2).commit()
        service.onStartInputView(null, false)
        assertEquals("ض", labels(1)[0])
        snapshot("9-flat-green")
    }
}
