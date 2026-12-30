// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emojikitchen.helper

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Thumbnails and stickers, made from a picture which was downloaded before, so without internet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StickerStoreTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @BeforeTest fun setUp() {
        StickerStore.clear(context)
        val combination = context.assets.open("combinations.bin").use { CombinationIndex.read(it) }
            .find("1f600", "1f525")!!
        val bitmap = Bitmap.createBitmap(534, 534, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawCircle(267f, 267f, 200f, Paint().apply { color = Color.RED })
        val png = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        File(context.cacheDir, "source").apply { mkdirs() }.resolve("${combination.name}.png").writeBytes(png)
    }

    private fun size(file: File) = BitmapFactory.decodeFile(file.path).let { it.width to it.height }

    @Test fun oneDownloadGivesThumbnailAndSticker() {
        val thumbnail = assertNotNull(StickerStore.thumbnail(context, "1f600", "1f525"))
        assertEquals(192 to 192, size(thumbnail))
        assertEquals(0, Color.alpha(BitmapFactory.decodeFile(thumbnail.path).getPixel(0, 0)))
        assertTrue(thumbnail.length() < 20_000, "size ${thumbnail.length()}")

        val sticker = assertNotNull(StickerStore.get(context, "1f600", "1f525"))
        assertEquals(512 to 512, size(sticker))
    }

    @Test fun providerServesTheThumbnail() {
        Robolectric.buildContentProvider(StickerProvider::class.java).create(AUTHORITY)
        fun read(path: String) = context.contentResolver.openFileDescriptor(Uri.parse("content://$AUTHORITY/$path"), "r")!!
            .let { android.os.ParcelFileDescriptor.AutoCloseInputStream(it) }.use { it.readBytes() }
        assertContentEquals(StickerStore.thumbnail(context, "1f600", "1f525")!!.readBytes(), read("thumbnail/1f600/1f525"))
        assertContentEquals(StickerStore.get(context, "1f600", "1f525")!!.readBytes(), read("1f600/1f525"))
    }

    private companion object {
        const val AUTHORITY = "helium314.keyboard.emojikitchen.helper.source"
    }
}
