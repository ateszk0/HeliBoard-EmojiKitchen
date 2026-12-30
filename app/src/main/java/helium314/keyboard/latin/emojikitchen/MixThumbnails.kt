// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * The small pictures of the mixes. Those of the chosen emoji are all loaded ahead, the visible ones
 * first, and kept in memory, so scrolling shows them right away.
 * All functions must be called on the UI thread.
 *
 * @param load gets the picture of a mix, called on several background threads
 * @param saved the sticker of a mix if the keyboard keeps it, which may not exist
 */
class MixThumbnails(private val load: (EmojiPair) -> ByteArray?, private val saved: (EmojiPair) -> File) {
    private val handler = Handler(Looper.getMainLooper())
    private val executor = ThreadPoolExecutor(THREADS, THREADS, 30, TimeUnit.SECONDS, LinkedBlockingQueue())
        .apply { allowCoreThreadTimeOut(true) }
    private val compressed = object : LruCache<EmojiPair, ByteArray>(COMPRESSED_BYTES) {
        override fun sizeOf(key: EmojiPair, value: ByteArray) = value.size
    }
    private val decoded = object : LruCache<EmojiPair, Bitmap>(DECODED_BYTES) {
        override fun sizeOf(key: EmojiPair, value: Bitmap) = value.byteCount
    }

    private val queue = ArrayDeque<EmojiPair>() // to be loaded, in this order
    private val running = HashSet<EmojiPair>()
    private val pending = HashSet<EmojiPair>() // those of the last preload which are not done yet
    private var failuresInRow = 0

    /** told whenever loading a picture ended */
    var listener: ((EmojiPair) -> Unit)? = null

    /** number of pictures requested by the last [preload] */
    var total = 0
        private set

    /** how many of those are done */
    val done get() = total - pending.size

    /** whether the last [preload] was given up, because nothing could be loaded */
    var givenUp = false
        private set

    /** loads the pictures of [pairs] in this order, instead of those requested before */
    fun preload(pairs: List<EmojiPair>) {
        queue.clear()
        pending.clear()
        failuresInRow = 0
        givenUp = false
        total = pairs.size
        for (pair in pairs) {
            if (compressed.get(pair) != null) continue
            pending.add(pair)
            if (pair !in running) queue.addLast(pair)
        }
        startLoading()
    }

    /** the picture of [pair] if it is there, without loading anything */
    fun get(pair: EmojiPair): Bitmap? {
        decoded.get(pair)?.let { return it }
        val bitmap = compressed.get(pair)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            ?: saved(pair).takeIf { it.isFile }?.let {
                BitmapFactory.decodeFile(it.path, BitmapFactory.Options().apply { inSampleSize = 2 })
            }
        if (bitmap != null) decoded.put(pair, bitmap)
        return bitmap
    }

    /** to be called for a picture which is needed now */
    fun prioritize(pair: EmojiPair) {
        if (pair in running) return
        queue.remove(pair)
        queue.addFirst(pair)
        startLoading()
    }

    fun trimMemory() {
        compressed.evictAll()
        decoded.evictAll()
    }

    fun destroy() {
        listener = null
        queue.clear()
        executor.shutdown()
        trimMemory()
    }

    private fun startLoading() {
        while (running.size < THREADS && !executor.isShutdown) {
            val pair = queue.removeFirstOrNull() ?: return
            running.add(pair)
            executor.execute {
                val bytes = try {
                    load(pair)
                } catch (e: Exception) {
                    null
                }
                handler.post { loaded(pair, bytes) }
            }
        }
    }

    private fun loaded(pair: EmojiPair, bytes: ByteArray?) {
        running.remove(pair)
        pending.remove(pair)
        if (bytes != null) {
            compressed.put(pair, bytes)
            failuresInRow = 0
            givenUp = false
        } else if (++failuresInRow == MAX_FAILURES_IN_ROW) {
            // probably there is no internet, don't try hundreds of others
            queue.clear()
            pending.clear()
            givenUp = true
        }
        listener?.invoke(pair)
        startLoading()
    }

    private companion object {
        const val THREADS = 8
        const val MAX_FAILURES_IN_ROW = 24
        const val COMPRESSED_BYTES = 14 * 1024 * 1024 // about 2000 pictures
        const val DECODED_BYTES = 12 * 1024 * 1024
    }
}
