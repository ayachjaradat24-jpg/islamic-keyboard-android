package com.ayash.islamickeyboard

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream

/** Setup screen: turn the keyboard on, select it, and choose how it looks. */
class MainActivity : Activity() {

    private val prefs by lazy { Prefs.of(this) }
    private lateinit var statusEnabled: TextView
    private lateinit var statusSelected: TextView
    private lateinit var swatches: LinearLayout
    private lateinit var removeImage: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusEnabled = findViewById(R.id.status_enabled)
        statusSelected = findViewById(R.id.status_selected)
        swatches = findViewById(R.id.background_swatches)
        removeImage = findViewById(R.id.btn_remove_image)

        findViewById<Button>(R.id.btn_enable).setOnClickListener {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        findViewById<Button>(R.id.btn_select).setOnClickListener {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        }

        val styleGroup = findViewById<RadioGroup>(R.id.style_group)
        val flat = prefs.getString(Prefs.KEY_STYLE, Prefs.STYLE_ROUNDED) == Prefs.STYLE_FLAT
        styleGroup.check(if (flat) R.id.style_flat else R.id.style_rounded)
        styleGroup.setOnCheckedChangeListener { _, id ->
            val style = if (id == R.id.style_flat) Prefs.STYLE_FLAT else Prefs.STYLE_ROUNDED
            prefs.edit().putString(Prefs.KEY_STYLE, style).apply()
        }

        val attach = findViewById<Switch>(R.id.switch_source)
        attach.isChecked = prefs.getBoolean(Prefs.ATTACH_SOURCE, true)
        attach.setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean(Prefs.ATTACH_SOURCE, checked).apply() }

        findViewById<Button>(R.id.btn_pick_image).setOnClickListener {
            val pick = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
            @Suppress("DEPRECATION")
            startActivityForResult(pick, REQUEST_IMAGE)
        }
        removeImage.setOnClickListener {
            File(filesDir, Prefs.BACKGROUND_IMAGE_FILE).delete()
            prefs.edit().putBoolean(Prefs.BACKGROUND_IS_IMAGE, false).apply()
            renderBackgrounds()
        }

        renderBackgrounds()
    }

    override fun onResume() {
        super.onResume()
        renderStatus()
    }

    // The keyboard picker is a dialog: its closing gives the focus back without a resume.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) renderStatus()
    }

    private fun renderStatus() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        val enabled = imm.enabledInputMethodList.any { it.packageName == packageName }
        val current = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: ""
        val selected = current.startsWith("$packageName/")
        show(statusEnabled, enabled, R.string.status_enabled, R.string.status_not_enabled)
        show(statusSelected, selected, R.string.status_selected, R.string.status_not_selected)
    }

    private fun show(view: TextView, ok: Boolean, yes: Int, no: Int) {
        view.setText(if (ok) yes else no)
        view.setTextColor(getColor(if (ok) R.color.status_ok else R.color.status_todo))
    }

    private fun renderBackgrounds() {
        val isImage = prefs.getBoolean(Prefs.BACKGROUND_IS_IMAGE, false)
        val chosen = prefs.getInt(Prefs.BACKGROUND_PRESET, 0)
        val density = resources.displayMetrics.density
        swatches.removeAllViews()
        Prefs.BACKGROUNDS.forEachIndexed { index, (name, start, end) ->
            val swatch = TextView(this)
            swatch.setText(name)
            swatch.setTextColor(getColor(R.color.key_text))
            swatch.textSize = 13f
            swatch.gravity = android.view.Gravity.CENTER
            val fill = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(start, end))
            fill.cornerRadius = 12 * density
            val selected = !isImage && index == chosen
            fill.setStroke((if (selected) 3 * density else density).toInt(), getColor(if (selected) R.color.accent else R.color.chip_stroke))
            swatch.background = fill
            val params = LinearLayout.LayoutParams((84 * density).toInt(), (56 * density).toInt())
            params.marginEnd = (8 * density).toInt()
            swatch.setOnClickListener {
                prefs.edit().putInt(Prefs.BACKGROUND_PRESET, index).putBoolean(Prefs.BACKGROUND_IS_IMAGE, false).apply()
                renderBackgrounds()
            }
            swatches.addView(swatch, params)
        }
        removeImage.visibility = if (isImage) View.VISIBLE else View.GONE
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != REQUEST_IMAGE || resultCode != RESULT_OK || uri == null) return
        val saved = try {
            // Read the size first, then decode a smaller copy: a camera photo at full size can exhaust memory.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= TARGET_WIDTH) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val source = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            if (source == null) {
                false
            } else {
                // Cropped to the keyboard's shape (about 4:3) so it is not stretched behind the keys.
                var width = source.width
                var height = source.width * 3 / 4
                if (height > source.height) {
                    height = source.height
                    width = source.height * 4 / 3
                }
                val cropped = Bitmap.createBitmap(source, (source.width - width) / 2, (source.height - height) / 2, width, height)
                FileOutputStream(File(filesDir, Prefs.BACKGROUND_IMAGE_FILE)).use {
                    cropped.compress(Bitmap.CompressFormat.JPEG, 88, it)
                }
                true
            }
        } catch (e: Exception) {
            false
        }
        if (saved) prefs.edit().putBoolean(Prefs.BACKGROUND_IS_IMAGE, true).apply()
        Toast.makeText(this, if (saved) R.string.image_saved else R.string.image_failed, Toast.LENGTH_SHORT).show()
        renderBackgrounds()
    }

    private companion object {
        const val REQUEST_IMAGE = 7
        const val TARGET_WIDTH = 1080
    }
}
