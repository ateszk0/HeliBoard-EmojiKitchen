// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.photosticker

import kotlin.math.roundToInt

/** What a segmentation model found: for each pixel how much it belongs to the object, row by row, 0 to 1. */
object CutoutMask {
    /** width and height the model works with */
    const val SIZE = 512
    /** probability above which a pixel counts as part of the object */
    const val THRESHOLD = 0.5f
    /** specks and holes smaller than this part of the rest are not meant to be there */
    private const val SMALL = 0.02f

    fun union(first: FloatArray, second: FloatArray) = FloatArray(first.size) { maxOf(first[it], second[it]) }

    fun isEmpty(mask: FloatArray) = mask.none { it >= THRESHOLD }

    /** opacity 0..255 for a probability, with a somewhat firmer edge than the model has */
    fun alpha(probability: Float): Int {
        val t = ((probability - 0.25f) * 2).coerceIn(0f, 1f)
        return (t * t * (3 - 2 * t) * 255).roundToInt()
    }

    /** left, top, right and bottom (inclusive) of everything which is not transparent, or null if nothing is part of the object */
    fun bounds(mask: FloatArray, width: Int, height: Int): IntArray? {
        if (isEmpty(mask)) return null
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) for (x in 0 until width) {
            if (alpha(mask[y * width + x]) == 0) continue
            if (x < left) left = x
            if (x > right) right = x
            if (y < top) top = y
            if (y > bottom) bottom = y
        }
        return intArrayOf(left, top, right, bottom)
    }

    /** drops tiny specks next to the object and fills tiny holes in it, modifying [mask] */
    fun clean(mask: FloatArray, width: Int, height: Int): FloatArray {
        val inside = BooleanArray(mask.size) { mask[it] >= THRESHOLD }
        val objects = areas(inside, width, height, true)
        val largest = objects.maxOfOrNull { it.pixels.size } ?: return mask
        objects.filter { it.pixels.size < largest * SMALL }.forEach { speck -> speck.pixels.forEach { mask[it] = 0f } }
        val total = objects.sumOf { it.pixels.size }
        areas(inside, width, height, false)
            .filter { !it.atBorder && it.pixels.size < total * SMALL }
            .forEach { hole -> hole.pixels.forEach { mask[it] = 1f } }
        return mask
    }

    private class Area(val pixels: IntArray, val atBorder: Boolean)

    /** the connected areas of pixels which are [wanted] in [inside] */
    private fun areas(inside: BooleanArray, width: Int, height: Int, wanted: Boolean): List<Area> {
        val seen = BooleanArray(inside.size)
        val queue = IntArray(inside.size)
        val areas = mutableListOf<Area>()
        for (start in inside.indices) {
            if (seen[start] || inside[start] != wanted) continue
            var size = 0
            var atBorder = false
            fun add(index: Int) {
                if (seen[index] || inside[index] != wanted) return
                seen[index] = true
                queue[size++] = index
            }
            add(start)
            var next = 0
            while (next < size) {
                val index = queue[next++]
                val x = index % width
                val y = index / width
                if (x == 0 || y == 0 || x == width - 1 || y == height - 1) atBorder = true
                if (x > 0) add(index - 1)
                if (x < width - 1) add(index + 1)
                if (y > 0) add(index - width)
                if (y < height - 1) add(index + width)
            }
            areas.add(Area(queue.copyOf(size), atBorder))
        }
        return areas
    }
}
