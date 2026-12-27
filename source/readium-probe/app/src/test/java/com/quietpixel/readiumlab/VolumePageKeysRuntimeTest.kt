package com.quietpixel.readiumlab

import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.view.KeyEvent
import android.os.Looper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class VolumePageKeysRuntimeTest{
    private val same=PageKeyGate.Scope("edition",1,2)
    private fun key(action:Int,code:Int,repeat:Int=0,time:Long=150,flags:Int=0,meta:Int=0)=
        KeyEvent(100L,time,action,code,repeat,meta,0,0,flags)
    private val down=KeyEvent.KEYCODE_VOLUME_DOWN
    private val up=KeyEvent.KEYCODE_VOLUME_UP
    @Test fun onlyShortSingleKeyReleaseTurnsOnePageInCurrentEligibleReader(){
        val gate=PageKeyGate()
        assertEquals(PageKeyGate.Decision.PASS,gate.handle(key(KeyEvent.ACTION_DOWN,down),null))
        assertEquals(PageKeyGate.Decision.PASS,gate.handle(key(KeyEvent.ACTION_UP,down),null))
        assertEquals(PageKeyGate.Decision.CONSUME,gate.handle(key(KeyEvent.ACTION_DOWN,down),same))
        assertEquals(PageKeyGate.Decision.FORWARD,gate.handle(key(KeyEvent.ACTION_UP,down),same))
        assertEquals(PageKeyGate.Decision.PASS,gate.handle(key(KeyEvent.ACTION_UP,down),same))
        assertEquals(PageKeyGate.Decision.CONSUME,gate.handle(key(KeyEvent.ACTION_DOWN,up),same))
        assertEquals(PageKeyGate.Decision.BACKWARD,gate.handle(key(KeyEvent.ACTION_UP,up),same))
        assertEquals(PageKeyGate.Decision.PASS,gate.handle(key(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_VOLUME_MUTE),same))
        assertEquals(PageKeyGate.Decision.PASS,gate.handle(key(KeyEvent.ACTION_DOWN,down,meta=KeyEvent.META_SHIFT_ON),same))
    }
    @Test fun holdChordCancelledOrMovedBookNeverTurnsAndDoesNotLeaveAStalePress(){
        val g=PageKeyGate()
        g.handle(key(KeyEvent.ACTION_DOWN,down),same)
        assertEquals(PageKeyGate.Decision.CONSUME,g.handle(key(KeyEvent.ACTION_DOWN,down,repeat=1,time=700),same))
        assertEquals(PageKeyGate.Decision.CONSUME,g.handle(key(KeyEvent.ACTION_UP,down,time=800),same))
        g.handle(key(KeyEvent.ACTION_DOWN,down),same);g.handle(key(KeyEvent.ACTION_DOWN,up),same)
        assertEquals(PageKeyGate.Decision.CONSUME,g.handle(key(KeyEvent.ACTION_UP,down),same))
        assertEquals(PageKeyGate.Decision.CONSUME,g.handle(key(KeyEvent.ACTION_UP,up),same))
        g.handle(key(KeyEvent.ACTION_DOWN,down),same)
        assertEquals(PageKeyGate.Decision.CONSUME,g.handle(key(KeyEvent.ACTION_UP,down,flags=KeyEvent.FLAG_CANCELED),same))
        g.handle(key(KeyEvent.ACTION_DOWN,down),same)
        assertEquals(PageKeyGate.Decision.CONSUME,g.handle(key(KeyEvent.ACTION_UP,down),same.copy(move=3)))
        g.handle(key(KeyEvent.ACTION_DOWN,down),same)
        assertEquals(PageKeyGate.Decision.CONSUME,g.handle(key(KeyEvent.ACTION_UP,down),null))
        g.handle(key(KeyEvent.ACTION_DOWN,down),same);g.invalidate()
        assertEquals(PageKeyGate.Decision.CONSUME,g.handle(key(KeyEvent.ACTION_UP,down),same))
        g.handle(key(KeyEvent.ACTION_DOWN,down),same);g.clear()
        assertEquals(PageKeyGate.Decision.PASS,g.handle(key(KeyEvent.ACTION_UP,down),same))
        g.handle(key(KeyEvent.ACTION_DOWN,down),same)
        assertEquals(PageKeyGate.Decision.CONSUME,g.handle(key(KeyEvent.ACTION_UP,down,time=800),same))
    }
    @Test fun nativeReaderSettingIsOptInReversibleAndSeparateFromPortableSettings(){
        val app=RuntimeEnvironment.getApplication()
        assertFalse(VolumePageKeys.enabled(app))
        val controller=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val a=controller.get()
            val method=MainActivity::class.java.getDeclaredMethod("openVolumePageKeys").apply{isAccessible=true}
            method.invoke(a)
            val first=ShadowAlertDialog.getLatestAlertDialog()
            first.listView.performItemClick(first.listView,1,1L);shadowOf(Looper.getMainLooper()).idle()
            assertTrue(VolumePageKeys.enabled(app))
            assertFalse(BackupSettings.capture(app).has("volume-page-keys"))
            method.invoke(a)
            val second=ShadowAlertDialog.getLatestAlertDialog()
            second.listView.performItemClick(second.listView,0,0L);shadowOf(Looper.getMainLooper()).idle()
            assertFalse(VolumePageKeys.enabled(app))
        }finally{controller.pause().stop().destroy()}
    }
}
