// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

import android.net.Uri
import androidx.core.content.FileProvider

/** Lets the app that receives a sticker read it. Separate class, because each FileProvider needs its own. */
class StickerFileProvider : FileProvider() {
    override fun getType(uri: Uri) = MIME_WEBP
}
