// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.emojikitchen.helper

import android.content.pm.PackageManager
import android.net.Uri
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowApplicationPackageManager
import org.robolectric.shadows.ShadowBinder
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The lists the keyboard shows in its Emoji Kitchen tab. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StickerProviderTest {
    @BeforeTest fun setUp() {
        Robolectric.buildContentProvider(StickerProvider::class.java).create(AUTHORITY)
    }

    private fun query(path: String): List<String>? {
        val resolver = RuntimeEnvironment.getApplication().contentResolver
        return resolver.query(Uri.parse("content://$AUTHORITY/$path"), null, null, null, null)?.use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }
    }

    @Test fun listsEmojiAndTheirPartners() {
        assertEquals(619, query("partners")!!.size)
        val partners = query("partners/1f600")!!
        assertTrue("1f525" in partners)
        assertEquals(emptyList(), query("partners/..%2F..%2Fsecret"))
        assertNull(query("something"))
        assertNull(query("partners/1f600/1f525"))
    }

    @Config(sdk = [36], shadows = [OtherKey::class])
    @Test fun appsWithAnotherKeyGetNothing() {
        ShadowBinder.setCallingUid(12345)
        try {
            assertFailsWith<SecurityException> { query("partners") }
        } finally {
            ShadowBinder.reset()
        }
    }

    /** Robolectric reports matching signatures for any two uids, so make them differ */
    @Implements(className = "android.app.ApplicationPackageManager", isInAndroidSdk = false)
    class OtherKey : ShadowApplicationPackageManager() {
        @Implementation
        override fun checkSignatures(uid1: Int, uid2: Int) = PackageManager.SIGNATURE_NO_MATCH
    }

    private companion object {
        const val AUTHORITY = "helium314.keyboard.emojikitchen.helper.source"
    }
}
