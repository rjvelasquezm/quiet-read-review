package com.quietpixel.readiumlab
import android.content.pm.PackageManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
class ReleaseIdentityRuntimeTest {
    @Test fun defaultLabDoesNotClaimStablePackageOrPermission(){
        val c=RuntimeEnvironment.getApplication()
        // The normal development package or a version-scoped isolated
        // physical scenario is allowed; the owner/stable package never is.
        assertTrue(c.packageName in setOf("com.quietpixel.readiumlab","com.quietpixel.reader.loop${BuildConfig.VERSION_CODE}"))
        assertFalse(c.packageName=="com.quietpixel.reader"||c.packageName.startsWith("com.quietpixel.reader.pilot"))
        assertEquals("com.quietpixel.planbridge",BuildConfig.BRIDGE_PACKAGE)
        val perms=c.packageManager.getPackageInfo(c.packageName,PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().toSet()
        assertTrue("com.quietpixel.planbridge.BIND_PRIVATE" in perms)
        assertFalse("com.quietpixel.reader.ai.BIND_PRIVATE" in perms)
        assertFalse("android.permission.INTERNET" in perms)
    }
}
