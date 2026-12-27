package com.quietpixel.readiumlab

import android.content.Context
import android.content.pm.PackageManager
import androidx.fragment.app.FragmentActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.Shadows.shadowOf

/** Android-framework simulation only. Deliberately never selects Enable or calls the real ML Kit SDK. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class NanoPrivacyRuntimeTest {
    @Test fun rendererHasNoInternetOrAutoMlKitInitializer(){
        val context=RuntimeEnvironment.getApplication()
        val pm=context.packageManager
        val info=pm.getPackageInfo(context.packageName,PackageManager.GET_PERMISSIONS or PackageManager.GET_PROVIDERS)
        val perms=info.requestedPermissions.orEmpty().toSet()
        assertFalse(perms.contains("android.permission.INTERNET"))
        assertFalse(perms.contains("android.permission.ACCESS_NETWORK_STATE"))
        assertTrue(perms.contains("com.google.android.apps.aicore.service.BIND_SERVICE"))
        assertTrue(info.providers.orEmpty().none{it.name=="com.google.mlkit.common.internal.MlKitInitProvider"})
    }
    @Test fun optInDisclosureBeforeAvailabilityOrInference(){
        val controller=Robolectric.buildActivity(FragmentActivity::class.java).setup()
        val activity=controller.get()
        val prefs=activity.getSharedPreferences("reader-nano",Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val link=NanoReadingLink(activity)
        try{
            assertFalse(link.canExplain())
            link.openSettings()
            val dialog=ShadowAlertDialog.getLatestAlertDialog()
            assertNotNull(dialog)
            val shadow=shadowOf(dialog)
            val message=shadow.message.toString()
            assertTrue(message.contains("processed locally"))
            assertTrue(message.contains("diagnostic metrics"))
            assertTrue(message.contains("model assets"))
            assertFalse(prefs.getBoolean("diagnostics_disclosure_v1",false))
            dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick()
            assertFalse(link.canExplain())
            assertFalse(prefs.getBoolean("diagnostics_disclosure_v1",false))
        }finally{link.close();controller.pause().stop().destroy()}
    }
}
