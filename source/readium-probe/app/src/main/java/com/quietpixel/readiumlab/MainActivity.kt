package com.quietpixel.readiumlab

import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextUtils
import android.text.Html
import android.view.Gravity
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.widget.PopupMenu
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.doAfterTextChanged
import android.view.MotionEvent
import android.view.KeyEvent
import android.view.accessibility.AccessibilityManager
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnNextLayout
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.commitNow
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.readium.r2.navigator.Decoration
import org.readium.r2.navigator.HyperlinkNavigator
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication

/** Local EPUB reader. Audio service owns playback even when this Activity dies. */
@OptIn(ExperimentalReadiumApi::class)
open class MainActivity:FragmentActivity() {
    private var publication:Publication?=null
    private var visual:EpubNavigatorFragment?=null
    private var port:NarrationService.Port?=null
    private var bound=false
    private var visible=false
    private var collector:Job?=null
    private var visualCollector:Job?=null
    private var pending:Job?=null
    private var userTicket=0L
    private data class StartRequest(val bookId:String,val anchor:Locator,val point:PageSpeechBoundary,val points:List<PageSpeechBoundary>,val move:Long)
    private var pendingStart:StartRequest?=null
    private var currentBookId:String?=null
    private var bookJob:Job?=null
    private var bookTicket=0L
    private data class DeferredBookOpen(val id:String,val preserveAudio:Boolean,val reveal:Boolean,val shelfTicket:Long)
    private var deferredBookOpen:DeferredBookOpen?=null
    private var importingJob:Job?=null
    private val picker=registerForActivityResult(EpubDocumentPicker()){uris->
        if(uris.isNotEmpty())importBooks(uris)
    }
    private val fallbackPicker=registerForActivityResult(ActivityResultContracts.GetMultipleContents()){uris->
        if(uris.isNotEmpty())importBooks(uris)
    }
    private var pendingProgressExport:ByteArray?=null
    private var pendingProgressImport:String?=null
    private var progressJob:Job?=null
    private val exportProgressPicker=registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri->
        val bytes=pendingProgressExport
        pendingProgressExport=null
        if(uri!=null&&bytes!=null)writeProgressFile(uri,bytes)
    }
    private val importProgressPicker=registerForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        val id=pendingProgressImport
        pendingProgressImport=null
        if(uri!=null&&id!=null)previewProgressFile(uri,id)
    }
    private var backupJob:Job?=null
    private var backupFile:java.io.File?=null
    private var backupImportPending=false
    private var backupPreview:LibraryBackup.Preview?=null
    private var backupDialog:AlertDialog?=null
    private val backupExportPicker=registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")){uri->
        val file=backupFile;backupFile=null
        if(file!=null){
            if(uri!=null)writeLibraryBackup(file,uri)else{file.parentFile?.deleteRecursively();libraryPanel.busy(false)}
        }
    }
    private val backupImportPicker=registerForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        backupImportPending=false
        if(uri!=null)previewLibraryBackup(uri)else libraryPanel.busy(false)
    }
    private var stopOnConnect=false
    private var mode=0
    private val pageKeyGate=PageKeyGate()
    private var activeSelectionMode:ActionMode?=null
    private var quietCanvas=false
    private var canvasGeneration=0L
    private var canvasJob:Job?=null
    private lateinit var canvasButton:Button
    private var follow=true
    private val followGesture=ReadAlongGesture()
    private val manualTurn=ManualReadAlongTurn()
    private var renderedPage:ManualReadAlongTurn.Page?=null
    private var manualSeekJob:Job?=null
    private var manualResumePending=false
    private var unresolvedManualPage:ManualReadAlongTurn.Page?=null
    private var pageProbeJob:Job?=null
    private var manualEpoch=0L
    private var pageSpeechPoints:List<PageSpeechBoundary> = emptyList()
    private var pageSpeechHref:String?=null
    private var lastFollowed:Pair<EpubNavigatorFragment,Locator>?=null
    private var silentPositionArmed=false
    private var audio=NarrationService.ViewState()
    private lateinit var root:LinearLayout
    private lateinit var reader:FrameLayout
    private lateinit var readingContent:FrameLayout
    private lateinit var libraryPanel:LibraryPanel
    private lateinit var contentsPanel:ContentsPanel
    private lateinit var readingToolbar:LinearLayout
    private lateinit var contentsButton:Button
    private var chapterCatalog=ChapterCatalog.Contents(emptyList(),false)
    private var contentsOpen=false
    private lateinit var searchPanel:BookSearchPanel
    private lateinit var bookmarkPanel:BookmarkPanel
    private lateinit var markButton:Button
    private var bookmarksOpen=false
    private var notesOpen=false
    private lateinit var annotationPanel:AnnotationPanel
    private var annotationJob:Job?=null
    private var annotations:List<Annotations.Mark> = emptyList()
    private var annotationBookId:String?=null
    private var libraryNotesJob:Job?=null
    private var libraryNotesDialog:AlertDialog?=null
    private var preparedLibraryNotes:NotebookExport.Result?=null
    private val libraryNotesPicker=registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")){uri->
        val prepared=preparedLibraryNotes;preparedLibraryNotes=null
        if(uri==null||prepared==null){
            libraryPanel.busy(false)
            if(uri!=null)libraryPanel.notice("Notebook preview expired. Review the selection again.")
        }else{
            libraryNotesJob=lifecycleScope.launch{
                try{
                    val verified=NotebookExport.write(applicationContext,uri,prepared)
                    libraryPanel.notice(if(verified)"Selected notebooks exported and verified." else "Notebook file written; its provider did not confirm the bytes.")
                }catch(e:CancellationException){throw e}catch(e:Exception){libraryPanel.notice("Notebook export failed. Original notes unchanged.")}
                finally{libraryPanel.busy(false)}
            }
        }
    }
    private var exportNotesBytes:ByteArray?=null
    private val notesExportPicker=registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")){uri->
        val data=exportNotesBytes;exportNotesBytes=null
        if(uri!=null&&data!=null)lifecycleScope.launch{
            val succeeded=withContext(Dispatchers.IO){runCatching{contentResolver.openOutputStream(uri,"w")?.use{it.write(data)}?:error("Output unavailable")}.isSuccess}
            if(notesOpen)annotationPanel.notice(if(succeeded)"Notebook exported." else "Could not export notebook.")
            else status.text=if(succeeded)"Notebook exported." else "Could not export notebook."
        }
    }
    private var bookmarkJob:Job?=null
    private var bookmarkVisibleAnchor:Pair<Locator?,Locator>?=null
    private lateinit var returnButton:Button
    private lateinit var locationButton:Button
    private lateinit var locationToolbar:LinearLayout
    private var positions:BookPositions?=null
    private var positionsJob:Job?=null
    private var readingExtent:ReadingExtent?=null
    private var readingExtentBook:String?=null
    private var readingExtentJob:Job?=null
    private var readingExtentChecked=false
    private var moveSequence=0L
    private var locationDialog:AlertDialog?=null
    private var destinationDialog:AlertDialog?=null
    private var destinationJob:Job?=null
    private var searchOpen=false
    private var searchJob:Job?=null
    private var searchTicket=0L
    private var searchHits:List<BookSearch.Hit> = emptyList()
    private val searchTraversal=SearchTraversal()
    private lateinit var searchRail:SearchResultRail
    private var detourJob:Job?=null
    private var linkJob:Job?=null
    private var linkDialog:AlertDialog?=null
    private val readingDetour=ReadingDetour()
    private var contentsBookTicket=-1L
    private var backConfirm:AlertDialog?=null
    private var shelfOpen=true
    private var shelfJob:Job?=null
    private var shelfDetailsJob:Job?=null
    private var editionDetailsJob:Job?=null
    private var editionDetailsDialog:AlertDialog?=null
    private var detailsTicket=0L
    private val shelfAuthors=mutableMapOf<String,String>()
    private val shelfThumbnails=ShelfCoverCache()
    private var shelfCoverRepairJob:Job?=null
    private val shelfLoaded=mutableSetOf<String>()
    private var libraryTicket=0L
    private var shareDialog:android.app.AlertDialog?=null
    private var visibilityJob:Job?=null
    private lateinit var status:TextView
    private lateinit var listening:TextView
    private lateinit var play:Button
    private lateinit var followButton:Button
    private lateinit var header:LinearLayout
    private lateinit var title:TextView
    private lateinit var modeButton:Button
    private lateinit var appearanceButton:Button
    private lateinit var menuButton:Button
    private lateinit var audioControls:LinearLayout
    private lateinit var narrationSettingsButton:Button
    private lateinit var sleepTimerButton:Button
    private lateinit var headerRule:View
    private lateinit var footerRule:View
    private lateinit var style:ReaderStyle
    private var appearanceOverrideId:String?=null
    private val chromeButtons=mutableListOf<Button>()
    private var appearanceJob:Job?=null
    private lateinit var planLink:ReaderPlanLink
    private lateinit var nanoLink:NanoReadingLink
    private lateinit var returning:ReturnPage
    private lateinit var reentryCue:TextView
    private var reentryJob:Job?=null
    private var cue:SourceResolver.Prior?=null
    private var cueStamp:ContextStamp?=null
    private val contextFence=ReadingContextFence()
    private data class ContextStamp(val ticket:ReadingContextFence.Ticket,val nav:EpubNavigatorFragment?,val cursor:Locator?,val audible:Locator?,val mode:Int)
    private fun stamp():ContextStamp?{
        val id=currentBookId?:return null
        return ContextStamp(contextFence.capture(id,bookTicket),visual,visual?.currentLocator?.value,
            if(mode==0)null else currentChapterCursor(),mode)
    }
    private fun still(stamp:ContextStamp?):Boolean{
        if(stamp==null||shelfOpen||contentsOpen||searchOpen||bookmarksOpen||notesOpen||!visible||isDestroyed||isFinishing||!contextFence.current(stamp.ticket,currentBookId,bookTicket)||
            stamp.nav!==visual||stamp.mode!=mode||stamp.cursor!=visual?.currentLocator?.value)return false
        return stamp.audible==(if(mode==0)null else currentChapterCursor())
    }
    private fun contextMoved(){
        bookmarkVisibleAnchor=null
        contextFence.moved()
        clearCue()
        reentryJob?.cancel()
        if(::status.isInitialized&&status.text.toString()=="Looking for related passages you marked…")status.text=""
    }
    private val reentryPrefs by lazy{getSharedPreferences("quiet-reentry",MODE_PRIVATE)}
    private val reentryGapMs=2L*60*60*1000

    private val connection=object:ServiceConnection {
        override fun onServiceConnected(name:ComponentName?,service:IBinder?) {
            val control=service as? NarrationService.Port ?: return
            port=control
            if(currentBookId!=null&&!shelfOpen)control.prewarmVoice()
            if(stopOnConnect){stopOnConnect=false;val id=control.state.value.bookId;returnToRead(id,control.stop())}
            pendingStart?.let { if(visible&&mode!=0&&it.bookId==currentBookId&&moveSequence==it.move)control.startAtVisible(it.bookId,it.anchor,it.point,it.points) }
            pendingStart=null
            collector?.cancel()
            collector=lifecycleScope.launch {
                control.state.collect {
                    if(mode!=0&&(audio.audible!=it.audible||audio.anchor!=it.anchor||audio.bookId!=it.bookId))contextMoved()
                    audio=it
                    val heard=it.audible;val open=publication
                    if(heard!=null&&open!=null&&it.bookId==currentBookId&&it.phase==NarrationService.Phase.PLAYING)returning.moved(open,heard,true)
                    val active=it.phase==NarrationService.Phase.PREPARING||it.phase==NarrationService.Phase.PLAYING||
                        it.phase==NarrationService.Phase.PAUSED&&it.anchor!=null
                    if(it.bookId!=null&&it.bookId!=currentBookId){
                        // A recreated Activity can rejoin the independently owned audio edition.
                        if(active&&bookJob?.isActive!=true&&FixtureStore.state.value.ready)
                            openBook(it.bookId,preserveAudio=true)
                        return@collect
                    }
                    if(active&&mode==0&&!stopOnConnect){mode=1;follow=true;silentPositionArmed=false}
                    if(it.audible!=null){listening.text=it.audible.text.highlight?:it.utterance;showAudible()}
                    else {lastFollowed=null;listening.text=it.detail}
                    if(mode!=0)status.text=when(it.phase){
                        NarrationService.Phase.PLAYING -> ""
                        NarrationService.Phase.PAUSED -> if(it.detail=="Paused")"" else it.detail
                        NarrationService.Phase.IDLE -> ""
                        else->it.detail
                    }
                    updateControls()
                }
            }
        }
        override fun onServiceDisconnected(name:ComponentName?) {
            collector?.cancel();collector=null;port=null
            audio=NarrationService.ViewState()
            if(mode!=0)status.text="Narration service disconnected."
            updateControls()
        }
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(null)
        planLink=ReaderPlanLink(this){dialogPaper()}
        nanoLink=NanoReadingLink(this){dialogPaper()}
        style=BookAppearance.global(this)
        root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        // Small always reachable controls; actual EPUB owns the screen. No permanent progress,
        // cards, badges, or large row of modes. Menu opens only on explicit tap.
        header=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(12),0,dp(4),0)}
        root.addView(header,LinearLayout.LayoutParams(-1,dp(48)))
        title=TextView(this).apply{text="Quiet Read";textSize=14f;gravity=Gravity.CENTER_VERTICAL;maxLines=1
            ellipsize=TextUtils.TruncateAt.END;typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)}
        compact(header,"Library","Open local library"){openLibrary()}
        // The title is deliberately not an action. Only the explicit Library control leaves the book.
        title.contentDescription="Book title"
        title.isClickable=false;title.isFocusable=false;title.gravity=Gravity.CENTER
        header.addView(title,LinearLayout.LayoutParams(0,-1,1f))
        // Contents is placed in the single reader toolbar below.
        headerRule=View(this);root.addView(headerRule,LinearLayout.LayoutParams(-1,dp(1)))
        returnButton=Button(this).apply{
            text="‹  Return to previous place";isAllCaps=false;minHeight=dp(48);setOnClickListener{returnFromDetour()}
        }
        chromeButtons.add(returnButton);root.addView(returnButton,LinearLayout.LayoutParams(-1,dp(48)))
        searchRail=SearchResultRail(this,{stepSearch(-1)},{openSearch()},{stepSearch(1)},{cancelSearch();updateControls()})
        root.addView(searchRail,LinearLayout.LayoutParams(-1,dp(48)))
        locationToolbar=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;setPadding(dp(6),0,dp(6),0)}
        root.addView(locationToolbar,LinearLayout.LayoutParams(-1,dp(48)))
        locationButton=compact(locationToolbar,"Location","Go to book location",weighted=true){openLocation()}
        compact(locationToolbar,"Search","Find a word or phrase in this book"){openSearch()}
        markButton=compact(locationToolbar,"Mark","Save or remove bookmark"){addBookmark()}
        markButton.setOnLongClickListener{openBookmarks();true}
        status=TextView(this).apply{text="Opening book…";textSize=13f;setPadding(dp(16),dp(5),dp(16),dp(5))
            doAfterTextChanged{
                contentDescription=it?.toString().orEmpty()
                visibility=if(shelfOpen||contentsOpen||searchOpen||bookmarksOpen||notesOpen||it.isNullOrBlank()||it.toString()=="Preparing offline narration…")View.GONE else View.VISIBLE
            }
            setOnClickListener{if(text.isNotBlank())dialogBuilder().setTitle("Reader status").setMessage(text).setPositiveButton("Close",null).show()}
        }
        status.accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
        // Reader status is overlaid instead of repaginating the book on every
        // preparation, pause or error status change.
        reentryCue=TextView(this).apply{
            text="Before your return point  ›";textSize=14f;gravity=Gravity.CENTER_VERTICAL
            minHeight=dp(48);setPadding(dp(16),0,dp(16),0);visibility=View.GONE
            contentDescription="Read a short excerpt before your saved place"
            setOnClickListener{
                val prior=cue;val currentStamp=cueStamp
                if(prior!=null&&still(currentStamp))showPrior(prior,currentStamp!!)
                clearCue()
            }
        }
        root.addView(reentryCue,LinearLayout.LayoutParams(-1,-2))
        reader=FrameLayout(this).apply{id=0x1234;fitsSystemWindows=false}
        readingContent=FrameLayout(this);readingContent.addView(reader,FrameLayout.LayoutParams(-1,-1))
        listening=TextView(this).apply{textSize=22f;gravity=Gravity.CENTER;visibility=View.GONE
            setPadding(dp(28),dp(24),dp(28),dp(24));maxLines=10;ellipsize=TextUtils.TruncateAt.END}
        readingContent.addView(listening,FrameLayout.LayoutParams(-1,-1))
        readingContent.addView(status,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        returning=ReturnPage(this,readingContent,nanoLink,{dialogPaper()}){handlePrimaryPlayback()}
        root.addView(readingContent,LinearLayout.LayoutParams(-1,0,1f))
        followButton=Button(this).apply{text="Follow audio";isAllCaps=false;minHeight=dp(48)
            contentDescription="Return to the passage being narrated";setOnClickListener{follow=true;lastFollowed=null;lifecycleScope.launch{showAudible()};updateControls()}}
        chromeButtons.add(followButton);root.addView(followButton,LinearLayout.LayoutParams(-1,dp(48)))
        footerRule=View(this);root.addView(footerRule,LinearLayout.LayoutParams(-1,dp(1)))
        // One fixed-height reader row. Changing from reading to audio never
        // changes the EPUB viewport height or reflows the selected page.
        readingToolbar=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;setPadding(dp(4),0,dp(4),0)}
        root.addView(readingToolbar,LinearLayout.LayoutParams(-1,dp(48)))
        compact(readingToolbar,"Library","Open local library"){openLibrary()}
        contentsButton=compact(readingToolbar,"Contents","Open table of contents"){openContents()}
        play=compact(readingToolbar,"Listen","Listen to book",weighted=true){handlePrimaryPlayback()}
        appearanceButton=compact(readingToolbar,"Aa","Reading appearance"){openAppearance()}
        menuButton=compact(readingToolbar,"⋮","Reader menu"){openMenu()}
        canvasButton=Button(this).apply{
            text="Show controls";contentDescription="Show reading controls";isAllCaps=false
            minHeight=dp(48);textSize=13f;visibility=View.GONE
            setOnClickListener{setQuietCanvas(false)}
        }
        chromeButtons.add(canvasButton)
        readingContent.addView(canvasButton,FrameLayout.LayoutParams(-2,dp(48),Gravity.BOTTOM or Gravity.END))
        // Keep legacy view objects for state/accessibility styling, but not in
        // the permanent bar. Chapter nav, audio-only, speed etc. live in Menu.
        audioControls=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
        modeButton=compact(audioControls,"Listen","Switch reading and listening mode",weighted=true){
            when(mode){0->switch(1);1->switch(2);else->switch(1)}
        }
        narrationSettingsButton=compact(audioControls,"1.0×","Narration voice and speed",weighted=true){openNarrationSettings()}
        narrationSettingsButton.text=NarrationSettings.load(this).speedLabel
        sleepTimerButton=Button(this).apply{
            text="Sleep timer active · change";contentDescription="Sleep timer active. Change or turn off."
            isAllCaps=false;minHeight=dp(48);setOnClickListener{openSleepTimer()};visibility=View.GONE
        }
        chromeButtons.add(sleepTimerButton);root.addView(sleepTimerButton,LinearLayout.LayoutParams(-1,dp(48)))
        libraryPanel=LibraryPanel(this,{id->selectFromShelf(id)},{chooseFiles()},{resumeShelfBook()},{openLibrary()},{entry,hide->changeShelfVisibility(entry,hide)},{openLibraryBackup()},{entry->organizeShelfEntry(entry)},{openLibraryNotes()},{ids->shelfViewportChanged(ids)})
        root.addView(libraryPanel,LinearLayout.LayoutParams(-1,0,1f))
        contentsPanel=ContentsPanel(this,{closeContents()},{index->
            if(contentsOpen&&contentsBookTicket==bookTicket)chapterCatalog.entries.getOrNull(index)?.let{navigateDetour(it.locator)}
        },{openBookmarks()})
        root.addView(contentsPanel,LinearLayout.LayoutParams(-1,0,1f))
        searchPanel=BookSearchPanel(this,{closeSearch()},{performSearch(it)},{index->
            if(searchOpen)jumpSearch(index)
        })
        root.addView(searchPanel,LinearLayout.LayoutParams(-1,0,1f))
        bookmarkPanel=BookmarkPanel(this,{closeBookmarks()},{markId->
            val id=currentBookId
            if(bookmarksOpen&&id!=null)FixtureStore.snapshot(id)?.marks?.firstOrNull{it.id==markId}?.let{navigateDetour(it.locator)}
        },{markId->confirmRemoveBookmark(markId)})
        root.addView(bookmarkPanel,LinearLayout.LayoutParams(-1,0,1f))
        annotationPanel=AnnotationPanel(this,{closeAnnotations()},{exportNotebook()},{id->
            if(notesOpen)annotations.firstOrNull{it.id==id}?.let{navigateDetour(it.locator)}
        },{id->editAnnotation(id)},{id->removeAnnotation(id)})
        root.addView(annotationPanel,LinearLayout.LayoutParams(-1,0,1f))
        ViewCompat.setOnApplyWindowInsetsListener(root){v,i->
            val bars=i.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left,bars.top,bars.right,bars.bottom);WindowInsetsCompat.CONSUMED
        }
        setContentView(root)
        // The decor must exist before querying its WindowInsetsController, including older Android.
        applyChrome()
        ViewCompat.requestApplyInsets(root)
        updateControls()
        onBackPressedDispatcher.addCallback(this,object:androidx.activity.OnBackPressedCallback(true){
            override fun handleOnBackPressed(){
                when{
                    notesOpen->closeAnnotations()
                    bookmarksOpen->closeBookmarks()
                    searchOpen->closeSearch()
                    contentsOpen->closeContents()
                    quietCanvas->setQuietCanvas(false)
                    !shelfOpen->confirmLibraryReturn()
                    else->{isEnabled=false;onBackPressedDispatcher.onBackPressed();isEnabled=true}
                }
            }
        })
        val wantsReader=!SharedEpub.isShare(intent)&&(intent.action==ContinueReadingPortal.ACTION||
            !getSharedPreferences("quiet-library",MODE_PRIVATE).getBoolean("shelf-open",true))
        openLibrary(persist=false)
        val launchShelfTicket=libraryTicket
        val launchNotice=libraryPanel.noticeTicket()
        lifecycleScope.launch{
            try{
                FixtureStore.ensure(applicationContext)
                val active=port?.state?.value
                val id=active?.bookId?.takeIf{active.phase in listOf(NarrationService.Phase.PREPARING,NarrationService.Phase.PLAYING,NarrationService.Phase.PAUSED)}
                    ?:FixtureStore.state.value.bookId
                if(id!=null&&wantsReader&&(active?.bookId==id||id !in ShelfVisibility.hidden(this@MainActivity))&&launchShelfTicket==libraryTicket&&importingJob?.isActive!=true){
                    openBook(id,preserveAudio=active?.bookId==id,reveal=true)
                }
            }catch(e:CancellationException){throw e}catch(e:Exception){
                if(shelfOpen&&!isDestroyed&&launchShelfTicket==libraryTicket)
                    libraryPanel.noticeIfCurrent(launchNotice,"Could not open local library. Refresh to try again.",true)
            }
        }
        if(SharedEpub.isShare(intent))offerSharedEpub(intent)
        lifecycleScope.launch{
            FixtureStore.state.collectLatest {
                if(it.bookId==currentBookId){if(it.error!=null)status.text=it.error;updateBookmarkControl();if(bookmarksOpen)bookmarkPanel.show(it.marks)}
            }
        }
    }
    override fun onNewIntent(intent:Intent){
        super.onNewIntent(intent);setIntent(intent)
        if(SharedEpub.isShare(intent)){offerSharedEpub(intent);return}
        if(intent.action==ContinueReadingPortal.ACTION){
            val id=currentBookId?:FixtureStore.state.value.bookId
            if(id!=null&&id !in ShelfVisibility.hidden(this)){
                if(visual!=null)showReader() else selectFromShelf(id)
            }else openLibrary()
        }
    }
    override fun onStart(){
        super.onStart();visible=true
        nanoLink.restore()
        // Display-only work resumes from already hydrated metadata. Reset the last
        // viewport even when the screen returns without a new layout/scroll event.
        if(shelfOpen){
            refreshShelfRows()
            libraryPanel.refreshViewport()
        }
        val reentryId=currentBookId
        val reentryPub=publication
        if(reentryId!=null&&reentryPub!=null)prepareCue(reentryId,reentryPub,FixtureStore.snapshot(reentryId)?.locator,bookTicket)
        val intent=Intent(this,NarrationService::class.java).setAction(NarrationService.ACTION_BIND)
        bound=bindService(intent,connection,Context.BIND_AUTO_CREATE)
        if(!bound)status.text="Cannot connect to narration service."
    }
    override fun onResumeFragments(){
        super.onResumeFragments()
        // A stopped Activity must not commit its FragmentManager state or select a
        // half-opened edition. Retry only the still-current request on return.
        val request=deferredBookOpen?:return
        if(!canInstallBook())return
        deferredBookOpen=null
        if(request.reveal&&request.shelfTicket!=libraryTicket)return
        if(request.preserveAudio&&!request.reveal&&port?.state?.value?.bookId!=request.id)
            return // the service collector will rejoin its actual current edition
        openBook(request.id,request.preserveAudio,request.reveal)
    }
    override fun onStop(){
        if(::nanoLink.isInitialized)nanoLink.onStop()
        if(::returning.isInitialized)returning.stop()
        // Finish a known silent reading checkpoint before the debounced collector or old
        // Activity is stopped. Never capture an in-flight detour/reflow or live narration.
        if(detourJob?.isActive!=true&&appearanceJob?.isActive!=true&&canvasJob?.isActive!=true&&bookJob?.isActive!=true)
            checkpointReaderBeforeOverlay()
        // Deliberately do not stop/pause audio. The foreground service outlives this screen.
        currentBookId?.let{reentryPrefs.edit().putLong(it,System.currentTimeMillis()).apply()}
        contextMoved()
        pageKeyGate.clear();activeSelectionMode=null
        cancelCanvasMove();appearanceJob?.cancel();appearanceJob=null;++moveSequence;detourJob?.cancel();detourJob=null;closeDestinations()
        visible=false;lastFollowed=null;followGesture.cancel();cancelManualTurn();stopShelfDisplay()
        ++userTicket;pending?.cancel();pending=null;pendingStart=null
        collector?.cancel();collector=null
        port?.cancelVoicePrewarm()
        if(bound){unbindService(connection);bound=false}
        port=null
        super.onStop()
    }
    override fun onDestroy(){
        libraryNotesJob?.cancel();preparedLibraryNotes=null;libraryNotesDialog?.dismiss();libraryNotesDialog=null
        closeDestinations();editionDetailsJob?.cancel();editionDetailsDialog?.dismiss();editionDetailsDialog=null;linkJob?.cancel();linkDialog?.dismiss();linkDialog=null;detourJob?.cancel();backupJob?.cancel();backupDialog?.dismiss();backupPreview?.close();backupFile?.parentFile?.deleteRecursively()
        searchJob?.cancel();positionsJob?.cancel();readingExtentJob?.cancel();shelfDetailsJob?.cancel();shelfCoverRepairJob?.cancel();bookmarkJob?.cancel();annotationJob?.cancel();locationDialog?.dismiss();shareDialog?.dismiss();shareDialog=null;visibilityJob?.cancel();backConfirm?.dismiss();backConfirm=null
        cancelCanvasMove();visualCollector?.cancel();bookJob?.cancel();appearanceJob?.cancel();reentryJob?.cancel();shelfJob?.cancel()
        planLink.close()
        if(::returning.isInitialized)returning.close()
        nanoLink.close()
        super.onDestroy()
        publication?.close()
    }
    private fun shortChrome()=resources.configuration.screenHeightDp in 1..439
    private fun tightChrome()=resources.configuration.screenWidthDp<360||resources.configuration.fontScale>=1.35f
    private fun dp(value:Int)=Math.round(value*resources.displayMetrics.density)
    private fun compact(parent:LinearLayout,label:String,description:String,weighted:Boolean=false,action:()->Unit):Button=
        Button(this).apply{
            text=label;contentDescription=description;isAllCaps=false;textSize=14f
            minHeight=dp(48);minWidth=dp(48);minimumWidth=dp(48);minimumHeight=dp(48)
            maxLines=1;ellipsize=TextUtils.TruncateAt.END;setPadding(dp(8),0,dp(8),0)
            setOnClickListener{action()};chromeButtons.add(this)
            parent.addView(this,if(weighted)LinearLayout.LayoutParams(0,-1,1f) else LinearLayout.LayoutParams(-2,-1))
        }
    private fun applyChrome(){
        val palette=style.paper()
        // Window-only brightness. Never change the Pixel's system brightness settings.
        val attributes=window.attributes
        attributes.screenBrightness=if(style.brightnessPercent()==0)android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else style.brightnessPercent()/100f
        window.attributes=attributes
        if(::libraryPanel.isInitialized)libraryPanel.appearance(palette)
        if(::contentsPanel.isInitialized)contentsPanel.appearance(palette)
        if(::searchPanel.isInitialized)searchPanel.appearance(palette)
        if(::searchRail.isInitialized)searchRail.appearance(palette)
        if(::bookmarkPanel.isInitialized)bookmarkPanel.appearance(palette)
        if(::annotationPanel.isInitialized)annotationPanel.appearance(palette)
        root.setBackgroundColor(palette.back);reader.setBackgroundColor(palette.back)
        header.setBackgroundColor(palette.back);readingToolbar.setBackgroundColor(palette.back);audioControls.setBackgroundColor(palette.back)
        title.setTextColor(palette.ink);status.setTextColor(palette.muted);status.setBackgroundColor(palette.back);listening.setTextColor(palette.ink)
        if(::reentryCue.isInitialized)reentryCue.setTextColor(palette.ink)
        if(::returning.isInitialized)returning.appearance()
        headerRule.setBackgroundColor(palette.rule);footerRule.setBackgroundColor(palette.rule)
        chromeButtons.forEach{
            it.setTextColor(palette.ink)
            val ripple=android.content.res.ColorStateList.valueOf(if(palette==ReaderStyle.Paper.NIGHT)0x33ffffff else 0x22000000)
            it.background=android.graphics.drawable.RippleDrawable(ripple,null,android.graphics.drawable.ColorDrawable(Color.WHITE))
        }
        if(::canvasButton.isInitialized)canvasButton.setTextColor(palette.muted)
        WindowInsetsControllerCompat(window,root).apply{
            isAppearanceLightStatusBars=palette!=ReaderStyle.Paper.NIGHT
            isAppearanceLightNavigationBars=palette!=ReaderStyle.Paper.NIGHT
        }
        val font=when(style.face()){
            ReaderStyle.Face.LITERATA->"fonts/Literata.ttf"
            ReaderStyle.Face.GARAMOND->"fonts/EBGaramond.ttf"
            ReaderStyle.Face.ATKINSON->"fonts/Atkinson.ttf"
            ReaderStyle.Face.PUBLISHER->null
        }
        listening.typeface=font?.let{runCatching{Typeface.createFromAsset(assets,it)}.getOrNull()}?:Typeface.SERIF
    }
    private fun openMenu(){
        PopupMenu(this,menuButton).apply{
            menu.add(0,16,0,"Table of contents")
            menu.add(0,17,1,"Find in book")
            menu.add(0,19,1,"Go to location")
            if(publication?.let{BookDestinations.hasAuthored(it)}==true)menu.add(0,25,1,"Landmarks & printed pages")
            if(currentBookId?.let{readingDetour.target(it)}!=null){
                menu.add(0,26,2,"Return to previous place")
                menu.add(0,18,2,"Keep this place")
            }
            if(mode==0){
                val traversal=searchTraversal.current(currentBookId)
                if(traversal?.selected!=null){
                    if(traversal.adjacent(-1)!=null)menu.add(0,27,1,"Previous search result")
                    if(traversal.adjacent(1)!=null)menu.add(0,28,1,"Next search result")
                    menu.add(0,29,1,"Close search results")
                }
            }
            if(mode==1&&!follow)menu.add(0,30,2,"Follow audio")
            menu.add(0,32,1,"Previous chapter")
            menu.add(0,33,1,"Next chapter")
            menu.add(0,34,2,"Previous sentence")
            menu.add(0,35,2,"Next sentence")
            menu.add(0,1,2,"Read")
            menu.add(0,2,3,"Read + listen")
            menu.add(0,3,4,"Listen only")
            menu.add(0,4,5,"Toggle bookmark")
            menu.add(0,5,6,"Bookmarks")
            menu.add(0,20,6,"Highlights & notes")
            menu.add(0,22,6,"Offline dictionary")
            menu.add(0,6,7,"Appearance")
            menu.add(0,31,7,"Volume buttons · "+if(VolumePageKeys.enabled(this@MainActivity))"page turns" else "normal volume")
            if(mode==0&&visual!=null)menu.add(0,24,7,"Quiet canvas · hide controls")
            if(publication!=null)menu.add(0,36,2,"Story so far")
            if(planLink.isInstalled())menu.add(0,9,8,"ChatGPT plan AI")
            menu.add(0,11,10,"Offline AI")
            menu.add(0,10,9,"Before this page")
            menu.add(0,12,11,"Remembered passages")
            menu.add(0,21,7,"Narration voice & speed")
            if(mode!=0)menu.add(0,23,8,"Sleep timer")
            // Still reachable for anyone who turned it on, so it can be turned off.
            if(RememberedSources.audioState(applicationContext).enabled)menu.add(0,13,12,"Narration memory")
            menu.add(0,14,13,"Add reading entrance")
            menu.add(0,15,14,"Export or restore progress")
            setOnMenuItemClickListener{
                when(it.itemId){1->switch(0);2->switch(1);3->switch(2);4->addBookmark();5->openBookmarks();6->openAppearance();16->openContents();17->openSearch();19->openLocation();25->openBookDestinations();26->returnFromDetour();27->stepSearch(-1);28->stepSearch(1);29->{cancelSearch();updateControls()};36->returning.storySoFar();30->{follow=true;lastFollowed=null;lifecycleScope.launch{showAudible()};updateControls()};31->openVolumePageKeys();32->stepChapter(-1);33->stepChapter(1);34->port?.previous();35->port?.next();20->openAnnotations();21->openNarrationSettings();22->openDictionary();23->openSleepTimer();24->setQuietCanvas(true);18->{readingDetour.clear();updateControls()};9->planLink.openSettings();10->manualPrior();11->nanoLink.openSettings();12->openRemembered();13->openNarrationMemory();14->openReadingEntrance();15->openProgressTransfer()}
                true
            };show()
        }
    }
    private fun dialogPaper()=if(::style.isInitialized)style.paper() else ReaderStyle.Paper.PAPER
    private fun dialogBuilder()=QuietDialogs.builder(this,dialogPaper())
    private fun selectionCallback(bookId:String)=object:ActionMode.Callback{
        override fun onCreateActionMode(action:ActionMode,menu:Menu):Boolean{
            if(currentBookId==bookId){activeSelectionMode=action;pageKeyGate.invalidate()}
            menu.add(0,0x4A18,0,"Highlight").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            menu.add(0,0x4A1A,1,"Define").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            menu.add(0,0x4A19,2,"Add note").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
            menu.add(0,0x4A14,0,"Remember passage").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
            menu.add(0,0x4A1B,1,"Who’s this?").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            if(nanoLink.canExplain()){
                menu.add(0,0x4A13,0,"Explain offline").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            }
            if(planLink.isInstalled())menu.add(0,0x4A12,1,"Explain with ChatGPT").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            return true
        }
        override fun onPrepareActionMode(action:ActionMode,menu:Menu)=false
        override fun onDestroyActionMode(action:ActionMode){if(activeSelectionMode===action)activeSelectionMode=null}
        override fun onActionItemClicked(action:ActionMode,item:MenuItem):Boolean{
            if(item.itemId !in setOf(0x4A12,0x4A13,0x4A14,0x4A15,0x4A16,0x4A17,0x4A18,0x4A19,0x4A1A,0x4A1B))return false // Leave native copy/selection behavior intact.
            val choice=item.itemId
            val nav=visual?:return true
            val edition=publication?:return true
            val ticket=bookTicket
            val selectionStamp=stamp()?:return true
            lifecycleScope.launch{
                val selection=nav.currentSelection()
                val quote=selection?.locator?.text?.highlight
                val href=selection?.locator?.href?.toString()?.substringBefore('#')
                action.finish()
                if(!still(selectionStamp)||bookTicket!=ticket||currentBookId!=bookId||visual!==nav||publication!==edition)return@launch
                if(quote.isNullOrBlank()||quote.length>5000||href==null||edition.readingOrder.none{it.href.toString().substringBefore('#')==href}){
                    status.text="Select a short passage in the book.";return@launch
                }
                // Lookup is only for the selected text, no source mutation or stored evidence.
                // Repeated words can still be defined without disambiguating their book positions.
                if(choice==0x4A1B){returning.who(quote);return@launch}
                if(choice==0x4A1A){
                    lookupDefinition(quote,selectionStamp)
                    return@launch
                }
                // Ordinary highlights/notes may span paragraphs, but do not broaden optional AI evidence.
                if(choice==0x4A18||choice==0x4A19){
                    val range=try{SourceResolver.selectedRange(bookId,edition,selection.locator)}
                        catch(e:CancellationException){throw e}catch(e:Exception){null}
                    if(!still(selectionStamp)||bookTicket!=ticket||currentBookId!=bookId||visual!==nav||publication!==edition)return@launch
                    if(range==null){status.text="Select an unambiguous passage in this section.";return@launch}
                    if(choice==0x4A18)saveAnnotation(bookId,edition,selection.locator,null,ticket)
                    else noteEditor("Add note",""){note->saveAnnotation(bookId,edition,selection.locator,note,ticket)}
                    return@launch
                }
                // Require an exact, unambiguous single-paragraph source match for optional AI.
                val span=try{SourceResolver.selected(bookId,edition,selection.locator)}
                    catch(e:CancellationException){throw e}catch(e:Exception){null}
                if(!still(selectionStamp)||bookTicket!=ticket||currentBookId!=bookId||visual!==nav||publication!==edition)return@launch
                if(span==null){status.text="Select one unambiguous passage within a paragraph.";return@launch}
                // No adjacent paragraph, book title or other highlights leave the reader.
                when(choice){
                    0x4A14->{
                        if(span.exactText.length<8){status.text="Select at least eight characters to remember.";return@launch}
                        try{RememberedSources.remember(applicationContext,span)
                            if(bookTicket==ticket&&currentBookId==bookId)status.text="Passage remembered locally."
                        }catch(e:CancellationException){throw e}
                        catch(e:EvidenceLedger.CapacityException){status.text="64 remembered passages in this book. Remove a mark first; none were erased."}
                        catch(e:Exception){status.text="Could not save this passage; existing marks preserved."}
                    }
                    0x4A15->showRelated(span,selectionStamp)
                    0x4A13->nanoLink.explain(span.exactText){still(selectionStamp)}
                    0x4A16->nanoLink.reflect(span.exactText){still(selectionStamp)}
                    0x4A17->showEarlier(span,selectionStamp)
                    else->planLink.explain(span.exactText){still(selectionStamp)}
                }
            }
            return true
        }
    }
    private fun openRemembered(){
        val id=currentBookId?:return
        val pub=publication?:return
        val ticket=bookTicket
        lifecycleScope.launch{
            try{
                val marks=RememberedSources.current(applicationContext,id)
                val verified=SourceResolver.reconstructMany(id,pub,marks.asReversed())
                if(bookTicket!=ticket||publication!==pub||isDestroyed)return@launch
                val labels=verified.map{(if(it.receipt().proof()==EvidenceLedger.Proof.USER_MARKED)"Marked · " else "Played through · ")+it.text().take(160)}
                val builder=dialogBuilder().setTitle("Remembered in this book")
                if(labels.isEmpty())builder.setMessage("Select a passage and choose Remember passage to keep a local source receipt. No background reading tracker is used.")
                else builder.setItems(labels.toTypedArray()){_,index->
                    if(bookTicket==ticket&&currentBookId==id)dialogBuilder()
                        .setTitle(if(verified[index].receipt().proof()==EvidenceLedger.Proof.USER_MARKED)"Your marked passage" else "Played-through passage").setMessage(verified[index].text())
                        .setPositiveButton("Back to text",null)
                        .setNeutralButton("Forget passage"){_,_->
                            val receipt=verified[index].receipt()
                            dialogBuilder().setTitle("Forget this passage?")
                                .setMessage("Remove only this remembered receipt. The book and bookmarks stay intact.")
                                .setPositiveButton("Forget"){_,_->lifecycleScope.launch{
                                    try{RememberedSources.forget(applicationContext,receipt)
                                        if(currentBookId==id)status.text="Passage forgotten."
                                    }catch(e:CancellationException){throw e}catch(e:Exception){status.text="Could not forget the passage."}
                                }}.setNegativeButton("Cancel",null).show()
                        }.show()
                }
                builder.setPositiveButton("Close",null)
                if(marks.isNotEmpty())builder.setNeutralButton("Clear remembered"){_,_->
                    dialogBuilder().setTitle("Clear remembered passages?")
                        .setMessage("Remove marked and played-through receipts for this book. Bookmarks, position and original book stay intact.")
                        .setPositiveButton("Clear"){_,_->lifecycleScope.launch{
                            try{RememberedSources.clearCurrent(applicationContext,id)
                                if(currentBookId==id)status.text="Remembered passages cleared."
                            }catch(e:CancellationException){throw e}catch(e:Exception){status.text="Could not clear remembered passages."}
                        }}.setNegativeButton("Cancel",null).show()
                }
                builder.show()
            }catch(e:CancellationException){throw e}catch(e:Exception){status.text="Could not open remembered passages."}
        }
    }
    private fun openReadingEntrance(){
        val shortcut=ContinueReadingPortal.shortcutSupported(this)
        val widget=ContinueReadingPortal.widgetSupported(this)
        fun report(result:ContinueReadingPortal.Request){
            status.text=when(result){
                ContinueReadingPortal.Request.ASKED_LAUNCHER->"Launcher confirmation requested. You decide whether to add it."
                ContinueReadingPortal.Request.UNSUPPORTED->"Your launcher does not support this pin request. The Quiet Read app icon already resumes your book."
                ContinueReadingPortal.Request.NOT_ACCEPTED->"The launcher did not accept the request. Your reading place is unchanged."
            }
        }
        dialogBuilder().setTitle("One tap back into reading")
            .setMessage(if(shortcut||widget)"Both open your last book where you left it. “Show my next lines” puts the next sentence or two of the book on your home screen, where others can see it. The shortcut and plain widget show nothing about the book. Your launcher may ask for confirmation."
                else "Your current launcher does not support in-app pinning. The Quiet Read app icon already resumes your book. Keep it on your Quiet Home if desired.")
            .apply{
                if(widget)setNegativeButton("Show my next lines"){_,_->report(if(NextLines.request(this@MainActivity))ContinueReadingPortal.Request.ASKED_LAUNCHER else ContinueReadingPortal.Request.NOT_ACCEPTED)}
                if(shortcut)setPositiveButton("Pin shortcut"){_,_->report(ContinueReadingPortal.requestShortcut(this@MainActivity))}
                if(widget)setNeutralButton("Pin widget"){_,_->report(ContinueReadingPortal.requestWidget(this@MainActivity))}
                if(!widget)setNegativeButton("Back",null)
            }.show()
    }
    private fun openNarrationMemory(){
        val state=RememberedSources.audioState(applicationContext)
        val id=currentBookId
        dialogBuilder().setTitle("Remember completed narration")
            .setMessage(if(state.enabled)
                "Enabled. Quiet Read may keep private source coordinates when the audio device finishes an entire, exactly matched passage. It does not prove you heard or understood it. Explicit marks are never evicted by played passages. No text, listening duration, or timestamp is stored."
                else "Optional, off by default. If enabled, Quiet Read will remember only passages that actually finish device playback and match their exact source. No raw prose, listening timer, timestamps, or background AI. Earlier context can then show those passages when you ask.")
            .setPositiveButton(if(state.enabled)"Turn off" else "Enable"){_,_->
                RememberedSources.setAudioEnabled(applicationContext,!state.enabled)
                status.text=if(state.enabled)"Narration memory is off; previous records remain." else "Completed narration may now be remembered locally."
            }.setNegativeButton("Back",null)
            .apply{if(id!=null)setNeutralButton("Clear played in this book"){_,_->
                dialogBuilder().setTitle("Clear played-through passages?")
                    .setMessage("Only played-through receipts for this book will be removed. Your explicit marks and bookmarks stay intact. If narration memory is enabled, future completed playback may add new receipts.")
                    .setPositiveButton("Clear"){_,_->lifecycleScope.launch{
                        try{RememberedSources.clearPlayed(applicationContext,id)
                            if(currentBookId==id)status.text="Played-through receipts cleared."
                        }catch(e:CancellationException){throw e}catch(e:Exception){status.text="Could not clear played-through receipts."}
                    }}.setNegativeButton("Cancel",null).show()
            }}.show()
    }
    private suspend fun showEarlier(cursor:SourceResolver.Span,currentStamp:ContextStamp){
        val pub=publication?:return
        val id=cursor.bookId
        if(!still(currentStamp)||currentBookId!=id)return
        try{
            val receipts=RememberedSources.earlier(applicationContext,id,cursor)
            val verified=SourceResolver.reconstructMany(id,pub,receipts)
            if(!still(currentStamp)||currentBookId!=id||publication!==pub)return
            if(verified.isEmpty()){
                dialogBuilder().setTitle("Earlier remembered context")
                    .setMessage("No exact earlier marks or played-through receipts at this place. Nothing from later in the book is shown.")
                    .setPositiveButton("Back",null).show();return
            }
            val excerpts=verified.map{it.text()}
            val text=verified.mapIndexed{i,v->
                (i+1).toString()+". "+(if(v.receipt().proof()==EvidenceLedger.Proof.USER_MARKED)"Marked" else "Played through")+"\n"+v.text()
            }.joinToString("\n\n")
            dialogBuilder().setTitle("Earlier remembered context")
                .setMessage(text)
                .setPositiveButton("Continue reading",null)
                .apply{if(nanoLink.canExplain()&&NanoRecapPolicy.valid(excerpts))setNeutralButton("Recap offline"){_,_->
                    nanoLink.recap(excerpts){still(currentStamp)}
                }}.show()
        }catch(e:CancellationException){throw e}catch(e:Exception){if(still(currentStamp))status.text="No verified earlier context available."}
    }
    private suspend fun showRelated(span:SourceResolver.Span,currentStamp:ContextStamp){
        status.text="Looking for related passages you marked…"
        try{
            val related=RememberedSources.related(applicationContext,span.bookId,span.exactText)
            if(!still(currentStamp)||currentBookId!=span.bookId)return
            status.text=""
            if(related.isEmpty()){
                dialogBuilder().setTitle("Related marks").setMessage("No strong word overlap in the latest marks from up to eight other books. Nothing was sent to an AI.").setPositiveButton("Back",null).show()
                return
            }
            val list=related.map{it.title+" · reading section "+(it.source.receipt().start().spine()+1)+" · "+it.overlap.joinToString(", ")}
            dialogBuilder().setTitle("Possibly related marked passages")
                .setItems(list.toTypedArray()){_,i->
                    if(currentBookId==span.bookId&&still(currentStamp)){
                        val found=related[i]
                        val mayCompare=nanoLink.canExplain()&&NanoDialoguePolicy.canCompare(span.exactText,found.source.text())
                        val earlier=found.source.text()
                        dialogBuilder().setTitle(found.title)
                            .setMessage(if(mayCompare)"Earlier mark:\n"+earlier+"\n\nCurrent selection:\n"+span.exactText+"\n\nShared words: "+found.overlap.joinToString(", ")+"\nPossible connection, not a verified relation." else earlier+"\n\nShared words: "+found.overlap.joinToString(", ")+"\nPossible connection, not a verified relation.")
                            .setPositiveButton("Back to text",null)
                            .apply{if(mayCompare)setNeutralButton("Compare offline"){_,_->
                                nanoLink.compare(span.exactText,earlier){still(currentStamp)}
                            }}.show()
                    }
                }.setNegativeButton("Back",null).show()
        }catch(e:CancellationException){throw e}catch(e:Exception){if(still(currentStamp))status.text="Related marks unavailable; your books stay unchanged."}
    }
    private fun clearCue(){
        cue=null;cueStamp=null
        if(::reentryCue.isInitialized)reentryCue.visibility=View.GONE
    }
    /** Keep provenance/re-entry accessible from the menu, never as a second
     * persistent reading bar which changes the actual pagination. */
    private fun prepareCue(id:String,pub:Publication,locator:Locator?,ticket:Long){
        clearCue();reentryJob?.cancel()
        returning.open(id,pub,if(dictionaryLanguage()==OfflineDictionary.Language.SPANISH)"es" else "en")
        if(shelfOpen||contentsOpen||searchOpen||bookmarksOpen||notesOpen||!visible)return
        // Consume the time away once, so moving between library and page does not bring the card back.
        val now=System.currentTimeMillis();val left=reentryPrefs.getLong(id,0L)
        val gap=if(left in 1..now)now-left else 0L
        if(gap<ReturnPage.LINES_AFTER&&returning.companion?.place!=null)return
        reentryPrefs.edit().putLong(id,now).apply()
        val nav=visual
        returning.arrive(pub,locator,gap){nav?.takeIf{visual===it&&bookTicket==ticket}?.let{exactVisible(it)}}
    }
    /** The first whole word on the page with its surrounding words, keeping page progression too.
     * A paragraph that began on an earlier page would otherwise reopen on that earlier page. */
    private suspend fun exactVisible(v:EpubNavigatorFragment):Locator?{
        val before=v.currentLocator.value
        val point=(kotlinx.coroutines.withTimeoutOrNull(900){PageSpeechProbe.currentResult(v,renderedPage?.index?:0)} as? PageSpeechProbe.CurrentResult.Found)?.points?.firstOrNull()?:return null
        val base=v.currentLocator.value
        if(base!=before||point.selector.isBlank())return null
        val at=base.locations
        val (words,rest)=StoryText.phrase(point.quote,point.after)
        // A progression of 1 would send the narration iterator to the end of the section.
        return base.copy(text=Locator.Text(before=point.before,highlight=words,after=rest),
            locations=at.copy(fragments=emptyList(),progression=at.progression?.takeIf{it<0.999},otherLocations=at.otherLocations+("cssSelector" to point.selector)))
    }
    /** The saved place, if it already describes the page on screen exactly. */
    private fun settledAnchor(v:EpubNavigatorFragment?):Locator?{
        val now=v?.currentLocator?.value?:return null
        val saved=currentBookId?.let{FixtureStore.snapshot(it)?.locator}?:return null
        return saved.takeIf{it.href==now.href&&it.locations.progression!=null&&it.locations.progression==now.locations.progression&&!it.text.highlight.isNullOrBlank()}
    }
    private fun manualPrior(){
        val pub=publication?:return
        val id=currentBookId?:return
        val v=visual?:return
        val ticket=bookTicket
        val currentStamp=stamp()?:return
        lifecycleScope.launch{
            val anchor=if(mode==0)ReaderAnchor.probe{v.firstVisibleElementLocator()}?:FixtureStore.snapshot(id)?.locator else audio.audible?:audio.anchor
            if(anchor==null||bookTicket!=ticket||!still(currentStamp))return@launch
            val result=try{SourceResolver.preceding(id,pub,anchor)}
                catch(e:CancellationException){throw e}catch(e:Exception){null}
            if(!still(currentStamp)||bookTicket!=ticket||publication!==pub||currentBookId!=id)return@launch
            if(result==null){status.text="No exact preceding excerpt available at this position.";return@launch}
            showPrior(result,currentStamp);clearCue()
        }
    }
    private fun showPrior(prior:SourceResolver.Prior,currentStamp:ContextStamp){
        if(prior.cursor.bookId!=currentBookId||!still(currentStamp))return
        // Local extractive context only: no claim that automatically displayed text was actually read.
        val d=dialogBuilder().setTitle("Immediately before this place")
            .setMessage(prior.before.exactText).setPositiveButton("Continue reading",null)
            .apply{if(nanoLink.canExplain()){
                setNeutralButton("Explain offline"){_,_->
                    nanoLink.explain(prior.before.exactText){still(currentStamp)}
                }
            }
                setNegativeButton("Earlier remembered"){_,_->lifecycleScope.launch{showEarlier(prior.cursor,currentStamp)}}
            }.create()
        d.show();d.getTextViewForMessage()?.apply{typeface=Typeface.create("serif",Typeface.NORMAL);textSize=18f;setLineSpacing(dp(3).toFloat(),1f)}
    }
    // Intercept authored links rather than letting WebView bypass the first-origin detour.
    // Plain note previews never move the page; only an explicit local, verified target can.
    private fun footnoteListener(bookId:String)=object:EpubNavigatorFragment.Listener{
        override fun shouldFollowInternalLink(link:Link,context:HyperlinkNavigator.LinkContext?):Boolean{
            if(bookId!=currentBookId||isDestroyed||isFinishing||detourJob?.isActive==true)return false
            val pub=publication?:return false
            val origin=stamp()?:return false
            if(!still(origin))return false
            val route=InternalLinkRoute.candidate(pub,link,origin.cursor?:currentChapterCursor())
            val preview=(context as? HyperlinkNavigator.FootnoteContext)?.let{AuthorNote.preview(it.noteContent)}
            if(preview!=null){
                linkDialog?.dismiss()
                val go:(()->Unit)?=route?.let{candidate->{followVerifiedLink(bookId,pub,origin,candidate)}}
                val dialog=AuthorNote.show(this@MainActivity,dialogPaper(),preview,go)
                linkDialog=dialog
                dialog.setOnDismissListener{if(linkDialog===dialog)linkDialog=null}
            }else if(route!=null)followVerifiedLink(bookId,pub,origin,route)
            else status.text="This reference is outside the book’s readable sections. Your place is unchanged."
            return false
        }
        override fun onExternalLinkActivated(url:AbsoluteUrl){
            if(bookId!=currentBookId||isDestroyed||isFinishing)return
            // Never automatically leave Quiet Read or activate a remote URL. Copy only on explicit action.
            val raw=url.toString()
            val address=raw.take(4096)
            val allowed=raw.length<=4096&&runCatching{java.net.URI(address).scheme?.lowercase() in listOf("http","https")}.getOrDefault(false)
            linkDialog?.dismiss()
            val dialog=dialogBuilder().setTitle("External reference").setMessage(address+if(raw.length>address.length)"…"else "")
                .setPositiveButton("Stay here",null)
                .apply{if(allowed)setNeutralButton("Copy address"){_,_->
                    (getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager)
                        ?.setPrimaryClip(android.content.ClipData.newPlainText("Book reference",address))
                }}.create()
            linkDialog=dialog;dialog.setOnDismissListener{if(linkDialog===dialog)linkDialog=null};dialog.show()
        }
    }
    private fun followVerifiedLink(id:String,pub:Publication,origin:ContextStamp,route:InternalLinkRoute.Candidate){
        if(!still(origin)||publication!==pub||currentBookId!=id){if(currentBookId==id&&!shelfOpen)status.text="Reading position changed. Tap the reference again.";return}
        linkJob?.cancel()
        linkJob=lifecycleScope.launch{
            val target=try{InternalLinkRoute.verify(pub,route)}catch(e:CancellationException){throw e}catch(e:Exception){null}
            if(!still(origin)||publication!==pub||currentBookId!=id)return@launch
            if(target==null){status.text="The reference target could not be verified. Your place is unchanged.";return@launch}
            navigateDetour(target)
        }
    }
    private fun AlertDialog.getTextViewForMessage():TextView?=findViewById(android.R.id.message)

    private fun progressReady(id:String)=currentBookId==id&&mode==0&&visual!=null&&publication!=null&&
        bookJob?.isActive!=true&&pending?.isActive!=true&&pendingStart==null&&
        (port?.state?.value?:audio).phase !in listOf(NarrationService.Phase.PLAYING,NarrationService.Phase.PREPARING,NarrationService.Phase.PAUSED)
    private fun openProgressTransfer(){
        val id=currentBookId?:return
        if(!progressReady(id)){status.text="Return to silent reading before transferring progress.";return}
        if(progressJob?.isActive==true||pendingProgressExport!=null||pendingProgressImport!=null){status.text="A progress transfer is already underway.";return}
        dialogBuilder().setTitle("Reading progress")
            .setMessage("Export the current position and bookmarks for this exact EPUB. Your file may contain short book excerpts and bookmark labels; it is not encrypted. The book itself, AI, reading history and narration data are not included. Restore requires the same original EPUB.")
            .setPositiveButton("Export"){_,_->startProgressExport(id)}
            .setNeutralButton("Restore"){_,_->
                if(progressReady(id))try{
                    pendingProgressImport=id;importProgressPicker.launch(arrayOf("*/*"))
                }catch(e:Exception){pendingProgressImport=null;status.text="No document picker available."}
            }.setNegativeButton("Cancel",null).show()
    }
    private fun startProgressExport(id:String){
        val nav=visual?:return
        if(!progressReady(id))return
        val currentStamp=stamp()?:return
        progressJob=lifecycleScope.launch{
            try{
                val anchor=ReaderAnchor.probe{nav.firstVisibleElementLocator()}?:FixtureStore.snapshot(id)?.locator
                if(anchor==null||!still(currentStamp)||!progressReady(id)){status.text="Reading position changed. Try export again.";return@launch}
                FixtureStore.position(id,anchor)
                val state=requireNotNull(FixtureStore.snapshot(id))
                val bytes=withContext(Dispatchers.IO){ProgressAdapter.export(id,state)}
                if(!still(currentStamp)||!progressReady(id))return@launch
                pendingProgressExport=bytes
                exportProgressPicker.launch("Quiet-Reading-Progress.qrp")
            }catch(e:CancellationException){throw e}catch(e:Exception){pendingProgressExport=null;status.text="Could not prepare reading progress."}
        }
    }
    private fun writeProgressFile(uri:Uri,bytes:ByteArray){
        progressJob=lifecycleScope.launch{
            try{
                val verified=withContext(Dispatchers.IO){
                    require(uri.scheme=="content")
                    val output=contentResolver.openOutputStream(uri,"wt")?:error("Destination unavailable")
                    output.use{it.write(bytes);it.flush()}
                    runCatching{
                        contentResolver.openInputStream(uri)?.use{it.readNBytes(bytes.size+1).contentEquals(bytes)}==true
                    }.getOrDefault(false)
                }
                status.text=if(verified)"Reading progress exported and verified." else "Progress file written, but could not verify it. Keep the original app."
            }catch(e:CancellationException){throw e}catch(e:Exception){status.text="Progress export did not complete. Original library unchanged."}
        }
    }
    private fun previewProgressFile(uri:Uri,id:String){
        val pub=publication?:return
        val nav=visual?:return
        if(!progressReady(id)){status.text="Open the original EPUB in silent reading and try again.";return}
        val expected=FixtureStore.snapshot(id)?:return
        val ticket=bookTicket
        progressJob=lifecycleScope.launch{
            try{
                val incoming=withContext(Dispatchers.IO){
                    require(uri.scheme=="content")
                    val source=contentResolver.openInputStream(uri)?:error("Selected file unavailable")
                    source.use{ProgressAdapter.read(id,it)}
                }
                val preview=ProgressAdapter.preview(id,pub,expected,incoming,PortableProgress.CursorChoice.KEEP_LOCAL)
                if(bookTicket!=ticket||publication!==pub||visual!==nav||!progressReady(id)||
                    FixtureStore.snapshot(id)!=expected){status.text="Reading position changed. Restore preview again.";return@launch}
                val message=buildString{
                    append(preview.added);append(" new bookmarks · ");append(preview.identical);append(" already saved.\n\n")
                    if(expected.locator==null)append("There is no saved place in this edition yet. Restore the exported position and bookmarks. Nothing changes until you choose.")
                    else append("Existing bookmarks stay intact. Keep your current place or use the exported position. Nothing changes until you choose.")
                }
                dialogBuilder().setTitle("Restore this edition’s progress").setMessage(message)
                    .apply{
                        if(expected.locator==null)setPositiveButton("Restore exported place"){_,_->commitProgress(id,pub,nav,ticket,incoming,expected,PortableProgress.CursorChoice.USE_EXPORTED)}
                        else{
                            setPositiveButton("Keep current place"){_,_->commitProgress(id,pub,nav,ticket,incoming,expected,PortableProgress.CursorChoice.KEEP_LOCAL)}
                            setNeutralButton("Use exported place"){_,_->commitProgress(id,pub,nav,ticket,incoming,expected,PortableProgress.CursorChoice.USE_EXPORTED)}
                        }
                    }.setNegativeButton("Cancel",null).show()
            }catch(e:CancellationException){throw e}catch(e:Exception){status.text="Could not verify this progress file for the open EPUB. Nothing changed."}
        }
    }
    private fun commitProgress(id:String,pub:Publication,nav:EpubNavigatorFragment,ticket:Long,
                               incoming:PortableProgress.Snapshot,expected:FixtureStore.State,choice:PortableProgress.CursorChoice){
        if(bookTicket!=ticket||publication!==pub||visual!==nav||!progressReady(id)||FixtureStore.snapshot(id)!=expected){
            status.text="Reading position changed. Restore preview again.";return
        }
        progressJob=lifecycleScope.launch{
            val busy=dialogBuilder().setTitle("Saving verified progress").setMessage("Keeping your existing bookmarks…")
                .setCancelable(false).create()
            busy.show()
            try{
                val preview=ProgressAdapter.preview(id,pub,expected,incoming,choice)
                if(bookTicket!=ticket||publication!==pub||visual!==nav||!progressReady(id)||FixtureStore.snapshot(id)!=expected){
                    status.text="Reading position changed. Restore preview again.";return@launch
                }
                val result=FixtureStore.applyProgress(id,preview.expected,preview.cursor,preview.marks)
                if(visible&&!isDestroyed&&bookTicket==ticket&&visual===nav&&currentBookId==id&&mode==0){
                    contextMoved()
                    var reached=true
                    if(preview.cursorChanges&&!result.cursorSuperseded){
                        silentPositionArmed=false
                        reached=nav.go(preview.cursor,false)
                    }
                    status.text=if(!reached)"Progress saved, but the reader could not navigate to that position. Reopen the book."
                    else if(result.cursorSuperseded)"Bookmarks restored. A newer reading position was preserved."
                    else "Reading progress restored. "+preview.added+" bookmarks added."
                }
            }catch(e:CancellationException){throw e}catch(e:Exception){status.text="Could not restore progress. Existing journal retained."}
            finally{if(busy.isShowing)busy.dismiss()}
        }
    }
    private fun backupBusy()=backupJob?.isActive==true||backupFile!=null||backupImportPending||backupPreview!=null||
        libraryNotesJob?.isActive==true||preparedLibraryNotes!=null
    private fun libraryBackupReady()=shelfOpen&&mode==0&&bookJob?.isActive!=true&&importingJob?.isActive!=true&&
        progressJob?.isActive!=true&&visibilityJob?.isActive!=true&&annotationJob?.isActive!=true&&
        bookmarkJob?.isActive!=true&&appearanceJob?.isActive!=true&&pending?.isActive!=true&&pendingStart==null&&
        (port?.state?.value?:audio).phase !in listOf(NarrationService.Phase.PLAYING,NarrationService.Phase.PREPARING,NarrationService.Phase.PAUSED)
    private fun openLibraryNotes(){
        if(!libraryBackupReady()||backupBusy()){libraryPanel.notice("Stop narration or finish the current library operation before exporting notes.");return}
        val candidates=NotebookExport.editions(this)
        if(candidates.isEmpty()){libraryPanel.notice("No books available for notebook export.");return}
        val panel=NotebookExportPanel(this,NotebookExport.Selection(candidates),style.paper())
        val dlg=dialogBuilder().setTitle("Export selected notebooks").setView(panel)
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Review export"){_,_->startLibraryNotes(panel.selection())}.create()
        libraryNotesDialog=dlg
        dlg.setOnDismissListener{if(libraryNotesDialog===dlg)libraryNotesDialog=null}
        dlg.show()
        dlg.getButton(android.content.DialogInterface.BUTTON_POSITIVE).isEnabled=false
        panel.onSelectionChanged={has->if(dlg.isShowing)dlg.getButton(android.content.DialogInterface.BUTTON_POSITIVE).isEnabled=has}
    }
    private fun startLibraryNotes(selection:List<NotebookExport.Edition>){
        if(!libraryBackupReady()||backupBusy()||selection.isEmpty())return
        libraryPanel.busy(true)
        libraryNotesJob=lifecycleScope.launch{
            try{
                libraryPanel.notice("Preparing the selected local notebooks…")
                val result=NotebookExport.prepare(applicationContext,selection)
                if(!libraryBackupReady()||!visible||isDestroyed)return@launch
                preparedLibraryNotes=result
                var pickerLaunched=false
                val message="${result.selectedBooks} ${if(result.selectedBooks==1)"book" else "books"} selected; ${result.booksWithMarks} with saved entries. ${result.marks} ${if(result.marks==1)"highlight" else "highlights"} and ${result.notes} ${if(result.notes==1)"note" else "notes"}. Plain text is not encrypted. Only the selected saved quotes and notes will be exported; no book files or history."
                val dlg=dialogBuilder().setTitle("Review notebook export").setMessage(message)
                    .setNegativeButton("Cancel",null)
                    .setPositiveButton("Save text file"){_,_->
                        if(libraryBackupReady()&&preparedLibraryNotes===result){
                            try{pickerLaunched=true;libraryNotesPicker.launch("Quiet Read selected notebooks.txt")}
                            catch(e:Exception){pickerLaunched=false;preparedLibraryNotes=null;libraryPanel.busy(false);libraryPanel.notice("Document picker unavailable.")}
                        }
                    }.create()
                libraryNotesDialog=dlg
                dlg.setOnDismissListener{
                    if(libraryNotesDialog===dlg)libraryNotesDialog=null
                    if(!pickerLaunched&&preparedLibraryNotes===result){preparedLibraryNotes=null;libraryPanel.busy(false)}
                }
                dlg.show()
            }catch(e:CancellationException){throw e}catch(e:Exception){
                preparedLibraryNotes=null
                val known=listOf("Notebook is too large. Select fewer books.","Too many entries. Select fewer books.",
                    "No highlights or notes in the selected books.","Library selection changed. Review it again.")
                libraryPanel.notice(e.message?.takeIf{it in known}?: "Could not read all selected notebooks. No export was created; your notes are unchanged.")
            }finally{if(preparedLibraryNotes==null)libraryPanel.busy(false)}
        }
    }
    private fun openLibraryBackup(){
        if(!libraryBackupReady()||backupBusy()){libraryPanel.notice("Stop narration or wait for the current operation before backing up.");return}
        dialogBuilder().setTitle("Library backup").setMessage(
            "Keep a local copy of your books, reading places, bookmarks, highlights, notes and reading settings. Restore merges editions without replacing your existing data.")
            .setNegativeButton("Cancel",null).setPositiveButton("Export"){_,_->startLibraryBackup()}
            .setNeutralButton("Restore"){_,_->
                if(libraryBackupReady()&&!backupBusy()){
                    try{backupImportPending=true;libraryPanel.busy(true);backupImportPicker.launch(arrayOf("*/*"))}
                    catch(e:Exception){backupImportPending=false;libraryPanel.busy(false);libraryPanel.notice("Document picker unavailable.")}
                }
            }.show()
    }
    private fun startLibraryBackup(){
        if(!libraryBackupReady()||backupBusy())return
        libraryPanel.busy(true)
        backupJob=lifecycleScope.launch{
            try{
                libraryPanel.notice("Preparing a verified local backup…")
                val file=LibraryBackup.export(applicationContext)
                backupFile=file
                backupExportPicker.launch("Quiet-Read-backup.zip")
            }catch(e:CancellationException){throw e}catch(e:Exception){
                backupFile?.parentFile?.deleteRecursively();backupFile=null
                libraryPanel.notice("Backup could not be prepared. Your books are unchanged.",true)
            }finally{if(backupFile==null)libraryPanel.busy(false)}
        }
    }
    private fun writeLibraryBackup(file:java.io.File,uri:Uri){
        backupJob=lifecycleScope.launch{
            try{
                val verified=LibraryBackup.writeExport(applicationContext,file,uri)
                libraryPanel.notice(if(verified)"Library backup exported and verified." else "Backup written but could not be verified; retain the original library.")
            }catch(e:CancellationException){throw e}catch(e:Exception){libraryPanel.notice("Backup export failed. Original library unchanged.",true)}
            finally{file.parentFile?.deleteRecursively();libraryPanel.busy(false)}
        }
    }
    private fun previewLibraryBackup(uri:Uri){
        if(!libraryBackupReady()){libraryPanel.busy(false);libraryPanel.notice("Return to silent reading before restoring.");return}
        backupJob=lifecycleScope.launch{
            try{
                libraryPanel.notice("Checking the backup and original editions…")
                val preview=LibraryBackup.preview(applicationContext,uri);backupPreview=preview
                backupDialog=dialogBuilder().setTitle("Restore preview")
                    .setMessage("${preview.newBooks} new editions · ${preview.existingBooks} already here\n${preview.bookmarks} bookmarks · ${preview.notes} highlights and notes\n\nExisting books, reading places and edits win. Restore + settings also restores appearance for newly imported editions. No changes until you confirm.")
                    .setNegativeButton("Cancel",null)
                    .setPositiveButton("Restore"){_,_->commitLibraryBackup(preview,false)}
                    .setNeutralButton("Restore + settings"){_,_->commitLibraryBackup(preview,true)}
                    .setOnDismissListener{
                        if(backupPreview===preview){backupPreview=null;preview.close();libraryPanel.busy(false)}
                        backupDialog=null
                    }.create().also{it.show()}
            }catch(e:CancellationException){throw e}catch(e:Exception){
                backupPreview?.close();backupPreview=null;libraryPanel.notice("Backup rejected. Your library is unchanged.",true)
                libraryPanel.busy(false)
            }
        }
    }
    private fun commitLibraryBackup(preview:LibraryBackup.Preview,settings:Boolean){
        if(backupPreview!==preview||!libraryBackupReady())return
        backupPreview=null
        backupJob=lifecycleScope.launch{
            try{
                libraryPanel.notice("Restoring local editions…")
                val result=LibraryBackup.restore(applicationContext,preview,settings)
                if(result.settingsApplied){
                    libraryPanel.reloadSort()
                    val effective=BookAppearance.effective(this@MainActivity,currentBookId)
                    appearanceOverrideId=effective.overrideId
                    val changed=style!=effective.style
                    style=effective.style;applyChrome()
                    if(changed){
                        val id=currentBookId
                        visual?.submitPreferences(ReaderTypography.preferences(style))
                        id?.let{FixtureStore.snapshot(it)?.locator}?.let{visual?.go(it,false)}
                    }
                    narrationSettingsButton.text=NarrationSettings.load(this@MainActivity).speedLabel
                }
                refreshShelfRows()
                currentBookId?.let{id->visual?.let{nav->runCatching{paintAnnotations(nav,id)}}}
                libraryPanel.notice((listOf("${result.added} added · ${result.duplicates} existing · ${result.bookmarks} bookmarks and ${result.notes} highlights/notes restored")+
                    result.errors).joinToString("\n"),result.errors.isNotEmpty())
            }catch(e:CancellationException){throw e}catch(e:Exception){libraryPanel.notice("Restore did not finish. Existing books were preserved; retry the backup to merge any remaining items.",true)}
            finally{preview.close();libraryPanel.busy(false)}
        }
    }
    private fun chooseFiles(){
        if(backupBusy())return
        if(importingJob?.isActive==true){libraryPanel.notice("Import already underway.");return}
        if(!shelfOpen)openLibrary()
        ++libraryTicket // A deliberate import may not be obscured by startup reopening.
        // Providers sometimes classify EPUB as text, ZIP, octet-stream or unknown.
        // Let Android show all local documents; the archive validator enforces actual format.
        try{picker.launch(Unit)}
        catch(e:android.content.ActivityNotFoundException){
            try{fallbackPicker.launch("*/*")}
            catch(fallback:Exception){libraryPanel.notice("No Android file picker is available. Your library is unchanged.",true)}
        }
        catch(e:Exception){libraryPanel.notice("Android could not open the file picker. Refresh and try again.",true)}
    }
    private fun shelfPercent(id:String):Int?{
        val cursor=FixtureStore.snapshot(id)?.locator?:return null
        val exact=cursor.locations.totalProgression?.takeIf{it.isFinite()&&it in 0.0..1.0}
        val fallback=if(id==currentBookId)positions?.let{index->index.indexFor(cursor)?.let{index.target(it)?.locations?.totalProgression}} else null
        return (exact?:fallback)?.let{kotlin.math.round(it*100).toInt()}
    }
    private fun renderShelfRows(){
        val prefs=getSharedPreferences("quiet-library",MODE_PRIVATE)
        val hidden=ShelfVisibility.hidden(this)
        val books=FixtureStore.shelf.value
        val organization=ShelfOrganization.snapshot(applicationContext,books.map{it.id})
        val covers=shelfThumbnails.snapshot()
        val entries=books.map{
            LibraryPanel.Entry(it.id,it.title,it.sample,shelfAuthors[it.id].orEmpty(),shelfPercent(it.id),
                prefs.getLong("last-read-"+it.id,0L),covers[it.id],it.id in hidden&&!it.sample,organization[it.id]?:ShelfOrganization.State(),it.importedAt)
        }
        val active=currentBookId?:FixtureStore.state.value.bookId
        libraryPanel.books(entries,active,FixtureStore.shelf.value.any{it.id !in shelfLoaded})
        val resume=entries.firstOrNull{it.id==active&&it.lastRead>0&&!it.hidden}
        // A saved book can be resumed even after process restart, without a loaded WebView.
        libraryPanel.canResume(active !in hidden&&(resume!=null||visual!=null),resume?.title,resume?.percent)
    }
    private fun shelfDisplayActive()=visible&&shelfOpen&&!isDestroyed
    private fun shelfViewportChanged(ids:Set<String>){
        if(!shelfDisplayActive())return
        shelfThumbnails.viewport(ids)
        shelfCoverRepairJob?.cancel();shelfCoverRepairJob=null
        repairVisibleCovers()
    }
    private fun stopShelfCoverRepair(){
        shelfCoverRepairJob?.cancel();shelfCoverRepairJob=null
        shelfThumbnails.clearViewport()
        libraryPanel.resetViewport()
    }
    private fun stopShelfDisplay(){
        shelfDetailsJob?.cancel();shelfDetailsJob=null
        stopShelfCoverRepair()
    }
    private fun repairVisibleCovers(metadataComplete:Boolean=false){
        if(!shelfDisplayActive()||shelfCoverRepairJob?.isActive==true||
            (!metadataComplete&&shelfDetailsJob?.isActive==true))return
        val missing=shelfThumbnails.missing()
        if(missing.isEmpty())return
        shelfCoverRepairJob=lifecycleScope.launch{
            val owner=requireNotNull(coroutineContext[Job])
            for(id in missing){
                if(!shelfDisplayActive()||!owner.isActive)break
                if(FixtureStore.shelf.value.none{it.id==id})continue
                val cover=try{FixtureStore.shelfDetails(applicationContext,id).cover}
                    catch(e:CancellationException){throw e}catch(e:Exception){null}
                if(!shelfDisplayActive()||!owner.isActive)break
                if(shelfThumbnails.repair(id,cover))renderShelfRows()
            }
        }
    }
    private fun refreshShelfRows(){
        renderShelfRows()
        if(!shelfDisplayActive()||shelfDetailsJob?.isActive==true)return
        shelfDetailsJob=lifecycleScope.launch{
            val owner=requireNotNull(coroutineContext[Job])
            fun current()=shelfDisplayActive()&&owner.isActive
            val batch=ShelfHydrationBatch(::current,::renderShelfRows)
            try{
                while(current()){
                    val book=FixtureStore.shelf.value.firstOrNull{it.id !in shelfLoaded}?:break
                    val info=try{FixtureStore.shelfDetails(applicationContext,book.id)}
                        catch(e:CancellationException){throw e}
                        catch(e:Exception){null /* Title still available; never break the shelf. */}
                    // A canceled look-up must not mutate the new shelf or mark it loaded.
                    if(!current())break
                    if(info!=null){
                        shelfAuthors[book.id]=info.author
                        info.cover?.let{shelfThumbnails.record(book.id,it)}
                    }
                    shelfLoaded.add(book.id)
                    batch.changed()
                }
                if(current()){batch.finish();repairVisibleCovers(metadataComplete=true)}
            }finally{batch.cancel()}
        }
    }
    private fun resumeShelfBook(){
        if(backupBusy())return
        val id=currentBookId?:FixtureStore.state.value.bookId
        if(id==null||id in ShelfVisibility.hidden(this))return
        if(visual!=null&&currentBookId!=null)showReader()
        else selectFromShelf(id)
    }
    private fun canOrganize(id:String)=shelfOpen&&!backupBusy()&&importingJob?.isActive!=true&&
        FixtureStore.shelf.value.any{it.id==id&&!it.sample}
    private fun updateOrganization(id:String,action:(ShelfOrganization.State)->ShelfOrganization.State){
        if(!canOrganize(id))return
        try{
            val before=ShelfOrganization.get(applicationContext,id)
            ShelfOrganization.save(applicationContext,id,action(before))
            renderShelfRows()
            libraryPanel.notice("Library organization saved.")
        }catch(e:Exception){libraryPanel.notice(e.message?.take(160)?:"Library organization could not be saved.")}
    }
    private fun knownCollections():List<String> = ShelfOrganization.names(ShelfOrganization.snapshot(applicationContext,FixtureStore.shelf.value.map{it.id}).values)
    private fun organizeShelfEntry(entry:LibraryPanel.Entry){
        val id=entry.id
        if(!canOrganize(id))return
        editionDetailsJob?.cancel();++detailsTicket;editionDetailsDialog?.dismiss()
        val state=ShelfOrganization.get(applicationContext,id)
        val choices=arrayOf(if(state.favorite)"Remove from favorites" else "Add to favorites",
            "Reading status · "+state.status.label,"Choose collections (${state.collections.size})","Add new collection","Edition details")
        dialogBuilder().setTitle(entry.title.take(120)).setItems(choices){_,index->
            if(!canOrganize(id))return@setItems
            when(index){
                0->updateOrganization(id){it.copy(favorite=!it.favorite)}
                1->{
                    val states=ShelfOrganization.Status.values()
                    dialogBuilder().setTitle("Reading status").setSingleChoiceItems(states.map{it.label}.toTypedArray(),states.indexOf(state.status)){dialog,which->
                        dialog.dismiss();updateOrganization(id){it.copy(status=states[which])}
                    }.setNegativeButton("Cancel",null).show()
                }
                2->chooseCollections(id)
                3->createCollection(id)
                4->showEditionDetails(id)
            }
        }.setNegativeButton("Close",null).show()
    }
    private fun showEditionDetails(id:String){
        if(!shelfOpen||backupBusy()||FixtureStore.shelf.value.none{it.id==id})return
        editionDetailsJob?.cancel();editionDetailsDialog?.dismiss()
        val ticket=++detailsTicket
        libraryPanel.notice("Reading local edition information…")
        editionDetailsJob=lifecycleScope.launch{
            val info=try{FixtureStore.editionDetails(applicationContext,id)}
                catch(e:CancellationException){throw e}catch(e:Exception){null}
            if(ticket!=detailsTicket||!shelfOpen||isDestroyed||FixtureStore.shelf.value.none{it.id==id})return@launch
            if(info==null){libraryPanel.notice("Could not read this edition’s information. Its file is unchanged.",true);return@launch}
            libraryPanel.notice("Choose a book or import another EPUB.")
            val dialog=EditionDetails.show(this@MainActivity,dialogPaper(),info)
            editionDetailsDialog=dialog
            dialog.setOnDismissListener{if(editionDetailsDialog===dialog)editionDetailsDialog=null}
        }
    }
    private fun chooseCollections(id:String){
        if(!canOrganize(id))return
        val known=knownCollections()
        if(known.isEmpty()){
            dialogBuilder().setTitle("Collections").setMessage("Create a collection to organize this book.")
                .setPositiveButton("Create"){_,_->createCollection(id)}.setNegativeButton("Cancel",null).show();return
        }
        val state=ShelfOrganization.get(applicationContext,id)
        val selected=BooleanArray(known.size){i->state.collections.any{ShelfOrganization.key(it)==ShelfOrganization.key(known[i])}}
        dialogBuilder().setTitle("Collections").setMultiChoiceItems(known.toTypedArray(),selected){_,which,checked->selected[which]=checked}
            .setNegativeButton("Cancel",null).setPositiveButton("Save"){_,_->
                if(selected.count{it}>ShelfOrganization.MAX_COLLECTIONS)libraryPanel.notice("Choose at most ${ShelfOrganization.MAX_COLLECTIONS} collections per book.")
                else updateOrganization(id){it.copy(collections=known.filterIndexed{i,_->selected[i]})}
            }.show()
    }
    private fun createCollection(id:String){
        if(!canOrganize(id))return
        val input=android.widget.EditText(this).apply{
            hint="Collection name";isSingleLine=true;filters=arrayOf(android.text.InputFilter.LengthFilter(40))
            setTextColor(style.paper().ink);setHintTextColor(style.paper().muted)
        }
        dialogBuilder().setTitle("New collection").setView(input).setNegativeButton("Cancel",null)
            .setPositiveButton("Add"){_,_->updateOrganization(id){ShelfOrganization.withCollection(it,input.text.toString(),knownCollections())}}.show()
    }
    private fun changeShelfVisibility(entry:LibraryPanel.Entry,hide:Boolean){
        if(backupBusy())return
        if(entry.sample||!shelfOpen||visibilityJob?.isActive==true)return
        if(FixtureStore.shelf.value.none{it.id==entry.id&&!it.sample})return
        fun apply(){
            if(visibilityJob?.isActive==true)return
            visibilityJob=lifecycleScope.launch{
                try{
                    ShelfVisibility.set(applicationContext,entry.id,hide)
                    renderShelfRows()
                    libraryPanel.notice(if(hide)"Book hidden. Your copy, notes and reading progress are preserved." else "Book restored to your library.")
                }catch(e:CancellationException){throw e}catch(e:Exception){libraryPanel.notice("Could not change library visibility. Your book is unchanged.",true)}
                finally{visibilityJob=null}
            }
        }
        if(hide)dialogBuilder().setTitle("Hide this book?").setMessage(entry.title+"\n\nThis removes it from your visible library, not from your phone. Restore it any time from Hidden books. Notes and reading progress stay intact.")
            .setNegativeButton("Cancel",null).setPositiveButton("Hide"){_,_->apply()}.show()
        else apply()
    }
    private fun offerSharedEpub(intent:Intent){
        val items=SharedEpub.uris(intent)
        shareDialog?.dismiss();shareDialog=null
        // No repeated share prompt following an accepted or dismissed import on Activity recreation.
        setIntent(Intent(Intent.ACTION_MAIN))
        ++libraryTicket
        if(!shelfOpen)openLibrary()
        if(items.isEmpty()){libraryPanel.notice("Only EPUB files shared from a local content provider can be imported.");return}
        if(importingJob?.isActive==true){libraryPanel.notice("Import already underway. Share the other book after this finishes.");return}
        shareDialog=dialogBuilder().setTitle(if(items.size==1)"Import shared EPUB?" else "Import ${items.size} shared EPUBs?")
            .setMessage("Quiet Read will validate and copy the selected file"+if(items.size==1)" into your local library. The original is not changed." else "s into your local library. Originals are not changed.")
            .setNegativeButton("Cancel",null).setPositiveButton("Import"){_,_->importBooks(items)}.show()
    }
    private fun checkpointReaderBeforeOverlay(){
        cancelCanvasMove()
        if(shelfOpen||contentsOpen||searchOpen||bookmarksOpen||notesOpen||mode!=0||!silentPositionArmed)return
        val id=currentBookId?:return
        val cursor=visual?.currentLocator?.value?:return
        val old=FixtureStore.snapshot(id)?.locator
        // Keep a more precise saved anchor if it represents the same page position.
        if(old==null||old.href!=cursor.href||old.locations.progression!=cursor.locations.progression)
            FixtureStore.position(id,cursor)
    }
    private fun openLibrary(persist:Boolean=true){
        cancelCanvasMove();quietCanvas=false
        closeDestinations();++moveSequence;detourJob?.cancel();detourJob=null
        checkpointReaderBeforeOverlay()
        ++libraryTicket
        shelfOpen=true;contentsOpen=false;bookmarksOpen=false;notesOpen=false;cancelSearch()
        contextMoved()
        if(persist)getSharedPreferences("quiet-library",MODE_PRIVATE).edit().putBoolean("shelf-open",true).apply()
        updateControls()
        refreshShelfRows()
        if(shelfJob?.isActive==true)return
        libraryPanel.notice("Loading your books…")
        val discoveryNotice=libraryPanel.noticeTicket()
        shelfJob=lifecycleScope.launch{
            fun mayReport()=shelfOpen&&!isDestroyed&&importingJob?.isActive!=true
            try{
                FixtureStore.ensure(applicationContext)
                FixtureStore.refresh(applicationContext)
                refreshShelfRows()
                if(mayReport())libraryPanel.noticeIfCurrent(discoveryNotice,
                    if(FixtureStore.shelf.value.isEmpty())"Choose an EPUB from your files." else "Choose a book or import another EPUB.")
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                if(mayReport())libraryPanel.noticeIfCurrent(discoveryNotice,"Could not load the library. Your books have not been changed.",true)
            }
        }
    }
    private fun showReader(){
        if(visual==null||currentBookId==null)return
        ++detailsTicket;editionDetailsJob?.cancel();editionDetailsDialog?.dismiss()
        ++libraryTicket
        shelfOpen=false;contentsOpen=false;bookmarksOpen=false;notesOpen=false;cancelSearch();stopShelfDisplay()
        getSharedPreferences("quiet-library",MODE_PRIVATE).edit().putBoolean("shelf-open",false).apply()
        updateControls()
        refreshFollowOnReveal()
        port?.prewarmVoice()
        val id=currentBookId
        val pub=publication
        if(id!=null&&pub!=null)prepareCue(id,pub,FixtureStore.snapshot(id)?.locator,bookTicket)
    }
    private fun selectFromShelf(id:String){
        if(backupBusy())return
        if(id in ShelfVisibility.hidden(this)){libraryPanel.notice("Restore this hidden book before opening it.");return}
        ++libraryTicket
        libraryPanel.notice("Opening book…")
        openBook(id,reveal=true)
    }
    private fun importBooks(uris:List<Uri>){
        if(backupBusy()){libraryPanel.notice("Finish the library export first, then import EPUBs.");return}
        if(!shelfOpen)openLibrary()
        if(uris.size>20){libraryPanel.notice("Choose at most 20 EPUB files at a time.");return}
        if(importingJob?.isActive==true)return
        libraryPanel.importReport(null);libraryPanel.busy(true)
        importingJob=lifecycleScope.launch{
            try {
            val results=mutableListOf<ImportReport.Item>()
            for((index,uri) in uris.withIndex()){
                libraryPanel.notice("Importing "+(index+1)+" of "+uris.size+"…")
                val name=withContext(Dispatchers.IO){
                    runCatching{contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{c->
                        if(c.moveToFirst())c.getString(0)?.take(100) else null}}.getOrNull()?:"Selected file "+(index+1)
                }
                try{
                    val result=FixtureStore.import(applicationContext,uri)
                    val hidden=result.duplicate&&result.book.id in ShelfVisibility.hidden(applicationContext)
                    results.add(ImportReport.Item(name,result.book.title,if(result.duplicate)ImportReport.Status.DUPLICATE else ImportReport.Status.ADDED,
                        if(hidden)"This edition is hidden. Restore it from Hidden books." else null))
                }catch(e:CancellationException){throw e}
                catch(e:EpubArchive.ImportError){results.add(ImportReport.Item(name,null,ImportReport.Status.FAILED,e.message?:"Unsupported EPUB."))}
                catch(e:SecurityException){results.add(ImportReport.Item(name,null,ImportReport.Status.FAILED,"File provider did not grant access. Choose a local copy."))}
                catch(e:java.io.FileNotFoundException){results.add(ImportReport.Item(name,null,ImportReport.Status.FAILED,"Selected file is unavailable. Choose a downloaded copy."))}
                catch(e:Exception){results.add(ImportReport.Item(name,null,ImportReport.Status.FAILED,"Could not open as a supported EPUB. Original untouched."))}
            }
            // A compact inline result never obscures the actual shelf; details open only on tap.
            refreshShelfRows()
            libraryPanel.importReport(ImportReport(results.toList()))
            }finally{libraryPanel.busy(false)}
        }
    }
    private fun canInstallBook()=visible&&!isDestroyed&&!supportFragmentManager.isStateSaved
    private fun openBook(id:String,preserveAudio:Boolean=false,reveal:Boolean=false){
        val revealTicket=libraryTicket
        if(!canInstallBook()){
            if(!isDestroyed){
                ++bookTicket;bookJob?.cancel();bookJob=null
                deferredBookOpen=DeferredBookOpen(id,preserveAudio,reveal,revealTicket)
            }
            return
        }
        deferredBookOpen=null
        ++detailsTicket;editionDetailsJob?.cancel();editionDetailsDialog?.dismiss()
        shelfDetailsJob?.cancel();shelfDetailsJob=null
        if(id==currentBookId&&visual!=null){if(reveal)showReader();return}
        cancelManualTurn();renderedPage=null;pageSpeechPoints=emptyList();pageSpeechHref=null
        cancelCanvasMove();quietCanvas=false
        activeSelectionMode=null;pageKeyGate.invalidate()
        closeDestinations();++moveSequence;detourJob?.cancel();detourJob=null
        val previousId=currentBookId
        previousId?.let{reentryPrefs.edit().putLong(it,System.currentTimeMillis()).apply()}
        contextMoved()
        val oldVisual=visual
        val saveOldVisible=mode==0&&silentPositionArmed&&previousId!=null
        if(!preserveAudio){
            val control=port
            if(control==null&&audio.bookId!=null&&audio.phase!=NarrationService.Phase.IDLE){
                status.text="Reconnect to narration before switching books."
                if(shelfOpen)libraryPanel.notice(status.text.toString(),true)
                return
            }
            val oldAudioId=control?.state?.value?.bookId
            val anchor=control?.stop()
            if(oldAudioId!=null&&anchor!=null)FixtureStore.position(oldAudioId,anchor)
            audio=NarrationService.ViewState();mode=0
        }
        ++userTicket;pending?.cancel();pending=null;pendingStart=null
        appearanceJob?.cancel();silentPositionArmed=false
        linkJob?.cancel();linkDialog?.dismiss();linkDialog=null;cancelSearch();bookmarksOpen=false;notesOpen=false;annotationJob?.cancel();annotationBookId=null;annotations=emptyList();bookmarkVisibleAnchor=null;readingDetour.clear();positionsJob?.cancel();positions=null;readingExtentJob?.cancel();readingExtent=null;readingExtentBook=null;readingExtentChecked=false;locationDialog?.dismiss()
        val ticket=++bookTicket
        fun current()=ticket==bookTicket&&!isDestroyed&&(!reveal||revealTicket==libraryTicket)
        bookJob?.cancel()
        status.text="Opening book…"
        bookJob=lifecycleScope.launch{
            var newPublication:Publication?=null
            var adopted=false
            try{
                if(saveOldVisible&&previousId!=null&&oldVisual!=null){
                    val visibleAnchor=settledAnchor(oldVisual)?:ReaderAnchor.probe{oldVisual.firstVisibleElementLocator()}
                    if(ticket==bookTicket&&currentBookId==previousId&&visibleAnchor!=null)FixtureStore.position(previousId,visibleAnchor)
                }
                if(!current())return@launch
                val opened=FixtureStore.open(applicationContext,id)
                newPublication=opened
                if(!current())return@launch
                if(!canInstallBook()){
                    deferredBookOpen=DeferredBookOpen(id,preserveAudio,reveal,revealTicket)
                    if(shelfOpen)libraryPanel.notice("Book will open when you return.")
                    return@launch
                }
                val oldBook=publication
                val effective=BookAppearance.effective(this@MainActivity,id)
                val manager=supportFragmentManager
                val oldFactory=manager.fragmentFactory
                var installed:EpubNavigatorFragment?=null
                fun discardUnadopted(){
                    val orphan=installed
                    if(orphan!=null&&manager.findFragmentByTag("reader")===orphan){
                        // This is a temporary unselected fragment, not a saved reader.
                        // Only retire this instance; never remove a newer installation.
                        runCatching{manager.beginTransaction().remove(orphan).commitNowAllowingStateLoss()}
                        visual=null
                    }
                }
                val selection=try{
                    FixtureStore.adoptOpened(applicationContext,id,{current()&&canInstallBook()}){prepared->
                        val factory=EpubNavigatorFactory(opened).createFragmentFactory(
                            initialLocator=prepared.locator,initialPreferences=ReaderTypography.preferences(effective.style),
                            listener=footnoteListener(id),
                            paginationListener=object:EpubNavigatorFragment.PaginationListener{
                                override fun onPageChanged(pageIndex:Int,totalPages:Int,locator:Locator){
                                    if(currentBookId!=id||bookTicket!=ticket)return
                                    val page=ManualReadAlongTurn.Page(locator.href.toString().substringBefore('#'),pageIndex)
                                    renderedPage=page
                                    returning.pageTurned(page,silentPositionArmed)
                                    manualTurn.update(page)?.let{manualPageCommitted(it)}
                                    if(mode==1&&follow){
                                        schedulePageProbe(page)
                                        val target=audio.audible
                                        android.util.Log.d("QuietNarration","page event t="+android.os.SystemClock.elapsedRealtime()+
                                            " page="+pageIndex+"/"+totalPages+" sameResource="+(target?.href==locator.href))
                                    }
                                }
                                override fun onPageLoaded(){
                                    if(currentBookId==id&&bookTicket==ticket&&mode==1&&follow){
                                        renderedPage?.let{schedulePageProbe(it)}
                                        android.util.Log.d("QuietNarration","page loaded t="+android.os.SystemClock.elapsedRealtime())
                                    }
                                }
                            },configuration=ReaderTypography.configuration(selectionCallback(id)))
                        // Retain the exact native instance before committing so a
                        // failed transaction can retire only that temporary fragment.
                        val candidate=factory.instantiate(classLoader,EpubNavigatorFragment::class.java.name) as EpubNavigatorFragment
                        installed=candidate
                        visualCollector?.cancel()
                        manager.fragmentFactory=factory
                        manager.commitNow{replace(reader.id,candidate,"reader")}
                        check(manager.findFragmentByTag("reader")===candidate){"Reader fragment adoption failed."}
                        candidate
                    }
                }catch(e:Exception){
                    manager.fragmentFactory=oldFactory
                    discardUnadopted()
                    throw e
                }
                if(selection==null){
                    manager.fragmentFactory=oldFactory
                    // A synchronous fragment callback could retire the request during
                    // installation. No stale cursor/recency or resource ownership.
                    discardUnadopted()
                    if(current()&&!canInstallBook())deferredBookOpen=DeferredBookOpen(id,preserveAudio,reveal,revealTicket)
                    return@launch
                }
                val saved=selection.state
                visual=selection.native
                publication=opened;currentBookId=id;adopted=true
                if(reveal||!shelfOpen)port?.prewarmVoice()
                style=effective.style;appearanceOverrideId=effective.overrideId;applyChrome()
                refreshAnnotations()
                runCatching{oldBook?.close()}
                title.text=opened.metadata.title?:"Quiet Read"
                title.contentDescription=title.text
                chapterCatalog=runCatching{ChapterCatalog.read(opened)}.getOrDefault(ChapterCatalog.Contents(emptyList(),false))
                positionsJob=lifecycleScope.launch{
                    try{
                        val loaded=withContext(Dispatchers.IO){BookPositions.read(opened)}
                        if(ticket==bookTicket&&publication===opened){positions=loaded;updateLocation()}
                    }catch(e:CancellationException){throw e}catch(e:Exception){if(ticket==bookTicket)updateLocation()}
                }
                // Any previous contents sheet belongs to a different publication.
                contentsOpen=false
                val current=port?.state?.value
                if(current?.bookId==id&&current.phase in listOf(NarrationService.Phase.PREPARING,NarrationService.Phase.PLAYING,NarrationService.Phase.PAUSED)){
                    audio=current
                    if(mode==0)mode=1
                    follow=true
                    showAudible()
                }else{mode=0;audio=NarrationService.ViewState()}
                status.text=saved.error?:""
                refreshShelfRows()
                if(reveal&&revealTicket==libraryTicket)showReader() else updateControls()
                if(!shelfOpen&&!contentsOpen&&!searchOpen&&!bookmarksOpen&&!notesOpen)prepareCue(id,opened,saved.locator,ticket)
                if(previousId==null&&current?.bookId!=null&&current.bookId!=id&&current.phase in listOf(NarrationService.Phase.PREPARING,NarrationService.Phase.PLAYING,NarrationService.Phase.PAUSED)){
                    // On Activity recreation, audio ownership may connect during initial file open.
                    val audioBook=current.bookId
                    lifecycleScope.launch{
                        delay(50)
                        if(ticket==bookTicket&&port?.state?.value?.bookId==audioBook)openBook(audioBook,preserveAudio=true)
                    }
                }
                val v=visual!!
                visualCollector=lifecycleScope.launch{
                    var last=v.currentLocator.value
                    v.currentLocator.collectLatest{
                        updateLocation();updateBookmarkControl()
                        if(it!=last){
                            last=it
                            if(silentPositionArmed||mode!=0)contextMoved()
                            else{contextFence.moved();clearCue()}
                        }
                        if(shelfOpen||contentsOpen||searchOpen||bookmarksOpen||notesOpen||currentBookId!=id||visual!==v||mode!=0||!visible||!silentPositionArmed||stopOnConnect)return@collectLatest
                        delay(250)
                        if(shelfOpen||contentsOpen||searchOpen||bookmarksOpen||notesOpen||currentBookId!=id||visual!==v||mode!=0||!visible||!silentPositionArmed||stopOnConnect)return@collectLatest
                        val anchor=exactVisible(v)?:ReaderAnchor.probe{v.firstVisibleElementLocator()}?:it
                        if(!shelfOpen&&!contentsOpen&&!searchOpen&&!bookmarksOpen&&!notesOpen&&currentBookId==id&&visual===v&&mode==0&&visible&&silentPositionArmed&&!stopOnConnect){
                            if(anchor!=saved.locator){clearCue();reentryJob?.cancel()}
                            FixtureStore.position(id,anchor)
                            returning.moved(opened,anchor,false)
                        }
                    }
                }
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                if(current()){
                    status.text="Book could not open. Existing records preserved."
                    // The old visual may have lost its collector or been removed
                    // by an unsuccessful replace. Re-open the last good edition
                    // explicitly through the shelf, without touching its recency.
                    if(!adopted){
                        visual=null
                        if(!shelfOpen)openLibrary()
                    }
                    if(shelfOpen){refreshShelfRows();libraryPanel.notice(status.text.toString(),true)}
                }
            }finally{if(!adopted)runCatching{newPublication?.close()}}
        }
        updateControls()
    }
    private fun dictionaryLanguage()=if(publication?.metadata?.languages?.firstOrNull()?.substringBefore('-')?.equals("es",ignoreCase=true)==true)
        OfflineDictionary.Language.SPANISH else OfflineDictionary.Language.ENGLISH
    private fun openDictionary(){
        val input=android.widget.EditText(this).apply{hint="English or Spanish word";isSingleLine=true
            filters=arrayOf(android.text.InputFilter.LengthFilter(80));setTextColor(style.paper().ink);setHintTextColor(style.paper().muted)}
        val ticket=bookTicket
        dialogBuilder().setTitle("Offline dictionary").setView(input).setNegativeButton("Cancel",null)
            .setPositiveButton("English"){_,_->lifecycleScope.launch{if(ticket==bookTicket)lookupDefinition(input.text.toString(),null,OfflineDictionary.Language.ENGLISH)}}
            .setNeutralButton("Spanish"){_,_->lifecycleScope.launch{if(ticket==bookTicket)lookupDefinition(input.text.toString(),null,OfflineDictionary.Language.SPANISH)}}.show()
    }
    private suspend fun lookupDefinition(word:String,selectionStamp:ContextStamp?,language:OfflineDictionary.Language=dictionaryLanguage()){
        val ticket=bookTicket
        if(word.isBlank()||word.length>80){
            dialogBuilder().setTitle("Offline dictionary").setMessage("Select a word or short phrase, up to 80 characters.").setPositiveButton("Close",null).show()
            return
        }
        try{
            val result=OfflineDictionary.lookup(applicationContext,word,language)
            if(ticket!=bookTicket||isDestroyed||!visible||(selectionStamp!=null&&!still(selectionStamp)))return
            val alternate=if(language==OfflineDictionary.Language.ENGLISH)OfflineDictionary.Language.SPANISH else OfflineDictionary.Language.ENGLISH
            dialogBuilder().setTitle(result.query).setMessage(result.body()).setPositiveButton("Back to book",null)
                .setNeutralButton(if(alternate==OfflineDictionary.Language.SPANISH)"Spanish lookup"else "English lookup"){_,_->
                    lifecycleScope.launch{if(ticket==bookTicket)lookupDefinition(word,selectionStamp,alternate)}
                }.show()
        }catch(e:CancellationException){throw e}catch(e:Exception){
            if(ticket==bookTicket&&!isDestroyed)dialogBuilder().setTitle("Offline dictionary").setMessage("Local dictionary is unavailable. No online search was made.").setPositiveButton("Close",null).show()
        }
    }
    private fun openNarrationSettings(){
        val settings=NarrationSettings.load(this)
        dialogBuilder().setTitle("Offline narration")
            .setItems(arrayOf("Speed · "+settings.speedLabel,"Voice · "+settings.voiceLabel,"Language · "+settings.language.label,
                "Voice source · "+(if(settings.backend==LocalBackend.BUNDLED)"Bundled neural" else "Installed offline device"), "About these settings","Sleep timer")){_,which->
                when(which){
                    0->{val rates=intArrayOf(70,80,90,100,110,120,130,140,150,160)
                        dialogBuilder().setTitle("Narration speed").setSingleChoiceItems(rates.map{settings.copy(speedHundredths=it).speedLabel}.toTypedArray(),rates.indexOf(settings.speedHundredths)){d,n->d.dismiss();saveNarrationSettings(settings.copy(speedHundredths=rates[n]))}.show()}
                    1->if(settings.backend==LocalBackend.DEVICE_OFFLINE)dialogBuilder().setTitle("Device voice").setMessage("Quiet Read uses an installed system voice that reports no network requirement and matches the current language. Choose bundled neural under Voice source for ten selectable voices.").setPositiveButton("OK",null).show()
                        else dialogBuilder().setTitle("Bundled local neural voice").setSingleChoiceItems((1..10).map{"Voice $it"}.toTypedArray(),settings.speaker){d,n->d.dismiss();saveNarrationSettings(settings.copy(speaker=n))}.show()
                    2->{val languages=NarrationSettings.LanguageChoice.values()
                        dialogBuilder().setTitle("Narration language").setSingleChoiceItems(languages.map{it.label}.toTypedArray(),languages.indexOf(settings.language)){d,n->d.dismiss();saveNarrationSettings(settings.copy(language=languages[n]))}.show()}
                    3->dialogBuilder().setTitle("Voice source").setItems(arrayOf("Bundled neural (recommended)","Installed system offline voice")){_,n->
                        if(n==0)saveNarrationSettings(settings.copy(backend=LocalBackend.BUNDLED))
                        else dialogBuilder().setTitle("Use installed device voice?").setMessage("Only a system-provided TTS service with an installed voice reporting no network requirement will be used. Selected book passages are sent to that device service for local synthesis. No downloads, online voices or automatic fallback. If no eligible voice exists, playback stops.").setNegativeButton("Cancel",null).setPositiveButton("Use offline device voice"){_,_->saveNarrationSettings(settings.copy(backend=LocalBackend.DEVICE_OFFLINE))}.show()
                    }.show()
                    5->openSleepTimer()
                    4->dialogBuilder().setTitle("Offline narration").setMessage("The ten bundled voices run locally with English and Spanish. Optional device narration requires an installed system voice with no advertised network dependency. Changing settings saves and pauses narration at the last audible sentence. Tap Play to continue. No automatic cloud or backend fallback.").setPositiveButton("OK",null).show()
                }
            }.show()
    }
    private fun openSleepTimer(){
        val control=port
        val state=control?.state?.value
        val id=currentBookId
        if(control==null||state==null||id==null||state.bookId!=id||state.anchor==null||
            state.phase !in listOf(NarrationService.Phase.PREPARING,NarrationService.Phase.PLAYING,NarrationService.Phase.PAUSED)){
            dialogBuilder().setTitle("Sleep timer").setMessage("Start listening, then choose a timer for this listening session. It never resumes audio on its own.")
                .setPositiveButton("OK",null).show();return
        }
        val title=state.sleepDeadline?.let{"Sleep timer · about ${NarrationSleep.minutesLeft(it,android.os.SystemClock.elapsedRealtime())} min left"}?:"Sleep timer · off"
        val choices=NarrationSleep.minuteChoices
        dialogBuilder().setTitle(title).setItems((listOf("Off")+choices.map{"Pause in $it minutes"}).toTypedArray()){_,index->
            if(port!==control||currentBookId!=id||control.state.value.bookId!=id)return@setItems
            if(!control.setSleepTimer(if(index==0)null else choices.getOrNull(index-1)))
                status.text="Sleep timer unavailable for this session."
            updateControls()
        }.setNegativeButton("Cancel",null).show()
    }
    private fun saveNarrationSettings(next:NarrationSettings){
        if(next==NarrationSettings.load(this))return
        try{
            next.save(this)
            ++userTicket;pending?.cancel();pendingStart=null
            port?.settingsChanged()
            if(::narrationSettingsButton.isInitialized)narrationSettingsButton.text=next.speedLabel
            status.text="Voice settings saved. Tap Play to listen."
        }catch(e:Exception){status.text="Could not save narration settings."}
        updateControls()
    }
    private fun openAppearance(){
        val publisher=style.authorLayout()
        val editedBook=currentBookId;val editedTicket=bookTicket;val editedScope=appearanceOverrideId
        fun currentEditor()=currentBookId==editedBook&&bookTicket==editedTicket&&appearanceOverrideId==editedScope
        fun applyChange(next:ReaderStyle){if(currentEditor())changeAppearance(next)}
        val choices=arrayOf(
            "Typeface · "+faceLabel(style.face()),"Size · "+style.sizePercent()+"%",
            "Paper · "+paperLabel(style.paper()),
            "Pages · "+if(style.scroll())"Vertical scroll" else "Paginated",
            "Margins · "+style.margin().label,
            "Line spacing · "+if(publisher)"Publisher" else style.leading().label,
            "Paragraph spacing · "+if(publisher)"Publisher" else style.paragraph().label,
            "Alignment · "+if(publisher)"Publisher" else style.alignment().label,
            "Hyphenation · "+if(publisher)"Publisher" else if(style.hyphens())"On" else "Off",
            "Brightness · "+if(style.brightnessPercent()==0)"System" else "${style.brightnessPercent()}%",
            if(publisher)"Layout · publisher" else "Layout · custom",
            if(editedScope==null)"Reset default appearance" else "Reset this book’s appearance"
        )+(if(editedBook!=null)arrayOf(if(editedScope==null)"Scope · All books (default)" else "Scope · This book only")else emptyArray())+arrayOf("Font weight · "+if(publisher)"Publisher" else style.weight().label)
        fun chooseWeight(){
            val values=ReaderStyle.Weight.values()
            dialogBuilder().setTitle("Font weight")
                .setSingleChoiceItems(values.map{it.label}.toTypedArray(),if(publisher)0 else values.indexOf(style.weight())){d,n->d.dismiss();applyChange(style.withWeight(values[n]))}.show()
        }
        dialogBuilder().setTitle("Reading appearance").setItems(choices){_,which->
            if(!currentEditor())return@setItems
            when(which){
                0->{val faces=ReaderStyle.Face.values();dialogBuilder().setTitle("Typeface")
                    .setSingleChoiceItems(faces.map{faceLabel(it)}.toTypedArray(),faces.indexOf(style.face())){d,n->d.dismiss();applyChange(style.withFace(faces[n]))}.show()}
                1->{val sizes=intArrayOf(90,100,115,130,145,160,180,200,220);dialogBuilder().setTitle("Text size")
                    .setSingleChoiceItems(sizes.map{"$it%"}.toTypedArray(),sizes.indexOf(style.sizePercent())){d,n->d.dismiss();applyChange(style.withSize(sizes[n]))}.show()}
                2->{val papers=ReaderStyle.Paper.values();dialogBuilder().setTitle("Paper")
                    .setSingleChoiceItems(papers.map{paperLabel(it)}.toTypedArray(),papers.indexOf(style.paper())){d,n->d.dismiss();applyChange(style.withPaper(papers[n]))}.show()}
                3->dialogBuilder().setTitle("Reading direction").setSingleChoiceItems(arrayOf("Paginated","Vertical scroll"),if(style.scroll())1 else 0){d,n->d.dismiss();applyChange(style.withScroll(n==1))}.show()
                4->{val margins=ReaderStyle.Margin.values();dialogBuilder().setTitle("Page margins")
                    .setSingleChoiceItems(margins.map{it.label}.toTypedArray(),margins.indexOf(style.margin())){d,n->d.dismiss();applyChange(style.withMargin(margins[n]))}.show()}
                5->{val values=ReaderStyle.Leading.values();dialogBuilder().setTitle("Line spacing (custom layout)")
                    .setSingleChoiceItems(values.map{it.label}.toTypedArray(),if(publisher)-1 else values.indexOf(style.leading())){d,n->d.dismiss();applyChange(style.withLeading(values[n]))}.show()}
                6->{val values=ReaderStyle.Paragraph.values();dialogBuilder().setTitle("Paragraph spacing (custom layout)")
                    .setSingleChoiceItems(values.map{it.label}.toTypedArray(),if(publisher)-1 else values.indexOf(style.paragraph())){d,n->d.dismiss();applyChange(style.withParagraph(values[n]))}.show()}
                7->{val values=ReaderStyle.Alignment.values();dialogBuilder().setTitle("Text alignment (custom layout)")
                    .setSingleChoiceItems(values.map{it.label}.toTypedArray(),if(publisher)-1 else values.indexOf(style.alignment())){d,n->d.dismiss();applyChange(style.withAlignment(values[n]))}.show()}
                8->dialogBuilder().setTitle("Hyphenation (custom layout)").setSingleChoiceItems(arrayOf("Off","On"),if(publisher)-1 else if(style.hyphens())1 else 0){d,n->d.dismiss();applyChange(style.withHyphens(n==1))}.show()
                9->{val levels=intArrayOf(0,15,25,40,60,80,100);dialogBuilder().setTitle("Reader brightness only")
                    .setSingleChoiceItems(levels.map{if(it==0)"Use system brightness" else "$it%"}.toTypedArray(),levels.indexOf(style.brightnessPercent())){d,n->d.dismiss();applyChange(style.withBrightness(levels[n]))}.show()}
                10->dialogBuilder().setTitle("Reading layout")
                    .setItems(arrayOf("Preserve publisher styling","Custom spacing and alignment (may change layout)")){_,n->applyChange(style.withAuthorLayout(n==0))}.show()
                11->applyChange(ReaderStyle.defaults(resources.configuration.fontScale))
                12->if(editedBook!=null)openAppearanceScope(editedBook,editedTicket,editedScope)else chooseWeight()
                13->if(editedBook!=null)chooseWeight()
            }
        }.show()
    }
    private fun openAppearanceScope(id:String,ticket:Long,scope:String?){
        if(currentBookId!=id||bookTicket!=ticket||appearanceOverrideId!=scope||bookJob?.isActive==true)return
        val choices=arrayOf("All books (global defaults)","This book only")
        dialogBuilder().setTitle("Appearance scope").setSingleChoiceItems(choices,if(scope==id)1 else 0){dialog,choice->
            dialog.dismiss()
            if(currentBookId!=id||bookTicket!=ticket||appearanceOverrideId!=scope||bookJob?.isActive==true)return@setSingleChoiceItems
            if((choice==1)==(scope==id))return@setSingleChoiceItems
            appearanceJob?.cancel()
            try{
                if(choice==1){
                    BookAppearance.saveOverride(this,id,style)
                    appearanceOverrideId=id
                    status.text="Appearance changes now apply to this book only."
                }else{
                    BookAppearance.clearOverride(this,id)
                    appearanceOverrideId=null
                    changeAppearance(BookAppearance.global(this),persist=false)
                    status.text="This book now uses the global defaults."
                }
            }catch(e:Exception){status.text="Appearance scope could not be changed."}
        }.setNegativeButton("Cancel",null).show()
    }
    private fun faceLabel(face:ReaderStyle.Face)=when(face){
        ReaderStyle.Face.LITERATA->"Literata"
        ReaderStyle.Face.GARAMOND->"EB Garamond"
        ReaderStyle.Face.ATKINSON->"Atkinson Hyperlegible Next"
        ReaderStyle.Face.PUBLISHER->"Publisher"
    }
    private fun paperLabel(paper:ReaderStyle.Paper)=when(paper){
        ReaderStyle.Paper.PAPER->"Warm paper"
        ReaderStyle.Paper.WHITE->"White"
        ReaderStyle.Paper.NIGHT->"Night"
    }
    private fun changeAppearance(next:ReaderStyle,persist:Boolean=true){
        if(next==style||bookJob?.isActive==true)return
        if(manualSeekJob?.isActive==true||unresolvedManualPage!=null){
            status.text="Finish moving to the selected page before changing appearance."
            return
        }
        val expectedBook=currentBookId;val expectedScope=appearanceOverrideId;val ticket=bookTicket
        val expectedMode=mode;val move=++moveSequence
        fun sameContext()=expectedBook==currentBookId&&expectedScope==appearanceOverrideId&&ticket==bookTicket&&
            move==moveSequence&&expectedMode==mode&&visible&&!isDestroyed&&!isFinishing
        fun applyStyle():Boolean{
            if(!sameContext())return false
            try{
                if(persist){
                    if(expectedScope==null)BookAppearance.saveGlobal(this,next)
                    else BookAppearance.saveOverride(this,expectedScope,next)
                }
            }catch(e:Exception){status.text="Appearance settings could not be saved.";return false}
            style=next;applyChrome();return true
        }
        if(next==style.withBrightness(next.brightnessPercent())){
            appearanceJob?.cancel();applyStyle();return
        }
        contextMoved()
        appearanceJob?.cancel()
        appearanceJob=lifecycleScope.launch{
            val v=visual
            val id=expectedBook
            val anchor=if(mode!=0)currentChapterCursor()
                else if(silentPositionArmed)settledAnchor(v)?:ReaderAnchor.probe{v?.firstVisibleElementLocator()}?:currentChapterCursor()
                else currentChapterCursor()
            if(!sameContext()||v!==visual)return@launch
            if(!applyStyle())return@launch
            if(mode==0&&anchor!=null&&id!=null){silentPositionArmed=false;FixtureStore.position(id,anchor)}
            v?.submitPreferences(ReaderTypography.preferences(style))
            // Preserve the semantic place across reflow, but a new swipe or
            // Activity stop cancels this operation. While following speech,
            // use its current actual range, not a stale pre-layout snapshot.
            if(sameContext()&&v===visual){
                if(mode==1&&follow){lastFollowed=null;showAudible()}
                else if(anchor!=null&&mode!=2)v?.go(anchor,false)
            }
            if(sameContext()&&v===visual&&v!=null&&id!=null)runCatching{paintAnnotations(v,id)}
        }
    }
    private fun confirmLibraryReturn(){
        if(backConfirm?.isShowing==true)return
        try{
            backConfirm=dialogBuilder().setTitle("Return to library?")
                .setMessage("Your reading position stays saved.")
                .setNegativeButton("Stay here",null)
                .setPositiveButton("Library"){_,_->openLibrary()}
                .setOnDismissListener{backConfirm=null}.create().also{it.show()}
        }catch(e:Exception){status.text="Tap Library to leave this book."}
    }
    private fun currentChapterCursor():Locator?{
        val id=currentBookId
        val canonical=id?.let{FixtureStore.snapshot(it)?.locator}
        // During narration the store is exclusively owned by the service
        // route. SDK visual locator is a view observation, not a competing
        // cursor. Only a user-armed silent gesture may prefer its visible
        // position prior to debounce/commit.
        return if(mode==0&&silentPositionArmed)visual?.currentLocator?.value?:canonical
            else canonical?:visual?.currentLocator?.value
    }
    private fun openContents(){
        if(detourJob?.isActive==true)return
        cancelSearch()
        if(shelfOpen||visual==null||publication==null||bookJob?.isActive==true){
            if(!shelfOpen)status.text="Book is still opening."
            return
        }
        checkpointReaderBeforeOverlay()
        contextMoved()
        contentsBookTicket=bookTicket
        bookmarksOpen=false;notesOpen=false
        contentsOpen=true
        contentsPanel.show(title.text.toString(),chapterCatalog.entries.map{ContentsPanel.Row(it.label,it.depth)},
            ChapterCatalog.current(chapterCatalog,currentChapterCursor()),chapterCatalog.authored)
        updateControls()
    }
    private fun closeContents(){
        if(!contentsOpen)return
        ++moveSequence;contentsOpen=false
        updateControls();refreshFollowOnReveal()
    }
    private fun stepChapter(delta:Int){
        if(shelfOpen||contentsOpen||searchOpen||bookmarksOpen||notesOpen||visual==null||bookJob?.isActive==true)return
        val next=ChapterCatalog.adjacent(chapterCatalog,currentChapterCursor(),delta)
        if(next!=null)navigateChapter(next)
        else if(chapterCatalog.entries.isNotEmpty()&&ChapterCatalog.current(chapterCatalog,currentChapterCursor())<0)openContents()
        else status.text=if(delta<0)"First chapter." else "Last chapter."
    }
    private fun updateLocation(){
        if(!::locationButton.isInitialized)return
        val positions=positions
        val cursor=currentChapterCursor()
        locationButton.text=positions?.label(cursor)?:if(positionsJob?.isActive==true)"Loading location…" else "Location unavailable"
        locationButton.isEnabled=positions?.entries?.isNotEmpty()==true
    }
    private fun openLocation(){
        val index=positions?:return
        val pub=publication?:return
        val book=currentBookId?:return
        if(shelfOpen||contentsOpen||searchOpen||bookmarksOpen||notesOpen||index.entries.isEmpty()||bookJob?.isActive==true||locationDialog?.isShowing==true||detourJob?.isActive==true)return
        val ticket=bookTicket
        val original=currentChapterCursor()
        val previewState=LocationPreview(index,original)
        val initial=previewState.initial
        val palette=style.paper()
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(22),dp(10),dp(22),dp(12));isFocusableInTouchMode=true}
        val preview=TextView(this).apply{textSize=16f;setTextColor(palette.ink)}
        val estimate=TextView(this).apply{textSize=14f;setTextColor(palette.muted);setPadding(0,dp(12),0,dp(8));accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE}
        val prefs=getSharedPreferences("quiet-appearance",android.content.Context.MODE_PRIVATE)
        var speed=prefs.getInt("estimate-wpm",ReadingExtent.DEFAULT_SPEED).takeIf{it in ReadingExtent.speeds}?:ReadingExtent.DEFAULT_SPEED
        val slider=android.widget.SeekBar(this).apply{
            max=(index.entries.size-1).coerceAtLeast(0)
            progress=initial
            contentDescription="Preview book location"
            isEnabled=max>0
        }
        val speedPicker=android.widget.Spinner(this).apply{
            contentDescription="Assumed reading words per minute, not tracked"
            val choices=ReadingExtent.speeds.map{"$it words/min (assumed)"}
            adapter=object:android.widget.ArrayAdapter<String>(this@MainActivity,android.R.layout.simple_spinner_item,choices){
                override fun getView(position:Int,convertView:View?,parent:android.view.ViewGroup):View{
                    return super.getView(position,convertView,parent).also{(it as? TextView)?.setTextColor(palette.ink)}
                }
                override fun getDropDownView(position:Int,convertView:View?,parent:android.view.ViewGroup):View{
                    return super.getDropDownView(position,convertView,parent).also{it.setBackgroundColor(palette.back);(it as? TextView)?.setTextColor(palette.ink)}
                }
            }.apply{setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)}
            setSelection(ReadingExtent.speeds.indexOf(speed))
        }
        val typedLabel=TextView(this).apply{
            text="Jump by exact location or percentage";textSize=14f;setTextColor(palette.muted)
            setPadding(0,dp(12),0,0)
        }
        val unit=android.widget.Spinner(this).apply{
            contentDescription="Jump unit"
            adapter=object:android.widget.ArrayAdapter<String>(this@MainActivity,android.R.layout.simple_spinner_item,listOf("Location","Percent")){
                override fun getView(position:Int,convertView:View?,parent:android.view.ViewGroup):View =
                    super.getView(position,convertView,parent).also{(it as? TextView)?.setTextColor(palette.ink)}
                override fun getDropDownView(position:Int,convertView:View?,parent:android.view.ViewGroup):View =
                    super.getDropDownView(position,convertView,parent).also{it.setBackgroundColor(palette.back);(it as? TextView)?.setTextColor(palette.ink)}
            }.apply{setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)}
        }
        val typed=android.widget.EditText(this).apply{
            isSingleLine=true;minHeight=dp(48);textSize=16f
            inputType=android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint="1–${index.entries.size}";contentDescription="Exact jump value"
            setTextColor(palette.ink);setHintTextColor(palette.muted)
            filters=arrayOf(android.text.InputFilter.LengthFilter(12))
        }
        var changingTyped=false
        fun refresh(){
            val target=previewState.cursor
            locationDialog?.takeIf{it.isShowing}?.getButton(android.content.DialogInterface.BUTTON_POSITIVE)?.isEnabled=previewState.commitTarget()!=null
            if(target==null){preview.text="Location unavailable";estimate.text="";return}
            val measured=readingExtent.takeIf{readingExtentBook==book}?.remaining(target,chapterCatalog)
            val chapter=measured?.chapter?:ChapterCatalog.current(chapterCatalog,target).takeIf{it>=0}?.let{chapterCatalog.entries[it].label}
            val previewIndex=previewState.selectedIndex?:index.indexFor(target)
            val remaining=previewIndex?.let{(index.entries.lastIndex-it).coerceAtLeast(0)}
            val positionLabel=previewState.selectedIndex?.let(index::labelAt)?:index.label(target)
            preview.text=listOfNotNull(previewState.numericRequest,chapter,positionLabel,remaining?.let{"$it reading locations remaining"}).joinToString("\n")
            estimate.text=when{
                measured!=null->listOfNotNull("About "+ReadingExtent.time(measured.wordsRemaining,speed)+" left in book",
                    measured.chapterWordsRemaining?.let{"About "+ReadingExtent.time(it,speed)+" left in this chapter"},
                    "Estimated from local text at $speed words/min; not measured.").joinToString("\n")
                readingExtentChecked&&readingExtentBook==book->"Reading-time estimate unavailable for this edition."
                else->"Counting local text for an optional estimate…"
            }
        }
        fun typedUnit()=if(unit.selectedItemPosition==1)LocationPreview.InputUnit.PERCENT else LocationPreview.InputUnit.LOCATION
        fun refreshTyped(){
            if(changingTyped)return
            val raw=typed.text.toString()
            val u=typedUnit()
            val valid=previewState.selectInput(raw,u)
            typed.error=if(raw.isBlank()||valid)null else if(u==LocationPreview.InputUnit.LOCATION)
                "Enter a whole location from 1 to ${index.entries.size}." else "Enter 0–100, with up to two decimal places."
            slider.progress=previewState.selectedIndex?:initial
            refresh()
        }
        fun clearTypedForSlider(){
            changingTyped=true
            try{typed.text.clear();typed.error=null}finally{changingTyped=false}
        }
        typed.addTextChangedListener(object:android.text.TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){refreshTyped()}
            override fun afterTextChanged(s:android.text.Editable?){}
        })
        unit.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{
            override fun onNothingSelected(parent:android.widget.AdapterView<*>?){}
            override fun onItemSelected(parent:android.widget.AdapterView<*>?,view:View?,position:Int,id:Long){
                typed.hint=if(position==1)"0–100%" else "1–${index.entries.size}"
                if(typed.text.isNotBlank())refreshTyped()
            }
        }
        refresh()
        slider.setOnSeekBarChangeListener(object:android.widget.SeekBar.OnSeekBarChangeListener{
            override fun onProgressChanged(bar:android.widget.SeekBar?,value:Int,fromUser:Boolean){if(fromUser){clearTypedForSlider();previewState.select(value)};refresh()}
            override fun onStartTrackingTouch(bar:android.widget.SeekBar?){}
            override fun onStopTrackingTouch(bar:android.widget.SeekBar?){}
        })
        speedPicker.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{
            override fun onNothingSelected(parent:android.widget.AdapterView<*>?){}
            override fun onItemSelected(parent:android.widget.AdapterView<*>?,view:View?,position:Int,id:Long){
                val selected=ReadingExtent.speeds.getOrNull(position)?:return
                if(selected!=speed){speed=selected;prefs.edit().putInt("estimate-wpm",selected).apply();refresh()}
            }
        }
        box.addView(preview,LinearLayout.LayoutParams(-1,-2));box.addView(slider,LinearLayout.LayoutParams(-1,dp(52)))
        val endpoints=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
        fun endpoint(label:String,at:Int)=Button(this).apply{
            text=label;isAllCaps=false;minHeight=dp(48);minWidth=dp(48);setTextColor(palette.ink)
            setOnClickListener{clearTypedForSlider();if(previewState.select(at)){slider.progress=at;refresh()}}
            endpoints.addView(this,LinearLayout.LayoutParams(0,-2,1f))
        }
        endpoint("Beginning",0);endpoint("Last location",index.entries.lastIndex)
        box.addView(endpoints,LinearLayout.LayoutParams(-1,-2))
        box.addView(typedLabel,LinearLayout.LayoutParams(-1,-2))
        // Stacked controls stay legible at large system font sizes and narrow widths.
        box.addView(unit,LinearLayout.LayoutParams(-1,dp(48)))
        box.addView(typed,LinearLayout.LayoutParams(-1,-2))
        box.addView(estimate,LinearLayout.LayoutParams(-1,-2));box.addView(speedPicker,LinearLayout.LayoutParams(-1,dp(48)))
        val scroll=android.widget.ScrollView(this).apply{isFillViewport=false;addView(box)}
        val dialog=dialogBuilder().setTitle("Go to location").setView(scroll)
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Go"){_,_->if(bookTicket==ticket&&positions===index)previewState.commitTarget()?.let{navigateDetour(it)}}
            .apply{if(BookDestinations.hasAuthored(pub))setNeutralButton("Landmarks/pages"){_,_->if(bookTicket==ticket&&publication===pub)openBookDestinations()}}
            .setOnDismissListener{locationDialog=null;readingExtentJob?.cancel();readingExtentJob=null}.create()
        locationDialog=dialog;dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);dialog.show();box.requestFocus();refresh()
        if(readingExtentBook!=book||!readingExtentChecked){
            readingExtentJob?.cancel()
            readingExtentJob=lifecycleScope.launch{
                val loaded=try{withContext(Dispatchers.IO){ReadingExtent.read(pub)}}catch(e:CancellationException){throw e}catch(e:Exception){null}
                if(ticket==bookTicket&&publication===pub&&currentBookId==book&&locationDialog===dialog&&dialog.isShowing){
                    readingExtent=loaded;readingExtentBook=book;readingExtentChecked=true;refresh()
                }
            }
        }
    }
    private fun closeDestinations(){
        destinationJob?.cancel();destinationJob=null
        val opened=destinationDialog;destinationDialog=null;opened?.dismiss()
    }
    private fun openBookDestinations(){
        val pub=publication?:return
        val id=currentBookId?:return
        val nav=visual?:return
        if(shelfOpen||contentsOpen||searchOpen||bookmarksOpen||notesOpen||destinationDialog?.isShowing==true||destinationJob?.isActive==true||bookJob?.isActive==true||detourJob?.isActive==true)return
        val request=ReaderAnchor.Ticket(id,bookTicket,moveSequence,searchTicket,nav)
        fun current()=ReaderAnchor.current(request,currentBookId,bookTicket,moveSequence,searchTicket,visual,visible&&!isDestroyed,shelfOpen)&&publication===pub
        destinationJob=lifecycleScope.launch{
            val catalog=try{withContext(Dispatchers.IO){BookDestinations.read(pub)}}catch(e:CancellationException){throw e}catch(e:Exception){null}
            if(!current())return@launch
            if(catalog==null||catalog.isEmpty()){status.text="No usable authored landmarks or printed page labels in this edition.";return@launch}
            destinationJob=null
            lateinit var panel:DestinationPanel
            panel=DestinationPanel(this@MainActivity,catalog,style.paper()){entry->
                val active=destinationDialog
                if(active==null||!active.isShowing||!current()||destinationJob?.isActive==true)return@DestinationPanel
                panel.busy(true);panel.showNotice("Checking the authored destination…")
                destinationJob=lifecycleScope.launch{
                    val target=try{BookDestinations.verify(pub,entry)}catch(e:CancellationException){throw e}catch(e:Exception){null}
                    if(!current()||destinationDialog!==active||!active.isShowing)return@launch
                    destinationJob=null
                    if(target==null){panel.busy(false);panel.showNotice("This exact authored destination could not be verified. Your place is unchanged.");return@launch}
                    active.dismiss()
                    navigateDetour(target)
                }
            }
            val dlg=dialogBuilder().setTitle("Landmarks and printed pages").setView(panel).setNegativeButton("Back",null).create()
            destinationDialog=dlg
            dlg.setOnDismissListener{if(destinationDialog===dlg){destinationDialog=null;destinationJob?.cancel();destinationJob=null}}
            dlg.show()
        }
    }
    private fun clearSearchDecoration(){
        val nav=visual?:return;val ticket=bookTicket
        lifecycleScope.launch{
            if(ticket==bookTicket&&visual===nav&&searchTraversal.current(currentBookId)?.selected==null)
                runCatching{nav.applyDecorations(emptyList(),"search-result")}
        }
    }
    private fun cancelSearch(){
        val hadMatch=searchTraversal.current(currentBookId)?.selected!=null
        ++searchTicket;searchJob?.cancel();searchJob=null;searchHits=emptyList();searchTraversal.clear();searchOpen=false
        if(hadMatch)clearSearchDecoration()
    }
    private fun openSearch(){
        if(shelfOpen||visual==null||publication==null||bookJob?.isActive==true||detourJob?.isActive==true)return
        checkpointReaderBeforeOverlay()
        contextMoved();contentsOpen=false;bookmarksOpen=false;notesOpen=false
        val existing=searchTraversal.current(currentBookId)
        if(existing==null){cancelSearch();searchPanel.reset()}
        else{
            searchPanel.query.setText(existing.query)
            searchHits=existing.hits
            searchPanel.results(searchHits,searchMessage(existing))
            existing.selected?.let{searchPanel.list.setSelection(it)}
        }
        searchOpen=true;updateControls()
    }
    private fun closeSearch(){
        if(detourJob?.isActive==true)return
        if(searchTraversal.current(currentBookId)?.selected==null)cancelSearch()
        else searchOpen=false
        updateControls();refreshFollowOnReveal()
    }
    private fun searchMessage(state:SearchTraversal.State)=when{
        state.truncated->"First ${state.hits.size} results. Refine your phrase for fewer matches."
        state.hits.isEmpty()->"No matches found."
        else->"${state.hits.size} matching passages"
    }
    private fun jumpSearch(index:Int){
        if(detourJob?.isActive==true)return
        val current=searchTraversal.current(currentBookId)?:return
        current.hit(index)?.let{navigateDetour(it.locator,searchIndex=index)}
    }
    private fun stepSearch(delta:Int){
        if(searchOpen||mode!=0||shelfOpen||contentsOpen||notesOpen||bookmarksOpen)return
        searchTraversal.current(currentBookId)?.adjacent(delta)?.let{jumpSearch(it)}
    }
    private fun performSearch(input:String){
        val pub=publication?:return
        val id=currentBookId?:return
        if(!searchOpen||detourJob?.isActive==true)return
        val query=input.trim()
        val hadMatch=searchTraversal.current(id)?.selected!=null
        val ticket=++searchTicket
        searchJob?.cancel();searchHits=emptyList();searchTraversal.clear()
        if(hadMatch)clearSearchDecoration()
        if(query.length !in 1..120){searchPanel.results(emptyList(),"Enter a word or phrase (up to 120 characters).");return}
        searchPanel.results(emptyList(),"Searching this book…")
        searchJob=lifecycleScope.launch{
            try{
                val result=withContext(Dispatchers.IO){BookSearch.find(pub,query)}
                if(!searchOpen||searchTicket!=ticket||currentBookId!=id||publication!==pub)return@launch
                searchHits=result.hits
                searchTraversal.set(id,query,result)
                searchPanel.results(searchHits,searchMessage(requireNotNull(searchTraversal.current(id))))
            }catch(e:CancellationException){throw e}
            catch(e:Exception){if(searchOpen&&searchTicket==ticket&&publication===pub)
                searchPanel.results(emptyList(),"Search unavailable. Your reading place is unchanged.")}
        }
    }
    private fun navigateDetour(target:Locator,returning:Boolean=false,searchIndex:Int?=null){
        if(detourJob?.isActive==true)return
        val nav=visual?:return
        val pub=publication?:return
        val id=currentBookId?:return
        val ticket=bookTicket
        val move=++moveSequence
        val request=ReaderAnchor.Ticket(id,ticket,move,searchTicket,nav)
        fun current()=ReaderAnchor.current(request,currentBookId,bookTicket,moveSequence,searchTicket,visual,visible&&!isDestroyed,shelfOpen)
        if(!current()||bookJob?.isActive==true||pub.readingOrder.none{it.href.toString().substringBefore('#')==target.href.toString().substringBefore('#')})return
        // Acquire the best available original anchor before moving. Do not overwrite on later detours.
        val origin=currentChapterCursor()
        val control=port
        if(mode!=0&&control==null){if(searchOpen)searchPanel.notice("Reconnect narration before changing location.")else status.text="Reconnect narration before changing location.";return}
        detourJob=lifecycleScope.launch{
            val exactOrigin=if(mode==0&&silentPositionArmed)ReaderAnchor.probe{nav.firstVisibleElementLocator()}?:origin else origin
            if(!current())return@launch
            val reached=runCatching{nav.go(target,false)}.getOrDefault(false)
            if(!current())return@launch
            if(!reached){
                if(searchOpen)searchPanel.notice("Could not open that location. Your place is unchanged.")else if(contentsOpen)contentsPanel.notice("Could not open that location. Your place is unchanged.")else if(bookmarksOpen)bookmarkPanel.notice("Could not open that location. Your place is unchanged.")else if(notesOpen)annotationPanel.notice("Could not open that location. Your place is unchanged.")else status.text="Could not open that location."
                return@launch
            }
            contextMoved()
            ++userTicket;pending?.cancel();pending=null;pendingStart=null;silentPositionArmed=false
            // Search/return is exploration, not permission to speak a different passage.
            if(mode!=0){runCatching{control?.stop()};mode=0;audio=NarrationService.ViewState()}
            if(returning)readingDetour.clear() else readingDetour.remember(id,exactOrigin)
            FixtureStore.position(id,target)
            if(searchIndex!=null&&searchTraversal.select(id,searchIndex)){
                searchOpen=false;searchJob?.cancel();searchJob=null
            }else cancelSearch()
            contentsOpen=false;bookmarksOpen=false;notesOpen=false;status.text=""
            if(ticket==bookTicket&&visual===nav){
                nav.applyDecorations(emptyList(),"spoken")
                if(searchIndex!=null&&searchTraversal.current(id)?.selected==searchIndex)
                    nav.applyDecorations(listOf(Decoration("search-hit",target,Decoration.Style.Highlight(style.paper().highlight))),"search-result")
            }
            updateControls()
        }.also{job->job.invokeOnCompletion{if(detourJob===job){detourJob=null;if(!isDestroyed)updateControls()}}}
        updateControls()
    }
    private fun returnFromDetour(){
        val id=currentBookId?:return
        readingDetour.target(id)?.let{navigateDetour(it,true)}
    }
    private fun navigateChapter(entry:ChapterCatalog.Entry){
        if(detourJob?.isActive==true)return
        cancelSearch()
        val nav=visual?:return
        val id=currentBookId?:return
        if(shelfOpen||bookJob?.isActive==true||entry !in chapterCatalog.entries)return
        val control=port
        val audioState=control?.state?.value?:audio
        if(mode!=0&&control==null&&audioState.bookId==id&&audioState.phase in listOf(NarrationService.Phase.PLAYING,NarrationService.Phase.PREPARING,NarrationService.Phase.PAUSED)){
            val detail="Reconnect narration before changing chapters."
            if(contentsOpen)contentsPanel.notice(detail) else status.text=detail
            return
        }
        contextMoved()
        // Do not save a target unless the visual navigator accepted it.
        val reached=runCatching{nav.go(entry.locator,false)}.getOrDefault(false)
        if(!reached){
            val detail="Could not open this chapter. Your place is unchanged."
            if(contentsOpen)contentsPanel.notice(detail) else status.text=detail
            return
        }
        ++userTicket;pending?.cancel();pending=null;pendingStart=null;silentPositionArmed=false
        cancelManualTurn();follow=true
        if(mode!=0&&control!=null&&audioState.bookId==id&&audioState.phase in listOf(NarrationService.Phase.PLAYING,NarrationService.Phase.PREPARING,NarrationService.Phase.PAUSED)){
            try{control.seek(id,entry.locator);audio=control.state.value}
            catch(e:Exception){
                runCatching{control.stop()}
                mode=0;audio=NarrationService.ViewState()
                status.text="Narration stopped. Chapter opened in reading mode."
            }
        }else if(mode!=0){
            // Failed or inactive narration stays stopped; the selected chapter opens in reading mode.
            mode=0;audio=NarrationService.ViewState();status.text=""
        }
        FixtureStore.position(id,entry.locator)
        val ticket=bookTicket
        lifecycleScope.launch{if(ticket==bookTicket&&visual===nav)nav.applyDecorations(emptyList(),"spoken")}
        closeContents()
        updateControls()
    }
    private fun cancelCanvasMove(){
        ++canvasGeneration;canvasJob?.cancel();canvasJob=null
    }
    private fun setQuietCanvas(next:Boolean){
        if(next==quietCanvas)return
        val nav=visual;val id=currentBookId;val ticket=bookTicket
        if(next&&(nav==null||id==null||shelfOpen||contentsOpen||searchOpen||bookmarksOpen||notesOpen||mode!=0||bookJob?.isActive==true||appearanceJob?.isActive==true||detourJob?.isActive==true))return
        cancelCanvasMove()
        if(nav==null||id==null||mode!=0||!visible){
            if(!next){quietCanvas=false;updateControls()}
            return
        }
        val generation=canvasGeneration
        fun valid()=generation==canvasGeneration&&currentBookId==id&&ticket==bookTicket&&visual===nav&&visible&&
            !shelfOpen&&!contentsOpen&&!searchOpen&&!bookmarksOpen&&!notesOpen&&mode==0&&!isDestroyed
        canvasJob=lifecycleScope.launch{
            val fallback=currentChapterCursor()
            val anchor=if(silentPositionArmed)CanvasAnchor.capture(fallback){settledAnchor(nav)?:nav.firstVisibleElementLocator()} else fallback
            if(!valid())return@launch
            contextMoved()
            if(anchor!=null){FixtureStore.position(id,anchor);silentPositionArmed=false}
            quietCanvas=next
            // The read-only content remains visible; restore its semantic anchor after
            // changing available height. A user swipe, book switch or overlay invalidates it.
            if(anchor!=null)reader.doOnNextLayout{
                if(valid()&&quietCanvas==next){
                    canvasJob=lifecycleScope.launch{
                        if(valid()&&quietCanvas==next){
                            val restored=CanvasAnchor.restore{nav.go(anchor,false)}
                            if(valid()&&quietCanvas==next){
                                FixtureStore.position(id,anchor)
                                if(!restored)status.text="Your previous reading location is saved."
                            }
                        }
                    }
                }
            }
            updateControls()
            reader.requestLayout()
        }
    }
    private fun updateControls(){
        if(pageKeyScope()==null)pageKeyGate.invalidate()
        val reading=!shelfOpen&&!contentsOpen&&!searchOpen&&!bookmarksOpen&&!notesOpen
        if(!reading||mode!=0){
            if(quietCanvas||canvasJob?.isActive==true){cancelCanvasMove();quietCanvas=false}
        }
        val controls=reading&&!quietCanvas
        val expanded=false
        header.visibility=View.GONE
        headerRule.visibility=View.GONE
        readingContent.visibility=if(reading)View.VISIBLE else View.GONE
        readingToolbar.visibility=if(controls)View.VISIBLE else View.GONE
        libraryPanel.visibility=if(shelfOpen)View.VISIBLE else View.GONE
        contentsPanel.visibility=if(contentsOpen&&!shelfOpen)View.VISIBLE else View.GONE
        searchPanel.visibility=if(searchOpen&&!shelfOpen)View.VISIBLE else View.GONE
        bookmarkPanel.visibility=if(bookmarksOpen&&!shelfOpen)View.VISIBLE else View.GONE
        annotationPanel.visibility=if(notesOpen&&!shelfOpen)View.VISIBLE else View.GONE
        returnButton.visibility=if(expanded&&currentBookId?.let{readingDetour.target(it)}!=null)View.VISIBLE else View.GONE
        locationToolbar.visibility=if(expanded)View.VISIBLE else View.GONE
        canvasButton.visibility=if(reading&&quietCanvas)View.VISIBLE else View.GONE
        searchRail.render(searchTraversal.current(currentBookId),expanded&&mode==0,detourJob?.isActive==true)
        updateLocation();updateBookmarkControl()
        if(::returning.isInitialized)returning.visible(reading&&mode==0)
        if(!reading){reentryCue.visibility=View.GONE;status.visibility=View.GONE}
        else{
            reentryCue.visibility=View.GONE
            status.visibility=if(status.text.isNullOrBlank()||status.text.toString()=="Preparing offline narration…")View.GONE else View.VISIBLE
        }
        status.maxLines=2
        status.ellipsize=TextUtils.TruncateAt.END
        status.isClickable=true;status.isFocusable=true
        reader.visibility=if(mode==2)View.INVISIBLE else View.VISIBLE
        listening.visibility=if(mode==2)View.VISIBLE else View.GONE
        followButton.visibility=if(expanded&&mode==1&&!follow)View.VISIBLE else View.GONE
        audioControls.visibility=View.GONE
        if(::sleepTimerButton.isInitialized)sleepTimerButton.visibility=if(expanded&&mode!=0&&
            (port?.state?.value?:audio).takeIf{it.bookId==currentBookId}?.sleepDeadline!=null)View.VISIBLE else View.GONE
        footerRule.visibility=View.GONE
        contentsButton.isEnabled=visual!=null&&publication!=null
        modeButton.text=when(mode){0->"Listen";1->if(tightChrome())"Audio" else "Audio only";else->if(tightChrome())"Text" else "Read along"}
        modeButton.contentDescription=when(mode){0->"Listen to book";1->"Switch to audio only";else->"Return to synchronized reading"}
        val state=(port?.state?.value?:audio).takeIf{it.bookId==currentBookId}
        play.text=when{
            mode==0->"Listen"
            state?.phase==NarrationService.Phase.PREPARING->"Starting"
            state?.phase==NarrationService.Phase.PLAYING->"Pause"
            else->"Play"
        }
        play.contentDescription=if(mode==0)"Listen to book" else "Play or pause narration"
    }
    private fun handlePrimaryPlayback(){
        val current=port?.state?.value
        val unresolved=unresolvedManualPage
        if(mode==1&&unresolved!=null){manualResumePending=true;manualPageCommitted(unresolved);return}
        if(mode==1&&manualSeekJob?.isActive==true&&!follow){manualResumePending=false;updateControls();return}
        if(mode==0){switch(1);return}
        when(current?.takeIf{it.bookId==currentBookId}?.phase){
            NarrationService.Phase.PLAYING,NarrationService.Phase.PREPARING->port?.pause()
            NarrationService.Phase.PAUSED->port?.play()
            else->beginVoice()
        }
        updateControls()
    }
    private fun switch(next:Int){
        if(detourJob?.isActive==true)return
        if(next!=0)cancelSearch()
        if(visual==null||next==mode||bookJob?.isActive==true)return
        cancelCanvasMove();quietCanvas=false
        contextMoved()
        cancelManualTurn()
        val old=mode;mode=next
        if(next==0){
            ++userTicket;pending?.cancel();pending=null;pendingStart=null
            silentPositionArmed=false
            val control=port
            if(control!=null){val id=control.state.value.bookId;returnToRead(id,control.stop())}
            else{stopOnConnect=true;status.text="Reconnecting to stop narration…"}
        }else if(old==0){
            follow=true;lastFollowed=null;beginVoice()
        }else if(next==1){follow=true;lastFollowed=null;lifecycleScope.launch{showAudible()}}
        // Immersive <-> listen has no audio command. This only changes layout.
        updateControls()
    }
    private fun returnToRead(bookId:String?,anchor:Locator?){
        contextMoved()
        audio=NarrationService.ViewState()
        mode=0;silentPositionArmed=false;status.text=""
        val id=currentBookId
        val v=visual
        val move=++moveSequence
        val ticket=bookTicket
        fun currentRoute()=id!=null&&v!=null&&currentBookId==id&&visual===v&&mode==0&&
            visible&&moveSequence==move&&bookTicket==ticket
        lifecycleScope.launch{
            if(!currentRoute()||id==null||v==null)return@launch
            v.applyDecorations(emptyList(),"spoken")
            if(!currentRoute())return@launch
            val current=anchor?.takeIf{bookId==id}?:FixtureStore.snapshot(id)?.locator
            if(current!=null&&currentRoute()&&v.go(current,false)&&currentRoute())FixtureStore.position(id,current)
        }
        updateControls()
    }
    /** Initial Listen has not acquired an audio route yet. Failure is silent
     * reading, not an armed Play button that a later swipe can accidentally start. */
    private fun initialListenFailed(message:String){
        ++userTicket;pendingStart=null
        cancelManualTurn();followGesture.cancel();lastFollowed=null;follow=true
        mode=0;silentPositionArmed=true
        status.text=message;updateControls()
    }
    private fun beginVoice(){
        val v=visual?:return
        val id=currentBookId?:return
        if(!visible||mode==0||pending?.isActive==true||bookJob?.isActive==true)return
        val ticket=++userTicket
        val edition=bookTicket
        val startMove=moveSequence
        status.text="Preparing offline narration…"
        pending=lifecycleScope.launch{
            fun ownsRequest()=ticket==userTicket&&edition==bookTicket&&visual===v&&visible&&mode!=0&&currentBookId==id
            fun current()=ownsRequest()&&moveSequence==startMove&&!shelfOpen&&!contentsOpen&&!searchOpen&&!bookmarksOpen&&!notesOpen
            fun fail(message:String){if(ownsRequest())initialListenFailed(message)}
            // The only automatic empty-page advance is for this explicit Listen
            // action. An unavailable/unstable probe is NOT proof of an empty page.
            // Bound the scan and require an actual pagination/locator change and
            // a new viewport measurement before speaking from a later page.
            var skipped=0
            while(current()){
                val page=renderedPage
                val baseBefore=v.currentLocator.value
                val startHref=page?.href?:baseBefore.href.toString().substringBefore('#')
                val result=PageSpeechProbe.currentResult(v,page?.index?:0)
                if(!current()){
                    fail("Page moved. Tap Listen to read this page.");return@launch
                }
                val base=v.currentLocator.value
                if(base.href.toString().substringBefore('#')!=startHref||
                    (renderedPage?.href?:base.href.toString().substringBefore('#'))!=startHref||
                    (page!=null&&renderedPage!=page)){
                    fail("Page moved. Tap Listen to read this page.");return@launch
                }
                when(result){
                    PageSpeechProbe.CurrentResult.Unavailable->{
                        fail("Could not locate the visible text. Tap Listen to retry.");return@launch
                    }
                    PageSpeechProbe.CurrentResult.Empty->{
                        if(skipped>=8||!v.goForward(false)){
                            fail("No readable text found nearby. Turn to text and tap Listen.");return@launch
                        }
                        ++skipped
                        // A paginated advance requires the actual page callback,
                        // not a model-only locator change from an accepted jump.
                        fun moved()=renderedPage!=page||
                            (style.scroll()&&v.currentLocator.value!=base)
                        val changed=kotlinx.coroutines.withTimeoutOrNull(1500){
                            while(current()&&!moved())delay(20)
                            current()&&moved()
                        }==true
                        if(!changed){
                            fail("Could not locate the visible text. Tap Listen to retry.");return@launch
                        }
                        delay(55) // the new page event can precede committed WebView layout
                    }
                    is PageSpeechProbe.CurrentResult.Found->{
                        val points=result.points
                        val point=points.firstOrNull()
                        if(point==null||point.selector.isBlank()){
                            fail("Could not locate the visible text. Tap Listen to retry.");return@launch
                        }
                        val anchor=point.locator(base)
                        pageSpeechPoints=points;pageSpeechHref=startHref
                        val control=port
                        if(control==null){pendingStart=StartRequest(id,anchor,point,points,startMove);status.text="Connecting narration…"}
                        else{
                            control.startAtVisible(id,anchor,point,points)
                            // Future boundaries are optional. Do not delay audible start.
                            if(page!=null&&!style.scroll())schedulePageProbe(page)
                        }
                        return@launch
                    }
                }
            }
            fail("Page moved. Tap Listen to read this page.")
        }
    }
    private fun updateBookmarkControl(){
        if(!::markButton.isInitialized)return
        val id=currentBookId
        val saved=id?.let{FixtureStore.snapshot(it)}
        val visible=visual?.currentLocator?.value
        val exact=if(mode==0)bookmarkVisibleAnchor?.takeIf{it.first==visible}?.second?:currentChapterCursor() else currentChapterCursor()
        val marked=BookmarkPlace.onPage(saved?.marks.orEmpty(),exact)!=null
        markButton.text=if(marked)"Marked" else "Mark"
        markButton.contentDescription=if(marked)"Remove bookmark at this exact place" else "Bookmark this exact place"
        markButton.isEnabled=saved?.writable==true&&bookmarkJob?.isActive!=true&&visual!=null
    }
    private fun addBookmark(){
        val id=currentBookId?:return
        val navigator=visual?:return
        if(shelfOpen||contentsOpen||searchOpen||bookmarksOpen||notesOpen||bookmarkJob?.isActive==true)return
        val ticket=bookTicket
        val previousCursor=currentChapterCursor()
        val requestedMode=mode
        val requestedVisible=navigator.currentLocator.value
        val requestedMove=moveSequence
        bookmarkJob=lifecycleScope.launch{
            try{
                val anchor=if(requestedMode==0){if(silentPositionArmed)settledAnchor(navigator)?:ReaderAnchor.probe{navigator.firstVisibleElementLocator()}?:previousCursor else previousCursor}
                else audio.takeIf{it.bookId==id}?.let{it.audible?:it.anchor}
                if(anchor==null||id!=currentBookId||ticket!=bookTicket||visual!==navigator||mode!=requestedMode||requestedMove!=moveSequence||!visible||shelfOpen)return@launch
                if(requestedMode==0&&requestedVisible!=navigator.currentLocator.value){status.text="Reading place moved. Tap Mark again.";return@launch}
                bookmarkVisibleAnchor=requestedVisible to anchor
                val result=FixtureStore.toggleBookmark(id,anchor)
                if(id==currentBookId&&ticket==bookTicket){
                    status.text=if(result==FixtureStore.BookmarkChange.ADDED)"Bookmark saved." else "Bookmark removed."
                }
            }catch(e:CancellationException){throw e}catch(e:Exception){if(id==currentBookId)status.text="Could not save bookmark; existing marks preserved."}
            finally{bookmarkJob=null;updateBookmarkControl()}
        }
        updateBookmarkControl()
    }
    private fun openBookmarks(){
        val id=currentBookId?:return
        if(shelfOpen||visual==null||bookJob?.isActive==true)return
        checkpointReaderBeforeOverlay();contextMoved();cancelSearch();contentsOpen=false;notesOpen=false
        bookmarksOpen=true;bookmarkPanel.show(FixtureStore.snapshot(id)?.marks.orEmpty());updateControls()
    }
    private fun closeBookmarks(){
        ++moveSequence;bookmarksOpen=false;updateControls();refreshFollowOnReveal()
    }
    private fun confirmRemoveBookmark(markId:String){
        val id=currentBookId?:return
        val ticket=bookTicket
        val mark=FixtureStore.snapshot(id)?.marks?.firstOrNull{it.id==markId}?:return
        if(!bookmarksOpen||bookmarkJob?.isActive==true)return
        dialogBuilder().setTitle("Remove bookmark?").setMessage(mark.label)
            .setNegativeButton("Cancel",null).setPositiveButton("Remove"){_,_->
                if(!bookmarksOpen||id!=currentBookId||ticket!=bookTicket||bookmarkJob?.isActive==true)return@setPositiveButton
                bookmarkJob=lifecycleScope.launch{
                    try{
                        if(FixtureStore.removeBookmark(id,markId)&&id==currentBookId&&bookmarksOpen)
                            bookmarkPanel.show(FixtureStore.snapshot(id)?.marks.orEmpty())
                    }catch(e:CancellationException){throw e}catch(e:Exception){if(id==currentBookId&&bookmarksOpen)bookmarkPanel.notice("Could not remove bookmark. Existing marks preserved.")}
                    finally{bookmarkJob=null;updateBookmarkControl()}
                }
            }.show()
    }
    private suspend fun paintAnnotations(nav:EpubNavigatorFragment,id:String){
        if(visual!==nav||currentBookId!=id||annotationBookId!=id)return
        val tint=if(style.paper()==ReaderStyle.Paper.NIGHT)0x88786232.toInt() else 0x66edbb58
        nav.applyDecorations(annotations.map{Decoration("annotation-"+it.id,it.locator,Decoration.Style.Highlight(tint))},"user-highlights")
    }
    private fun refreshAnnotations(){
        val id=currentBookId?:return
        val nav=visual?:return
        val ticket=bookTicket
        annotationJob?.cancel()
        annotationJob=lifecycleScope.launch{
            try{
                val loaded=Annotations.list(applicationContext,id)
                if(ticket!=bookTicket||visual!==nav||currentBookId!=id)return@launch
                annotationBookId=id;annotations=loaded;if(notesOpen)annotationPanel.show(loaded)
                paintAnnotations(nav,id)
            }catch(e:CancellationException){throw e}catch(e:Exception){if(ticket==bookTicket){
                    if(notesOpen)annotationPanel.notice("Could not load or display annotations. Existing notes are preserved.")
                    else status.text="Could not display saved highlights. Notes are preserved."
                }}
        }
    }
    private fun saveAnnotation(id:String,pub:Publication,locator:Locator,note:String?,ticket:Long){
        if(id!=currentBookId||pub!==publication||ticket!=bookTicket)return
        lifecycleScope.launch{
            try{
                Annotations.add(applicationContext,id,pub,locator,note)
                if(ticket==bookTicket&&id==currentBookId){status.text=if(note==null)"Highlight saved." else "Note saved.";refreshAnnotations()}
            }catch(e:CancellationException){throw e}catch(e:Exception){if(ticket==bookTicket)status.text="Could not save this selection. Existing notes preserved."}
        }
    }
    private fun noteEditor(label:String,existing:String,save:(String)->Unit){
        val input=android.widget.EditText(this).apply{setText(existing);hint="Your note";minLines=3;maxLines=8
            filters=arrayOf(android.text.InputFilter.LengthFilter(4000));setTextColor(style.paper().ink);setHintTextColor(style.paper().muted)}
        dialogBuilder().setTitle(label).setView(input).setNegativeButton("Cancel",null)
            .setPositiveButton("Save"){_,_->save(input.text.toString())}.show()
    }
    private fun openAnnotations(){
        if(shelfOpen||visual==null||currentBookId==null)return
        checkpointReaderBeforeOverlay();contextMoved();cancelSearch();contentsOpen=false;bookmarksOpen=false;notesOpen=true
        annotationPanel.resetFilters()
        annotationPanel.show(if(annotationBookId==currentBookId)annotations else emptyList())
        refreshAnnotations();updateControls()
    }
    private fun closeAnnotations(){++moveSequence;notesOpen=false;updateControls();refreshFollowOnReveal()}
    private fun editAnnotation(markId:String){
        val id=currentBookId?:return
        val item=annotations.firstOrNull{it.id==markId}?:return
        val ticket=bookTicket
        noteEditor("Edit note",item.note){value->
            if(id!=currentBookId||ticket!=bookTicket)return@noteEditor
            lifecycleScope.launch{
                try{Annotations.edit(applicationContext,id,markId,value);if(ticket==bookTicket)refreshAnnotations()}
                catch(e:CancellationException){throw e}catch(e:Exception){if(ticket==bookTicket&&notesOpen)annotationPanel.notice("Could not save note.")}
            }
        }
    }
    private fun removeAnnotation(markId:String){
        val id=currentBookId?:return
        val item=annotations.firstOrNull{it.id==markId}?:return
        val ticket=bookTicket
        dialogBuilder().setTitle("Remove highlight and note?").setMessage(item.span.exactText.take(250))
            .setNegativeButton("Cancel",null).setPositiveButton("Remove"){_,_->
                if(id!=currentBookId||ticket!=bookTicket)return@setPositiveButton
                lifecycleScope.launch{
                    try{Annotations.remove(applicationContext,id,markId);if(ticket==bookTicket)refreshAnnotations()}
                    catch(e:CancellationException){throw e}catch(e:Exception){if(ticket==bookTicket&&notesOpen)annotationPanel.notice("Could not remove highlight.")}
                }
            }.show()
    }
    private fun exportNotebook(){
        if(!notesOpen||annotationBookId!=currentBookId||annotations.isEmpty())return
        exportNotesBytes=Annotations.export(title.text.toString(),annotations)
        try{notesExportPicker.launch("Quiet Read notes.txt")}catch(e:Exception){exportNotesBytes=null;annotationPanel.notice("No local file picker available.")}
    }
    private fun cancelManualTurn(){
        ++manualEpoch;manualTurn.cancel();manualSeekJob?.cancel();manualSeekJob=null;manualResumePending=false;unresolvedManualPage=null
        pageProbeJob?.cancel();pageProbeJob=null
    }
    private fun schedulePageProbe(page:ManualReadAlongTurn.Page){
        if(mode!=1||!follow||style.scroll()||manualTurn.pending())return
        val v=visual?:return;val id=currentBookId?:return
        pageProbeJob?.cancel();pageProbeJob=lifecycleScope.launch{
            delay(25) // run after the actual pagination callback's layout is committed
            if(visual!==v||renderedPage!=page||mode!=1||!follow||currentBookId!=id)return@launch
            val points=PageSpeechProbe.read(v,page.index)
            if(visual!==v||renderedPage!=page||mode!=1||!follow||currentBookId!=id)return@launch
            if(points.isNotEmpty()){pageSpeechPoints=points;pageSpeechHref=page.href;port?.visiblePages(id,points);android.util.Log.d("QuietNarration","page probe index="+page.index+" points="+points.map{it.page})}
        }
    }
    private fun manualPageCommitted(page:ManualReadAlongTurn.Page){
        val v=visual?:return;val id=currentBookId?:return;val control=port?:return
        if(mode!=1||!visible||shelfOpen||contentsOpen||searchOpen||bookmarksOpen||notesOpen)return
        val stateAtCommit=control.state.value
        if(stateAtCommit.bookId!=id){
            // An in-flight explicit Listen may follow the user's new page;
            // a failed or retired Listen cannot turn an ordinary swipe into Play.
            val starting=pending?.isActive==true||pendingStart?.bookId==id
            ++userTicket;pending?.cancel();pending=null;pendingStart=null
            if(starting){follow=true;beginVoice()}
            else initialListenFailed("Tap Listen to read this page.")
            return
        }
        val resume=manualResumePending||stateAtCommit.phase==NarrationService.Phase.PLAYING||stateAtCommit.phase==NarrationService.Phase.PREPARING
        manualResumePending=resume;unresolvedManualPage=null
        val epoch=++manualEpoch;manualSeekJob?.cancel();pageProbeJob?.cancel()
        follow=false;lastFollowed=null
        if(resume)control.freezeForPageSeek(id)
        manualSeekJob=lifecycleScope.launch{
            // Wait for the newly rendered page, not a guessed progression or old audio cursor.
            delay(55)
            if(epoch!=manualEpoch||visual!==v||(!style.scroll()&&renderedPage!=page)||mode!=1||currentBookId!=id)return@launch
            val points=if(style.scroll())PageSpeechProbe.current(v,page.index)else PageSpeechProbe.read(v,page.index)
            val exact=points.firstOrNull{it.page==page.index}
            val base=v.currentLocator.value
            if(epoch!=manualEpoch||visual!==v||(!style.scroll()&&renderedPage!=page)||mode!=1||currentBookId!=id)return@launch
            val current=control.state.value
            if(current.bookId!=id||base.href.toString().substringBefore('#')!=page.href)return@launch
            val anchor=exact?.locator(base)?:base
            // In paged mode do not pretend paragraph start is the selected
            // first word if the viewport does not settle. Leave old audio paused.
            if(exact==null||exact.selector.isBlank()){status.text="Page is still settling. Press Play to retry.";unresolvedManualPage=page;manualResumePending=false;follow=false;updateControls();return@launch}
            val playSelected=manualResumePending;manualResumePending=false
            lastFollowed=null;pageSpeechPoints=points;pageSpeechHref=page.href
            android.util.Log.d("QuietNarration","manual page commit index="+page.index+" exact="+(exact!=null)+" resume="+playSelected)
            control.restartAtPage(id,anchor,exact,points,playSelected)
            audio=control.state.value
            follow=true;updateControls()
        }
    }
    private fun awaitManualTurn(){
        val epoch=manualEpoch
        manualSeekJob?.cancel();manualSeekJob=lifecycleScope.launch{
            delay(950)
            // A drag that did not move a rendered page must not seek or detach.
            if(epoch==manualEpoch&&manualTurn.pending()){
                manualTurn.cancel();follow=true;lastFollowed=null;updateControls();showAudible()
            }
        }
    }
    private fun refreshFollowOnReveal(){
        if(mode!=1||!follow)return
        lastFollowed=null
        lifecycleScope.launch{showAudible()}
    }
    private suspend fun showAudible(){
        val v=visual?:return
        val locator=audio.audible?:return
        val edition=bookTicket
        val move=moveSequence
        val id=currentBookId
        fun owned()=mode==1&&follow&&visible&&visual===v&&bookTicket==edition&&moveSequence==move&&
            currentBookId==id&&audio.bookId==id&&audio.audible==locator&&
            !manualTurn.pending()&&!shelfOpen&&!contentsOpen&&!searchOpen&&!bookmarksOpen&&!notesOpen
        if(!owned())return
        val key=v to locator
        if(lastFollowed==key)return
        val start=SpokenAnchor.leading(locator)
        val page=renderedPage
        val href=locator.href.toString().substringBefore('#')
        val point=if(pageSpeechHref==href)pageSpeechPoints.firstOrNull{
            PageSpeechMatch.find(locator.text.highlight.orEmpty(),it)==0} else null
        val sameResource=page?.href==href
        val nextPage=point!=null&&page!=null&&point.page==page.index+1&&sameResource&&!style.scroll()
        // Exact boundary events have a cheap fast path. A known FUTURE boundary
        // does not show where a later audible word is; when alignment missed that
        // one event, ask about the actual leading word instead of silently freezing.
        val alreadyHere=!nextPage&&sameResource&&
            ((point!=null&&point.page==page?.index)||PageSpeechProbe.visible(v,start))
        // Geometry is asynchronous. A touch, new edition, hidden screen or
        // newer page callback while measuring retires this navigation request.
        if(!owned()||renderedPage!=page)return
        val accepted=when{
            nextPage->v.goForward(false)||v.go(start,false)
            alreadyHere->true
            else->v.go(start,false)
        }
        android.util.Log.d("QuietNarration","follow request t="+android.os.SystemClock.elapsedRealtime()+" accepted="+accepted)
        if(!accepted||!owned())return
        v.applyDecorations(listOf(Decoration("spoken",locator,Decoration.Style.Highlight(style.paper().highlight))),"spoken")
        if(owned())lastFollowed=key
    }
    private fun openVolumePageKeys(){
        val selected=if(VolumePageKeys.enabled(this))1 else 0
        dialogBuilder().setTitle("Volume buttons while reading")
            .setSingleChoiceItems(arrayOf("Normal volume controls","Page turns in silent paginated reading"),selected){dialog,which->
                pageKeyGate.clear()
                try{check(VolumePageKeys.save(this,which==1));status.text=if(which==1)"Volume ↓ next page, ↑ previous page. Audio and scrolling keep normal volume."else "Normal volume controls restored."}
                catch(e:Exception){status.text="Volume-button preference could not be saved."}
                dialog.dismiss()
            }.setNegativeButton("Cancel",null).show()
    }
    private fun pageKeyScope():PageKeyGate.Scope?{
        if(!::style.isInitialized||!visible||!hasWindowFocus()||mode!=0||style.scroll()||
            shelfOpen||contentsOpen||searchOpen||bookmarksOpen||notesOpen||visual==null||
            bookJob?.isActive==true||appearanceJob?.isActive==true||detourJob?.isActive==true||
            activeSelectionMode!=null||stopOnConnect||!VolumePageKeys.enabled(this))return null
        if((port?.state?.value?:audio).phase in listOf(NarrationService.Phase.PLAYING,NarrationService.Phase.PREPARING,NarrationService.Phase.PAUSED))return null
        if((getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager)?.isTouchExplorationEnabled==true)return null
        return currentBookId?.let{PageKeyGate.Scope(it,bookTicket,moveSequence)}
    }
    override fun onWindowFocusChanged(hasFocus:Boolean){
        super.onWindowFocusChanged(hasFocus)
        if(!hasFocus)pageKeyGate.clear()
    }
    override fun dispatchKeyEvent(event:KeyEvent):Boolean{
        if(event.keyCode!=KeyEvent.KEYCODE_VOLUME_UP&&event.keyCode!=KeyEvent.KEYCODE_VOLUME_DOWN)return super.dispatchKeyEvent(event)
        val decision=pageKeyGate.handle(event,pageKeyScope())
        if(decision==PageKeyGate.Decision.PASS)return super.dispatchKeyEvent(event)
        if(decision==PageKeyGate.Decision.FORWARD||decision==PageKeyGate.Decision.BACKWARD){
            val v=visual
            if(v!=null&&pageKeyScope()!=null){
                cancelCanvasMove();++moveSequence;contextMoved();silentPositionArmed=true
                val moved=runCatching{if(decision==PageKeyGate.Decision.FORWARD)v.goForward(true)else v.goBackward(true)}.getOrDefault(false)
                if(!moved)status.text="No further page in this direction."
            }
        }
        return true
    }
    override fun dispatchTouchEvent(event:MotionEvent):Boolean{
        if(event.actionMasked==MotionEvent.ACTION_DOWN)followGesture.cancel()
        if(event.actionMasked==MotionEvent.ACTION_DOWN&&!shelfOpen&&!contentsOpen&&!searchOpen&&!bookmarksOpen&&!notesOpen&&mode!=2&&::reader.isInitialized){
            val rect=android.graphics.Rect()
            if(reader.getGlobalVisibleRect(rect)&&rect.contains(event.rawX.toInt(),event.rawY.toInt())){
                // Invalidate pending source/AI context even before Navigator delivers a new locator.
                cancelCanvasMove();appearanceJob?.cancel();appearanceJob=null;++moveSequence;contextMoved()
                if(mode==1){
                    followGesture.down(event.rawX,event.rawY)
                } else silentPositionArmed=true
            }else followGesture.cancel()
        }else if(event.actionMasked==MotionEvent.ACTION_MOVE&&mode==1&&
            followGesture.moved(event.rawX,event.rawY,android.view.ViewConfiguration.get(this).scaledTouchSlop.toFloat())){
            // Suspend old automatic page jumps until actual swipe settles.
            ++manualEpoch;manualSeekJob?.cancel();manualTurn.begin(renderedPage);manualTurn.drag();follow=false;lastFollowed=null;updateControls()
        }else if(event.actionMasked==MotionEvent.ACTION_POINTER_DOWN||event.actionMasked==MotionEvent.ACTION_CANCEL){
            followGesture.cancel()
            if(manualTurn.pending()){
                manualTurn.cancel();follow=true;lastFollowed=null;updateControls()
            }
        }else if(event.actionMasked==MotionEvent.ACTION_UP){
            followGesture.cancel()
            val result=super.dispatchTouchEvent(event)
            if(manualTurn.pending()){
                val target=manualTurn.release()
                if(target!=null)manualPageCommitted(target)else if(style.scroll()){
                    manualTurn.cancel()
                    val p=renderedPage?:visual?.currentLocator?.value?.let{ManualReadAlongTurn.Page(it.href.toString().substringBefore('#'),0)}
                    if(p!=null)manualPageCommitted(p)else{follow=true;updateControls()}
                }else awaitManualTurn()
            }
            return result
        }
        return super.dispatchTouchEvent(event)
    }
}
