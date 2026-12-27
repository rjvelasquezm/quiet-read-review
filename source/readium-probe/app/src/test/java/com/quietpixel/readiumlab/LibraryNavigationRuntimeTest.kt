package com.quietpixel.readiumlab

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class LibraryNavigationRuntimeTest {
    private fun views(v:View):Sequence<View> = sequence {
        yield(v)
        if(v is ViewGroup)for(i in 0 until v.childCount)yieldAll(views(v.getChildAt(i)))
    }
    @Test fun nativeShelfClickableBeforeBookLoadAndAfterError(){
        val controller=Robolectric.buildActivity(Activity::class.java).setup()
        try{
            val activity=controller.get()
            var imports=0;var resumes=0;var reloads=0;val selected=mutableListOf<String>()
            val panel=LibraryPanel(activity,{selected+=it},{imports++},{resumes++},{reloads++})
            activity.setContentView(panel)
            val density=activity.resources.displayMetrics.density
            val width=(360*density).toInt();val height=(700*density).toInt()
            panel.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY))
            panel.layout(0,0,width,height)
            assertTrue(panel.importButton.measuredHeight>=Math.round(48*density))
            assertTrue(panel.importButton.top>=panel.paddingTop&&panel.importButton.bottom<=height)
            assertTrue(panel.importButton.right<=width-panel.paddingRight)
            assertTrue(panel.importButton.isShown);assertTrue(panel.importButton.performClick());assertEquals(1,imports)
            panel.notice("Library could not be loaded.",true)
            assertTrue(panel.importButton.performClick());assertEquals(2,imports)
            val retry=views(panel).filterIsInstance<Button>().single{it.text=="Refresh library"}
            assertTrue(retry.isShown);retry.performClick();assertEquals(1,reloads)
            panel.books(listOf(LibraryPanel.Entry("abc111","Test book"),LibraryPanel.Entry("def222","Test book")),null)
            val rows=views(panel).filterIsInstance<Button>().filter{it.tag=="abc111"||it.tag=="def222"}.toList()
            assertEquals(2,rows.size);assertNotEquals(rows[0].text,rows[1].text)
            rows[1].performClick();assertEquals(listOf("def222"),selected)
            panel.canResume(true);assertTrue(panel.resumeButton.isShown);panel.resumeButton.performClick();assertEquals(1,resumes)
            panel.busy(true);assertFalse(panel.importButton.isEnabled)
            panel.busy(false);assertTrue(panel.importButton.isEnabled)
            for(paper in ReaderStyle.Paper.values()){panel.appearance(paper);assertTrue(ReaderStyle.contrast(panel.importButton.currentTextColor,paper.rule)>=4.5)}
        }finally{controller.pause().stop().destroy()}
    }
    @Test fun realBookAuthorsCoverAndSearchStayLocalAndDoNotSelect()=kotlinx.coroutines.runBlocking{
        val context=RuntimeEnvironment.getApplication()
        val source=java.io.File(java.io.File(System.getProperty("quiet.externalFixtures")).parentFile,"readium-probe/app/src/test/resources/quiet-shelf-cover.epub")
        val imported=FixtureStore.import(context,Uri.fromFile(source))
        val activeBefore=FixtureStore.state.value.bookId
        val detail=FixtureStore.shelfDetails(context,imported.book.id)
        assertEquals("Lucía Álvarez",detail.author)
        assertNotNull("Authored local cover decoded",detail.cover)
        assertTrue(detail.cover!!.width<=320&&detail.cover.height<=320)
        assertEquals(activeBefore,FixtureStore.state.value.bookId)
        val controller=Robolectric.buildActivity(Activity::class.java).setup()
        try{
            val activity=controller.get();val selected=mutableListOf<String>()
            val panel=LibraryPanel(activity,{selected+=it},{},{},{})
            activity.setContentView(panel)
            panel.books(listOf(
                LibraryPanel.Entry(imported.book.id,imported.book.title,false,detail.author,42,200,detail.cover),
                LibraryPanel.Entry("different","Other",false,"Elsewhere",0,100)
            ),null)
            panel.searchField.setText("lucia alvarez")
            val hit=views(panel).filterIsInstance<Button>().single{it.tag==imported.book.id}
            assertTrue(hit.text.toString().contains("42%"))
            assertNotNull(hit.compoundDrawablesRelative[0])
            panel.books(listOf(LibraryPanel.Entry(imported.book.id,imported.book.title,false,detail.author,43,200,detail.cover)),null)
            val refreshed=views(panel).filterIsInstance<Button>().single{it.tag==imported.book.id}
            assertSame("Metadata changes must not replace a live touch target",hit,refreshed)
            assertTrue(refreshed.text.toString().contains("43%"))
            assertFalse(views(panel).filterIsInstance<Button>().any{it.tag=="different"})
            hit.performClick();assertEquals(listOf(imported.book.id),selected)
            panel.searchField.setText("not found")
            assertFalse(views(panel).filterIsInstance<Button>().any{it.tag==imported.book.id})
            panel.searchField.setText("")
            panel.canResume(true,imported.book.title,42)
            assertTrue(panel.resumeButton.text.toString().contains("42%"))
        }finally{controller.pause().stop().destroy()}
    }
    @Test fun visibilityIsReversibleAndDoesNotTouchBookOrJournal()=kotlinx.coroutines.runBlocking{
        val context=RuntimeEnvironment.getApplication()
        val src=java.io.File(java.io.File(System.getProperty("quiet.externalFixtures")).parentFile,"readium-probe/app/src/test/resources/quiet-pilot-a.epub")
        val b=FixtureStore.import(context,Uri.fromFile(src)).book
        val journal=FixtureJournal(b.file,b.journalDir)
        val before=journal.load()
        val bytes=b.file.readBytes()
        assertTrue(ShelfVisibility.set(context,b.id,true))
        assertTrue(b.id in ShelfVisibility.hidden(context))
        assertFalse(ShelfVisibility.set(context,b.id,true))
        assertEquals(before,journal.load())
        assertArrayEquals(bytes,b.file.readBytes())
        assertTrue(ShelfVisibility.set(context,b.id,false))
        assertFalse(b.id in ShelfVisibility.hidden(context))
        assertArrayEquals(bytes,b.file.readBytes())
    }
    @Test fun hiddenRowsAreSeparatedAndRestoreUsesExactEdition(){
        val controller=Robolectric.buildActivity(Activity::class.java).setup()
        try{
            val moves=mutableListOf<Pair<String,Boolean>>()
            val selected=mutableListOf<String>()
            val panel=LibraryPanel(controller.get(),{selected.add(it)},{},{},{},{entry,hide->moves.add(entry.id to hide)})
            controller.get().setContentView(panel)
            panel.books(listOf(LibraryPanel.Entry("visible","Visible"),LibraryPanel.Entry("hidden","Hidden",hidden=true)),null)
            assertEquals(1,views(panel).filterIsInstance<Button>().count{it.tag=="visible"})
            assertFalse(views(panel).any{it.tag=="hidden"})
            views(panel).filterIsInstance<Button>().single{it.contentDescription=="Hide Visible"}.performClick()
            assertEquals(listOf("visible" to true),moves)
            panel.hiddenButton.performClick()
            assertFalse(views(panel).any{it.tag=="visible"})
            val hidden=views(panel).filterIsInstance<Button>().single{it.tag=="hidden"}
            assertFalse(hidden.isEnabled);hidden.performClick();assertTrue(selected.isEmpty())
            views(panel).filterIsInstance<Button>().single{it.contentDescription=="Restore Hidden"}.performClick()
            assertEquals("hidden" to false,moves.last())
        }finally{controller.pause().stop().destroy()}
    }
    @Test fun sharedEpubAcceptsOnlyBoundedContentUris(){
        val a=Uri.parse("content://test/one");val b=Uri.parse("content://test/two")
        assertEquals(listOf(a),SharedEpub.uris(Intent(Intent.ACTION_VIEW).setDataAndType(a,SharedEpub.TYPE)))
        assertEquals(listOf(a),SharedEpub.uris(Intent(Intent.ACTION_SEND).setType(SharedEpub.TYPE).putExtra(Intent.EXTRA_STREAM,a)))
        assertEquals(listOf(a,b),SharedEpub.uris(Intent(Intent.ACTION_SEND_MULTIPLE).setType(SharedEpub.TYPE).putParcelableArrayListExtra(Intent.EXTRA_STREAM,arrayListOf(a,b,a))))
        assertTrue(SharedEpub.uris(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("https://example.com/a.epub"),SharedEpub.TYPE)).isEmpty())
        assertTrue(SharedEpub.uris(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("file:///sdcard/a.epub"),SharedEpub.TYPE)).isEmpty())
        assertTrue(SharedEpub.uris(Intent(Intent.ACTION_VIEW).setDataAndType(a,"text/plain")).isEmpty())
        assertTrue(SharedEpub.uris(Intent(Intent.ACTION_SEND_MULTIPLE).setType(SharedEpub.TYPE).putParcelableArrayListExtra(Intent.EXTRA_STREAM,ArrayList(List(21){a}))).isEmpty())
    }
    @Test fun sharedImportRequiresConfirmationThenCopiesActualSource(){
        val uri=Uri.parse("content://quiet.synthetic/doc/shared-epub")
        val intent=Intent(Intent.ACTION_VIEW).setDataAndType(uri,SharedEpub.TYPE)
        val controller=Robolectric.buildActivity(MainActivity::class.java,intent).create().start().resume().visible()
        try{
            val activity=controller.get()
            val source=java.io.File(java.io.File(System.getProperty("quiet.externalFixtures")).parentFile,"readium-probe/app/src/test/resources/quiet-pilot-a.epub")
            val bytes=source.readBytes();val id=EpubArchive.hash(source.toPath())
            var opened=0
            shadowOf(activity.contentResolver).registerInputStreamSupplier(uri){opened++;java.io.ByteArrayInputStream(bytes)}
            val dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            assertNotNull(dialog)
            assertTrue(dialog.isShowing)
            assertEquals(0,opened)
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
            val panel=views(activity.window.decorView).filterIsInstance<LibraryPanel>().single()
            val deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30)
            var found=false
            while(System.nanoTime()<deadline){
                shadowOf(Looper.getMainLooper()).idle()
                found=views(panel).filterIsInstance<Button>().any{it.tag==id}
                if(found&&panel.importButton.isEnabled)break
                Thread.sleep(40)
            }
            assertTrue(found);assertTrue(opened>0)
            assertArrayEquals(bytes,FixtureStore.shelf.value.single{it.id==id}.file.readBytes())
        }finally{controller.pause().stop().destroy()}
    }
    @Test fun sortOptionsKeepMissingProgressLastAndPersist(){
        val controller=Robolectric.buildActivity(Activity::class.java).setup()
        try{
            val activity=controller.get()
            val panel=LibraryPanel(activity,{},{},{},{})
            activity.setContentView(panel)
            val entries=listOf(LibraryPanel.Entry("z","Zebra",percent=90,lastRead=300),LibraryPanel.Entry("a","Alpha",percent=null,lastRead=200),LibraryPanel.Entry("m","Middle",percent=30,lastRead=100))
            panel.books(entries,null)
            fun ids()=views(panel).filterIsInstance<Button>().mapNotNull{it.tag as? String}.filter{it in listOf("z","a","m")}.toList()
            assertEquals(listOf("z","a","m"),ids())
            panel.sortButton.performClick()
            val dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            dialog.listView.performItemClick(dialog.listView,1,1)
            assertEquals(listOf("a","m","z"),ids())
            panel.sortButton.performClick()
            val next=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            next.listView.performItemClick(next.listView,3,3)
            assertEquals(listOf("z","m","a"),ids())
            val recreated=LibraryPanel(activity,{},{},{},{})
            recreated.books(entries,null)
            assertEquals("Sort · Progress",recreated.sortButton.text.toString())
        }finally{controller.pause().stop().destroy()}
    }
    @Test fun pickerAcceptsUnknownTypeAndMultipleDocuments(){
        val picker=EpubDocumentPicker()
        val intent=picker.createIntent(RuntimeEnvironment.getApplication(),Unit)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT,intent.action);assertEquals("*/*",intent.type)
        assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE));assertTrue(intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE,false))
        assertFalse(intent.hasExtra(Intent.EXTRA_MIME_TYPES))
        val a=Uri.parse("content://test/one");val b=Uri.parse("content://test/two")
        val result=Intent().setData(a).apply{clipData=ClipData.newRawUri("book",a).apply{addItem(ClipData.Item(b))}}
        assertEquals(listOf(a,b),picker.parseResult(Activity.RESULT_OK,result))
        assertTrue(picker.parseResult(Activity.RESULT_CANCELED,result).isEmpty())
    }
    @Test fun actualMainActivityStartsShelfAndLaunchesSystemPicker(){
        val controller=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val activity=controller.get()
            val decor=activity.window.decorView
            val panel=views(decor).filterIsInstance<LibraryPanel>().single()
            val title=MainActivity::class.java.getDeclaredField("title").apply{isAccessible=true}.get(activity) as android.widget.TextView
            assertFalse(title.isClickable)
            assertFalse(title.performClick())
            assertTrue(views(decor).filterIsInstance<Button>().any{it.contentDescription=="Open table of contents"})
            assertEquals(View.VISIBLE,panel.visibility)
            assertTrue(panel.importButton.isShown)
            assertTrue(panel.importButton.performClick())
            shadowOf(Looper.getMainLooper()).idle()
            val launched=shadowOf(activity).nextStartedActivityForResult
            assertNotNull(launched)
            assertEquals(Intent.ACTION_OPEN_DOCUMENT,launched.intent.action)
            assertEquals("*/*",launched.intent.type)
            val source=java.io.File(java.io.File(System.getProperty("quiet.externalFixtures")).parentFile,"readium-probe/app/src/test/resources/quiet-pilot-a.epub")
            val original=source.readBytes()
            val expectedEdition=EpubArchive.hash(source.toPath())
            val uri=Uri.parse("content://quiet.synthetic/doc/epub-with-unknown-mime")
            shadowOf(activity.contentResolver).registerInputStreamSupplier(uri){java.io.ByteArrayInputStream(original)}
            shadowOf(activity).receiveResult(launched.intent,Activity.RESULT_OK,Intent().setData(uri))
            val until=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30)
            var found=false
            while(System.nanoTime()<until){
                shadowOf(Looper.getMainLooper()).idle()
                found=views(panel).filterIsInstance<Button>().any{it.tag==expectedEdition}
                if(found&&panel.importButton.isEnabled)break
                Thread.sleep(40)
            }
            assertTrue("The actual picker callback must import the book and make it visible in the shelf",found)
            val committed=FixtureStore.shelf.value.single{it.id==expectedEdition}
            assertEquals("A Quiet Passage",committed.title)
            assertArrayEquals(original,committed.file.readBytes())
            assertArrayEquals(original,source.readBytes())
            assertTrue(panel.importButton.isEnabled)
        }finally{controller.pause().stop().destroy()}
    }
}
