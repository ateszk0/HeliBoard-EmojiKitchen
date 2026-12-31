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
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.concurrent.thread

/** Explains what the app does, and allows testing the download. */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ui = Ui(this)
        val content = ui.column(14).apply {
            isFocusableInTouchMode = true // so the key field does not open the keyboard right away
            setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(24))
        }
        fun card(title: Int) = ui.card().also {
            content.addView(it, ui.matchWidth())
            it.addView(ui.title(getString(title)), ui.matchWidth())
        }
        fun LinearLayout.text(value: CharSequence, secondary: Boolean = false) =
            ui.text(value, secondary = secondary).also { addView(it, ui.matchWidth()) }
        fun LinearLayout.button(label: Int, primary: Boolean = false, action: (Button) -> Unit) =
            ui.button(getString(label), primary, action).also { addView(it, ui.matchWidth()) }

        content.addView(ui.title(getString(R.string.app_name), 22f), ui.matchWidth())
        val about = ui.card().also { content.addView(it, ui.matchWidth()) }
        about.addView(ui.title(getString(keyboardStatus()), 15f), ui.matchWidth())
        about.text(getString(R.string.explanation), true)

        // the models come first, they are what the screen is opened for most often
        val models = card(R.string.models_title)
        for (model in DownloadModel.entries)
            models.button(model.title) {
                startActivity(Intent(this, ModelDownloadActivity::class.java).putExtra(DownloadModel.EXTRA, model.id))
            }

        // the GIF search needs a key of the user's own
        val gif = card(R.string.gif_title)
        gif.text(getString(R.string.gif_explanation), true)
        gif.button(R.string.gif_get_key) {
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
        ui.field(field)
        gif.addView(field, ui.matchWidth())
        val status = gif.text("")
        fun showKey() {
            val key = GifStore.key(this)
            status.text = if (key == null) getString(R.string.gif_no_key)
                else getString(R.string.gif_key_saved, key.takeLast(4))
        }
        showKey()
        gif.button(R.string.gif_save, true) { button ->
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
        gif.button(R.string.gif_remove_key) {
            GifStore.setKey(this, null)
            field.text = null
            showKey()
        }

        val stickers = card(R.string.sticker_title)
        val result = stickers.text("")
        val image = ImageView(this).apply { adjustViewBounds = true }
        stickers.addView(image, ui.dp(192), WRAP_CONTENT)
        stickers.button(R.string.test) { button ->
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
        stickers.button(R.string.clear_cache) {
            StickerStore.clear(this)
            GifStore.clear(this)
            image.setImageDrawable(null)
            result.setText(R.string.cache_cleared)
        }

        ui.show(ScrollView(this).apply { addView(content) })
    }

    private fun keyboardStatus() = when (packageManager.checkSignatures(packageName, "helium314.keyboard.emojikitchen")) {
        PackageManager.SIGNATURE_MATCH -> R.string.keyboard_ok
        PackageManager.SIGNATURE_UNKNOWN_PACKAGE -> R.string.keyboard_missing
        else -> R.string.keyboard_wrong_signature
    }
}
