// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.gif

import android.net.Uri
import androidx.core.content.FileProvider

/**
 * Lets the app that receives a GIF read it. Not the provider of the stickers, as that one has "sticker"
 * in its address, and apps could then take a GIF for a sticker.
 */
class GifFileProvider : FileProvider() {
    override fun getType(uri: Uri) = "image/gif"
}
