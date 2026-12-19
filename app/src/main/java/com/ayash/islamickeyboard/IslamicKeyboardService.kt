package com.ayash.islamickeyboard

import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The keyboard itself. Five rows of keys under a toolbar of four tools (أذكار، آية، حديث، فتوى).
 *
 * While a tool is open, the keys type into the tool's search bar instead of the app, and the results appear as chips;
 * tapping a chip inserts its text into the app's field with `currentInputConnection.commitText()`.
 */
class IslamicKeyboardService : InputMethodService() {

    private enum class Tool { NONE, AZKAR, AYAH, HADITH, FATWA }

    private lateinit var prefs: SharedPreferences
    private val main = Handler(Looper.getMainLooper())
    private var worker: ExecutorService = Executors.newSingleThreadExecutor()

    // Views of the current input view; null until onCreateInputView has run.
    private var root: LinearLayout? = null
    private var rows: List<LinearLayout> = emptyList()
    private var toolButtons: Map<Tool, TextView> = emptyMap()
    private var searchBar: View? = null
    private var searchText: TextView? = null
    private var resultsArea: View? = null
    private var resultsScroll: HorizontalScrollView? = null
    private var resultsContainer: LinearLayout? = null
    private var resultsMessage: TextView? = null

    private var mode = KeyboardMode.ARABIC
    private var letters = KeyboardMode.ARABIC
    private var shifted = false
    private var capsLock = false
    private var lastShiftTap = 0L

    private var tool = Tool.NONE
    private val query = StringBuilder()
    private var azkarChapter = -1
    private var searchGeneration = 0

    private var popup: PopupWindow? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs.of(this)
    }

    override fun onCreateInputView(): View {
        val view = layoutInflater.inflate(R.layout.keyboard_view, null) as LinearLayout
        root = view
        rows = listOf(R.id.row_numbers, R.id.row_1, R.id.row_2, R.id.row_3, R.id.row_bottom).map { view.findViewById(it) }
        toolButtons = mapOf(
            Tool.AZKAR to view.findViewById(R.id.btn_azkar),
            Tool.AYAH to view.findViewById(R.id.btn_ayah),
            Tool.HADITH to view.findViewById(R.id.btn_hadith),
            Tool.FATWA to view.findViewById(R.id.btn_fatwa),
        )
        searchBar = view.findViewById(R.id.search_bar)
        searchText = view.findViewById(R.id.search_text)
        resultsArea = view.findViewById(R.id.results_area)
        resultsScroll = view.findViewById(R.id.results_scroll)
        resultsContainer = view.findViewById(R.id.results_container)
        resultsMessage = view.findViewById(R.id.results_message)

        toolButtons.forEach { (which, button) ->
            button.setOnClickListener {
                tick(it)
                if (tool == which) closeTool() else openTool(which)
            }
        }
        view.findViewById<View>(R.id.btn_close).setOnClickListener {
            tick(it)
            // Inside an azkar chapter, close goes back to the chapters first.
            if (tool == Tool.AZKAR && azkarChapter >= 0 && query.isEmpty()) {
                azkarChapter = -1
                search()
            } else {
                closeTool()
            }
        }

        applyBackground()
        renderKeys()
        renderTool()
        return view
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (!restarting) {
            closeTool()
            shifted = false
            capsLock = false
            if (mode != KeyboardMode.ARABIC && mode != KeyboardMode.ENGLISH) mode = letters
        }
        // The setup screen may have changed the style or the background since the keyboard was last shown.
        applyBackground()
        renderKeys()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        dismissPopup()
        super.onFinishInputView(finishingInput)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) ContentRepository.trimMemory()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        worker.shutdownNow()
        dismissPopup()
        super.onDestroy()
    }

    // ───────────────────────── Look ─────────────────────────

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun applyBackground() {
        root?.background = keyboardBackground()
    }

    private fun keyboardBackground(): Drawable {
        if (prefs.getBoolean(Prefs.BACKGROUND_IS_IMAGE, false)) {
            val file = File(filesDir, Prefs.BACKGROUND_IMAGE_FILE)
            val bitmap = if (file.exists()) BitmapFactory.decodeFile(file.path) else null
            if (bitmap != null) {
                val picture = BitmapDrawable(resources, bitmap)
                // A dark veil keeps the white key labels readable over any photo.
                return LayerDrawable(arrayOf(picture, ColorDrawable(0x8C000000.toInt())))
            }
        }
        val index = prefs.getInt(Prefs.BACKGROUND_PRESET, 0).coerceIn(0, Prefs.BACKGROUNDS.size - 1)
        val (_, start, end) = Prefs.BACKGROUNDS[index]
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(start, end))
    }

    private fun keyBackground(special: Boolean): Int {
        val flat = prefs.getString(Prefs.KEY_STYLE, Prefs.STYLE_ROUNDED) == Prefs.STYLE_FLAT
        return when {
            flat && special -> R.drawable.key_bg_flat_special
            flat -> R.drawable.key_bg_flat
            special -> R.drawable.key_bg_special
            else -> R.drawable.key_bg
        }
    }

    // ───────────────────────── Keys ─────────────────────────

    private fun renderKeys() {
        if (rows.isEmpty()) return
        dismissPopup()
        val space = getString(if (letters == KeyboardMode.ARABIC) R.string.key_space_ar else R.string.key_space_en)
        val layout = KeyboardLayouts.rows(mode, shifted, getString(R.string.key_paste), space)
        rows.forEachIndexed { index, row ->
            row.removeAllViews()
            layout[index].forEach { key -> row.addView(keyView(key, index == 0)) }
        }
    }

    private fun keyView(key: Key, numberRow: Boolean): View {
        val icon = when (key.code) {
            Key.BACKSPACE -> R.drawable.ic_backspace
            Key.ENTER -> R.drawable.ic_enter
            Key.SHIFT -> R.drawable.ic_shift
            else -> 0
        }
        val view: View
        if (icon != 0) {
            val image = ImageView(this)
            image.setImageResource(icon)
            image.scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = dp(12f)
            image.setPadding(pad, pad, pad, pad)
            if (key.code == Key.SHIFT && (shifted || capsLock)) image.setColorFilter(getColor(R.color.accent))
            image.contentDescription = when (key.code) {
                Key.BACKSPACE -> "حذف"
                Key.ENTER -> "إدخال"
                else -> "Shift"
            }
            view = image
        } else {
            val text = TextView(this)
            text.text = key.label
            text.gravity = Gravity.CENTER
            text.setTextColor(getColor(if (key.code == Key.SPACE) R.color.key_text_dim else R.color.key_text))
            text.textSize = when {
                key.code == Key.SPACE -> 13f
                key.special -> 14f
                numberRow -> 18f
                else -> 21f
            }
            text.maxLines = 1
            text.includeFontPadding = false
            view = text
        }
        view.setBackgroundResource(keyBackground(key.special))
        val params = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, key.weight)
        val gap = dp(2.5f)
        params.setMargins(gap, gap, gap, gap)
        view.layoutParams = params
        view.isClickable = true

        if (key.code == Key.BACKSPACE) {
            view.setOnTouchListener(BackspaceTouch())
        } else {
            view.setOnClickListener {
                tick(it)
                onKey(key)
            }
            if (key.alternates.isNotEmpty()) {
                view.setOnLongClickListener {
                    showAlternates(it, key.alternates)
                    true
                }
            }
        }
        return view
    }

    private fun tick(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    private fun onKey(key: Key) {
        when (key.code) {
            Key.CHAR, Key.SPACE -> {
                type(key.text)
                if (mode == KeyboardMode.ENGLISH && shifted && !capsLock) {
                    shifted = false
                    renderKeys()
                }
            }
            Key.SHIFT -> {
                val now = System.currentTimeMillis()
                if (capsLock) {
                    capsLock = false
                    shifted = false
                } else if (shifted && now - lastShiftTap < 400) {
                    capsLock = true
                } else {
                    shifted = !shifted
                }
                lastShiftTap = now
                renderKeys()
            }
            Key.ENTER -> enter()
            Key.LANGUAGE -> {
                letters = if (letters == KeyboardMode.ARABIC) KeyboardMode.ENGLISH else KeyboardMode.ARABIC
                mode = letters
                shifted = false
                capsLock = false
                renderKeys()
            }
            Key.SYMBOLS -> {
                mode = KeyboardMode.SYMBOLS
                renderKeys()
            }
            Key.SYMBOLS_MORE -> {
                mode = KeyboardMode.SYMBOLS_MORE
                renderKeys()
            }
            Key.LETTERS -> {
                mode = letters
                renderKeys()
            }
            Key.PASTE -> paste()
        }
    }

    /** Sends text to the tool's search bar while a tool is open, otherwise into the app's field. */
    private fun type(text: String) {
        if (tool != Tool.NONE) {
            query.append(text)
            renderQuery()
            scheduleSearch()
        } else {
            currentInputConnection?.commitText(text, 1)
        }
    }

    private fun backspace() {
        if (tool != Tool.NONE) {
            if (query.isNotEmpty()) {
                val end = query.length
                val start = if (end >= 2 && Character.isSurrogatePair(query[end - 2], query[end - 1])) end - 2 else end - 1
                query.delete(start, end)
                renderQuery()
                scheduleSearch()
            }
            return
        }
        val connection = currentInputConnection ?: return
        if (!TextUtils.isEmpty(connection.getSelectedText(0))) {
            connection.commitText("", 1)
        } else {
            // A real key event lets the app delete a whole emoji or grapheme, not half of one.
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        }
    }

    private fun enter() {
        if (tool != Tool.NONE) {
            search()
            return
        }
        val connection = currentInputConnection ?: return
        val options = currentInputEditorInfo?.imeOptions ?: 0
        val action = options and EditorInfo.IME_MASK_ACTION
        val wantsNewLine = options and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
        if (!wantsNewLine && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            connection.performEditorAction(action)
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        }
    }

    private fun paste() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = clipboard.primaryClip
        val text = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(this)?.toString() else null
        if (text.isNullOrEmpty()) {
            Toast.makeText(this, R.string.nothing_to_paste, Toast.LENGTH_SHORT).show()
            return
        }
        type(if (tool != Tool.NONE) text.replace('\n', ' ') else text)
    }

    /** Deletes once on touch, then keeps deleting while the key is held. */
    private inner class BackspaceTouch : View.OnTouchListener {
        private val repeat = object : Runnable {
            override fun run() {
                backspace()
                main.postDelayed(this, 55)
            }
        }

        override fun onTouch(view: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.isPressed = true
                    tick(view)
                    backspace()
                    main.postDelayed(repeat, 380)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    main.removeCallbacks(repeat)
                }
            }
            return true
        }
    }

    // ───────────────────────── Long-press alternates ─────────────────────────

    private fun showAlternates(anchor: View, alternates: List<String>) {
        dismissPopup()
        val strip = LinearLayout(this)
        strip.orientation = LinearLayout.HORIZONTAL
        strip.layoutDirection = View.LAYOUT_DIRECTION_LTR
        strip.setBackgroundResource(R.drawable.search_bg)
        val pad = dp(4f)
        strip.setPadding(pad, pad, pad, pad)
        val size = dp(44f)
        for (alternate in alternates) {
            val option = TextView(this)
            // A lone harakah has nothing to sit on, so it is drawn on a tatweel and typed without it.
            val isMark = alternate.length == 1 && alternate[0] in '\u064B'..'\u0652'
            option.text = if (isMark) "ـ$alternate" else alternate
            option.gravity = Gravity.CENTER
            option.textSize = 22f
            option.setTextColor(getColor(R.color.key_text))
            option.setBackgroundResource(R.drawable.key_bg_special)
            option.setOnClickListener {
                tick(it)
                type(alternate)
                dismissPopup()
            }
            val params = LinearLayout.LayoutParams(size, size)
            params.setMargins(dp(2f), 0, dp(2f), 0)
            strip.addView(option, params)
        }
        val width = alternates.size * (size + dp(4f)) + pad * 2
        val height = size + pad * 2
        val window = PopupWindow(strip, width, height)
        window.isOutsideTouchable = true
        window.isClippingEnabled = false
        window.setBackgroundDrawable(ColorDrawable(0))
        val location = IntArray(2)
        anchor.getLocationInWindow(location)
        val screenWidth = resources.displayMetrics.widthPixels
        val x = (location[0] + anchor.width / 2 - width / 2).coerceIn(dp(4f), maxOf(dp(4f), screenWidth - width - dp(4f)))
        val y = location[1] - height - dp(4f)
        try {
            window.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y)
            popup = window
        } catch (e: RuntimeException) {
            // The key's window is gone (the keyboard was hidden mid-press): nothing to show.
        }
    }

    private fun dismissPopup() {
        try {
            popup?.dismiss()
        } catch (e: RuntimeException) {
            // Already detached with its window.
        }
        popup = null
    }

    // ───────────────────────── Tools: search and results ─────────────────────────

    private fun openTool(which: Tool) {
        tool = which
        query.setLength(0)
        azkarChapter = -1
        renderTool()
        search()
    }

    private fun closeTool() {
        tool = Tool.NONE
        query.setLength(0)
        azkarChapter = -1
        searchGeneration++
        main.removeCallbacks(searchLater)
        renderTool()
    }

    private fun renderTool() {
        val open = tool != Tool.NONE
        searchBar?.visibility = if (open) View.VISIBLE else View.GONE
        resultsArea?.visibility = if (open) View.VISIBLE else View.GONE
        toolButtons.forEach { (which, button) ->
            val active = which == tool
            button.setBackgroundResource(if (active) R.drawable.toolbar_button_active_bg else R.drawable.toolbar_button_bg)
            button.setTextColor(getColor(if (active) R.color.toolbar_active_text else R.color.accent))
        }
        renderQuery()
    }

    private fun hint(): String = getString(
        when (tool) {
            Tool.AZKAR -> R.string.hint_azkar
            Tool.AYAH -> R.string.hint_ayah
            Tool.HADITH -> R.string.hint_hadith
            else -> R.string.hint_fatwa
        },
    )

    private fun renderQuery() {
        val view = searchText ?: return
        if (query.isEmpty()) {
            view.text = hint()
            view.setTextColor(getColor(R.color.key_text_dim))
        } else {
            // The bar is one line: a long query shows its end, where the next letter goes.
            val shown = if (query.length > 34) "…" + query.substring(query.length - 34) else query.toString()
            view.text = "$shown▏"
            view.setTextColor(getColor(R.color.key_text))
        }
    }

    private val searchLater = Runnable { search() }

    private fun scheduleSearch() {
        main.removeCallbacks(searchLater)
        main.postDelayed(searchLater, 280)
    }

    private fun search() {
        main.removeCallbacks(searchLater)
        val which = tool
        if (which == Tool.NONE) return
        val generation = ++searchGeneration
        val text = query.toString().trim()
        val chapter = azkarChapter
        val attach = prefs.getBoolean(Prefs.ATTACH_SOURCE, true)

        // Nothing typed yet: say what to type. Azkar has chapters to show instead.
        if (which != Tool.AZKAR && ArabicText.normalize(text).length < 2) {
            showMessage(hint())
            return
        }
        showMessage(getString(R.string.searching))

        if (worker.isShutdown) worker = Executors.newSingleThreadExecutor()
        worker.execute {
            val results: List<ResultItem>? = try {
                when (which) {
                    Tool.AZKAR -> ContentRepository.searchAzkar(
                        this, text, chapter, attach, getString(R.string.source_hisn), getString(R.string.times),
                    )
                    Tool.AYAH -> ContentRepository.searchQuran(this, text, attach, getString(R.string.surah))
                    Tool.HADITH -> ContentRepository.searchHadith(
                        this, text, attach, getString(R.string.grade_label), getString(R.string.grade_in_text),
                    )
                    else -> ContentRepository.searchFatwa(
                        this, text, attach, getString(R.string.source_islamweb), getString(R.string.fatwa_number),
                    )
                }
            } catch (e: Exception) {
                null
            } catch (e: OutOfMemoryError) {
                ContentRepository.trimMemory()
                null
            }
            main.post {
                // A newer search, or a closed tool, makes this answer stale.
                if (generation != searchGeneration) return@post
                when {
                    results == null -> showMessage(getString(R.string.load_error))
                    results.isEmpty() -> showMessage(getString(R.string.no_results))
                    else -> showResults(results)
                }
            }
        }
    }

    private fun showMessage(message: String) {
        resultsContainer?.removeAllViews()
        resultsScroll?.visibility = View.GONE
        resultsMessage?.text = message
        resultsMessage?.visibility = View.VISIBLE
    }

    private fun showResults(results: List<ResultItem>) {
        val container = resultsContainer ?: return
        container.removeAllViews()
        for (item in results) container.addView(chip(item))
        resultsMessage?.visibility = View.GONE
        val scroll = resultsScroll ?: return
        scroll.visibility = View.VISIBLE
        // Start at the first chip, which is on the right in a right-to-left strip.
        scroll.post { scroll.fullScroll(View.FOCUS_RIGHT) }
    }

    private fun chip(item: ResultItem): View {
        val chip = LinearLayout(this)
        chip.orientation = LinearLayout.VERTICAL
        chip.gravity = Gravity.CENTER_VERTICAL
        chip.setBackgroundResource(R.drawable.chip_bg)
        chip.setPadding(dp(12f), dp(6f), dp(12f), dp(6f))

        val body = TextView(this)
        body.text = item.title
        body.setTextColor(getColor(R.color.key_text))
        body.textSize = if (item.insert == null) 15f else 14f
        body.maxLines = if (item.subtitle.isEmpty()) 3 else 2
        body.ellipsize = TextUtils.TruncateAt.END
        body.maxWidth = dp(250f)
        body.textDirection = View.TEXT_DIRECTION_RTL
        if (item.insert == null) body.typeface = Typeface.DEFAULT_BOLD
        chip.addView(body)

        if (item.subtitle.isNotEmpty()) {
            val source = TextView(this)
            source.text = item.subtitle
            source.setTextColor(getColor(R.color.accent))
            source.textSize = 11f
            source.maxLines = 1
            source.ellipsize = TextUtils.TruncateAt.END
            source.maxWidth = dp(250f)
            source.textDirection = View.TEXT_DIRECTION_RTL
            chip.addView(source)
        }

        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
        params.setMargins(dp(3f), dp(6f), dp(3f), dp(6f))
        chip.layoutParams = params
        chip.setOnClickListener {
            tick(it)
            val insert = item.insert
            if (insert == null) {
                // An azkar chapter: open it.
                azkarChapter = item.azkarChapter
                query.setLength(0)
                renderQuery()
                search()
            } else {
                currentInputConnection?.commitText(insert, 1)
                closeTool()
            }
        }
        return chip
    }
}
