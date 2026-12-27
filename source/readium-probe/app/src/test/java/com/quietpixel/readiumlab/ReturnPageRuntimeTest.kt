package com.quietpixel.readiumlab

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReturnPageRuntimeTest{
    private fun texts(v:View):List<String> =if(v.visibility!=View.VISIBLE)emptyList() else if(v is TextView)listOf(v.text.toString()) else if(v is ViewGroup)(0 until v.childCount).flatMap{texts(v.getChildAt(it))} else emptyList()
    private val value=StoryCompanion.Return("“You are not going, I hope?” said Elizabeth.\nMr. Darcy bowed, and was silent.","Elizabeth has walked to Netherfield to look after Jane, who is ill. Miss Bingley mocks her muddy dress, but Darcy does not join in.",StoryCompanion.Pause(Place(0,5,3),6,StoryText.Pause.CHAPTER))
    private fun layout(v:View,w:Int,h:Int){v.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));v.layout(0,0,w,h)}
    @Test fun theCardShowsPlainFactsAndLeavesTheTopOfThePageClear(){
        for((quals,scale) in listOf("w411dp-h800dp-xhdpi" to 1f,"w320dp-h568dp-xhdpi" to 2f)){
            RuntimeEnvironment.setQualifiers(quals);RuntimeEnvironment.setFontScale(scale)
            val a=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible().get()
            var on=0;var listen=0
            val card=ReturnCard(a,{on++},{listen++},{});val host=FrameLayout(a).apply{setBackgroundColor(ReaderStyle.Paper.PAPER.back);addView(card,FrameLayout.LayoutParams(-1,-1))}
            card.appearance(ReaderStyle.Paper.PAPER);card.show(ReturnCard.away(3L*24*3600_000),value,false)
            val d=a.resources.displayMetrics;layout(host,d.widthPixels,d.heightPixels)
            val shown=texts(card)
            assertEquals("You were here 3 days ago",shown[0]);assertTrue(shown.contains("About 6 min to the end of this chapter"));assertTrue(shown.any{it.startsWith("Recap made on this phone")})
            val sheet=card.getChildAt(0);assertTrue("top of the page is covered",sheet.top>=d.heightPixels*0.37)
            fun find(v:View,t:String):View?=if(v is TextView&&v.text.toString()==t)v else if(v is ViewGroup)(0 until v.childCount).firstNotNullOfOrNull{find(v.getChildAt(it),t)} else null
            for(t in listOf("Read on","Listen")){val b=find(card,t)!!;assertTrue(b.height>=48*d.density-1);val r=android.graphics.Rect();host.offsetDescendantRectToMyCoords(b,r.apply{set(0,0,b.width,b.height)});assertTrue("$t off screen $r",r.right<=host.width&&r.bottom<=host.height);b.performClick()}
            assertEquals(1,on);assertEquals(1,listen)
            System.getProperty("java.io.tmpdir")?.let{dir->val b=Bitmap.createBitmap(host.width,host.height,Bitmap.Config.ARGB_8888);host.draw(Canvas(b));java.io.File(dir,"return-card-${scale.toInt()}.png").outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)}}
            card.setRecap(null);assertFalse(texts(card).any{it.startsWith("Recap made")})
        }
        RuntimeEnvironment.setQualifiers("w411dp-h800dp-xhdpi");RuntimeEnvironment.setFontScale(1f)
    }
    @Test fun layoutEventsKeepTheCardAndTheFirstRealPageTurnClosesIt(){
        val a=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible().get()
        val page=MainActivity::class.java.getDeclaredField("returning").apply{isAccessible=true}.get(a) as ReturnPage
        val card=ReturnPage::class.java.getDeclaredField("card").apply{isAccessible=true}.get(page) as ReturnCard
        assertFalse(page.showing)
        card.show("yesterday",value,false);assertTrue(page.showing)
        page.pageTurned("p0",false);page.pageTurned("p7",false);page.pageTurned("p7",true);assertTrue(page.showing)
        page.pageTurned("p8",true);assertFalse(page.showing)
    }
    @Test fun theNextLinesWidgetShowsTextOnlyWhileItIsPlacedAndNeverForAHiddenBook(){
        val ctx=RuntimeEnvironment.getApplication();val id="c".repeat(64)
        NextLines.save(ctx,id,"It was a bright cold day.");assertNull(NextLines.text(ctx))
        NextLinesWidget().onEnabled(ctx);NextLines.save(ctx,id,"It was a bright cold day.")
        fun widget()=texts(NextLines.views(ctx).apply(ctx,FrameLayout(ctx)))
        assertEquals(listOf("It was a bright cold day."),widget())
        runBlocking{ShelfVisibility.set(ctx,id,true)};assertEquals(listOf("Continue reading"),widget());runBlocking{ShelfVisibility.set(ctx,id,false)}
        NextLinesWidget().onDisabled(ctx);NextLinesWidget().onEnabled(ctx);assertNull("removal erases the words",NextLines.text(ctx))
        NextLinesWidget().onDisabled(ctx)
        assertEquals(listOf("Continue reading"),texts(ContinueReadingPortal.views(ctx).apply(ctx,FrameLayout(ctx))))
    }
    @Test fun aBookmarkMadeForTheParagraphStillCountsOnItsPageButNotInABackup(){
        val p="It is a truth universally acknowledged, that a single man in possession of a good fortune must be in want of a wife."
        fun loc(t:Locator.Text,href:String="c1.xhtml")=Locator(Url(href)!!,MediaType.XHTML,text=t)
        val old=FixtureJournal.Mark("m",loc(Locator.Text(highlight=p)),"x")
        val now=loc(Locator.Text(before="universally acknowledged, that a ",highlight="single",after=" man in possession of a good fortune"))
        assertSame(old,BookmarkPlace.onPage(listOf(old),now));assertNull(BookmarkPlace.find(listOf(old),now))
        assertNull(BookmarkPlace.onPage(listOf(old),loc(now.text,"c2.xhtml")))
        assertEquals("single man in possession of a good fortune",BookmarkPlace.name(now,1))
    }
}
