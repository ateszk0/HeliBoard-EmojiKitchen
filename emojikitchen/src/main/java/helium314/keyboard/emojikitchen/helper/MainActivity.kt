// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emojikitchen.helper

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.concurrent.thread

/** Explains what the app does, and allows testing the download. */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val padding = (16 * resources.displayMetrics.density).toInt()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isFocusableInTouchMode = true // so the key field does not open the keyboard right away
            setPadding(padding, padding, padding, padding)
        }
        fun text(value: CharSequence) = TextView(this).apply {
            text = value
            textSize = 16f
            setPadding(0, 0, 0, padding)
        }.also { content.addView(it, MATCH_PARENT, WRAP_CONTENT) }

        text(getString(R.string.app_name)).textSize = 22f
        text(getString(R.string.explanation))
        text(getString(keyboardStatus()))
        fun button(label: Int, action: (Button) -> Unit) = Button(this).apply {
            setText(label)
            setOnClickListener { action(this) }
        }.also { content.addView(it, MATCH_PARENT, WRAP_CONTENT) }

        // the GIF search needs a key of the user's own
        text(getString(R.string.gif_title)).apply {
            textSize = 22f
            setPadding(0, padding, 0, padding)
        }
        text(getString(R.string.gif_explanation))
        button(R.string.gif_get_key) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://partner.klipy.com/api-keys")))
            } catch (e: ActivityNotFoundException) {
                it.text = "partner.klipy.com/api-keys" // no browser, show the address to type elsewhere
            }
        }
        val field = EditText(this).apply {
            id = R.id.gif_key
            setHint(R.string.gif_key_hint)
            // keyboards don't learn or suggest what is typed here
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
                    InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        content.addView(field, MATCH_PARENT, WRAP_CONTENT)
        val status = text("")
        fun showKey() {
            val key = GifStore.key(this)
            status.text = if (key == null) getString(R.string.gif_no_key)
                else getString(R.string.gif_key_saved, key.takeLast(4))
        }
        showKey()
        button(R.string.gif_save) { button ->
            val entered = field.text.toString().trim()
            if (entered.isNotEmpty()) {
                if (!Klipy.isKey(entered)) {
                    status.setText(R.string.gif_key_invalid)
                    return@button
                }
                GifStore.setKey(this, entered)
                field.text = null
            }
            if (GifStore.key(this) == null) {
                showKey()
                return@button
            }
            button.isEnabled = false
            status.setText(R.string.test_running)
            GifStore.forgetSearches() // a test has to ask KLIPY
            thread {
                val result = runCatching { GifStore.search(applicationContext, "", 1) }
                runOnUiThread {
                    button.isEnabled = true
                    result.onSuccess {
                        status.text = if (it.gifs.isEmpty()) getString(R.string.gif_nothing)
                            else getString(R.string.gif_test_ok, it.gifs.size)
                    }.onFailure {
                        status.text = getString(when ((it as? KlipyException)?.status) {
                            Klipy.BAD_KEY -> R.string.gif_bad_key
                            Klipy.RATE_LIMITED -> R.string.gif_rate_limited
                            else -> R.string.gif_network
                        }, it.message)
                    }
                }
            }
        }
        button(R.string.gif_remove_key) {
            GifStore.setKey(this, null)
            field.text = null
            showKey()
        }
        text(getString(R.string.sticker_title)).apply {
            textSize = 22f
            setPadding(0, padding, 0, padding)
        }
        val result = text("")
        val image = ImageView(this).apply { adjustViewBounds = true }
        button(R.string.test) { button ->
            button.isEnabled = false
            result.setText(R.string.test_running)
            thread {
                val sticker = runCatching { StickerStore.get(applicationContext, "1f600", "1f525")!! }
                runOnUiThread {
                    button.isEnabled = true
                    sticker.onSuccess {
                        result.text = getString(R.string.test_ok, it.length() / 1000)
                        image.setImageBitmap(BitmapFactory.decodeFile(it.path))
                    }.onFailure {
                        result.text = getString(R.string.test_failed, it.message)
                        image.setImageDrawable(null)
                    }
                }
            }
        }
        button(R.string.clear_cache) {
            StickerStore.clear(this)
            GifStore.clear(this)
            image.setImageDrawable(null)
            result.setText(R.string.cache_cleared)
        }
        content.addView(image, (256 * resources.displayMetrics.density).toInt(), WRAP_CONTENT)

        for (model in DownloadModel.entries)
            button(model.title) {
                startActivity(Intent(this, ModelDownloadActivity::class.java).putExtra(DownloadModel.EXTRA, model.id))
            }

        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            addView(content)
        })
    }

    private fun keyboardStatus() = when (packageManager.checkSignatures(packageName, "helium314.keyboard.emojikitchen")) {
        PackageManager.SIGNATURE_MATCH -> R.string.keyboard_ok
        PackageManager.SIGNATURE_UNKNOWN_PACKAGE -> R.string.keyboard_missing
        else -> R.string.keyboard_wrong_signature
    }
}
