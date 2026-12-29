// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emojikitchen.helper

import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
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
        val result = text("")
        val image = ImageView(this)
        fun button(label: Int, action: (Button) -> Unit) = Button(this).apply {
            setText(label)
            setOnClickListener { action(this) }
        }.also { content.addView(it, MATCH_PARENT, WRAP_CONTENT) }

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
            image.setImageDrawable(null)
            result.setText(R.string.cache_cleared)
        }
        content.addView(image, (256 * resources.displayMetrics.density).toInt(), (256 * resources.displayMetrics.density).toInt())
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
