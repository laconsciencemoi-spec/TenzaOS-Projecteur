package com.leanbitlab.ltvl.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
class UpdaterTest {
    @Test
    fun comparesVersionsNumerically() {
        assertTrue(isNewer("v1.0.1", "1.0.0"))
        assertTrue(isNewer("1.10.0", "1.9.3"))
        assertFalse(isNewer("v1.0.0", "1.0.0"))
        assertFalse(isNewer("v1.9.9", "2.0.0"))
        assertTrue(isNewer("v1.0.0", "1.0.0-beta"))
        assertFalse(isNewer("v1.0.0-beta", "1.0.0"))
    }

    @Test
    fun readsTheAnswerOfGitHub() {
        val release = readRelease("""{"tag_name":"v1.3.0","assets":[{"name":"notes.txt","browser_download_url":"https://x/notes"},
            {"name":"tenzaos-projecteur-1.3.0.apk","browser_download_url":"https://x/app"}]}""")!!
        assertEquals("1.3.0" to "https://x/app", release.version to release.apkUrl)
        assertNull(readRelease("""{"tag_name":"v1.3.0","assets":[]}"""))
        assertNull(readRelease("""{"message":"Not Found"}"""))
        assertNull(readRelease("<html>"))
    }

    @Test
    fun aFileThatIsNotTenzaOSIsNotInstalled() {
        val context = RuntimeEnvironment.getApplication()
        assertFalse(install(context, File(context.cacheDir, "x.apk").apply { writeText("not an app") }))
        assertTrue(context.packageManager.packageInstaller.mySessions.isEmpty())
    }
}
