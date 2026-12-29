// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emojikitchen.helper

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36]) // Robolectric does not provide the target SDK yet
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StickerFactoryTest {
    /** a busy picture with transparent corners, hard to compress */
    private fun picture(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val random = Random(1)
        val paint = Paint()
        for (x in width / 8 until width * 7 / 8 step 4) for (y in height / 8 until height * 7 / 8 step 4) {
            paint.color = Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256))
            canvas.drawRect(x.toFloat(), y.toFloat(), x + 4f, y + 4f, paint)
        }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private fun check(source: ByteArray) {
        val sticker = StickerFactory.toSticker(source)
        assertTrue(sticker.size <= 100_000, "size ${sticker.size}")
        assertEquals("RIFF", String(sticker, 0, 4))
        assertEquals("WEBP", String(sticker, 8, 4))
        val decoded = BitmapFactory.decodeByteArray(sticker, 0, sticker.size)
        assertEquals(512, decoded.width)
        assertEquals(512, decoded.height)
        assertEquals(0, Color.alpha(decoded.getPixel(0, 0)), "corner must be transparent")
        assertEquals(255, Color.alpha(decoded.getPixel(256, 256)))
    }

    @Test fun stickerHasRequiredFormat() {
        check(picture(534, 534))
        check(picture(128, 128))
        check(picture(1024, 700))
    }
}
