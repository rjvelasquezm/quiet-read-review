package com.quietpixel.readiumlab

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
class StoryCompanionTest{
    private fun para(c:Int,i:Int)="Section $c paragraph $i tells that the keeper walked along the shore and thought of home. ".repeat(6).trim()
    private val book=(0..3).map{c->listOf("CHAPTER ${c+1}")+(1..30).map{para(c,it)}}
    private inner class Rig(scope:CoroutineScope,initial:StoryNotes=StoryNotes(),val reply:(String,String)->StoryModel.Reply){
        var clock=1_000_000L;val inputs=ArrayList<String>();var saved:StoryNotes?=null;var available=true
        val c=StoryCompanion("a".repeat(64),scope,"en",4,{book[it]},initial,{saved=StoryNotes.decode(it.encode())},{if(available)StoryModel{i,s,_->inputs+=s;reply(i,s)} else null},{clock})
        suspend fun read(from:Place,pages:Int,step:Int=3):Place{
            var p=from;repeat(pages){clock+=60_000;p=if(p.para+step<=30)p.copy(para=p.para+step) else Place(p.spine+1,1,0);c.moved(p)};return p
        }
    }
    private val good=StoryModel.Reply.Text("The keeper walks along the shore and thinks of home.")
    private fun run(block:suspend CoroutineScope.()->Unit)=runBlocking{withTimeout(20_000){block()}}
    private suspend fun settle(){repeat(200){yield()}}

    @Test fun theModelNeverSeesTextAtOrAfterThePlace()=run{
        val r=Rig(this){_,_->good};r.c.opened(Place(0,1,0));val at=r.read(Place(0,1,0),8);r.c.prepare();settle()
        assertTrue(r.inputs.isNotEmpty())
        for(i in at.para..30)assertTrue("paragraph $i leaked",r.inputs.none{"Section 0 paragraph $i " in it})
        assertTrue(r.saved!!.notes.isNotEmpty());assertTrue(r.saved!!.notes.all{it.to<=at});assertEquals(at,r.saved!!.recaps.last().upTo)
        assertTrue("fits the model window",r.inputs.all{it.length<=7600})
        r.c.close()
    }
    @Test fun goingBackNeverRevealsALaterRecapOrNote()=run{
        val r=Rig(this){_,_->good};r.c.opened(Place(0,1,0));r.read(Place(0,1,0),8);r.c.prepare();settle()
        val early=Place(0,2,0);r.clock+=60_000;r.c.moved(early)
        assertNull(r.c.returning(early).recap);assertTrue(r.c.state.notesBefore(early).isEmpty())
        r.c.close()
    }
    @Test fun aJumpAheadIsNotSummarisedAndAnOldRecapIsNotShownThere()=run{
        val r=Rig(this){_,_->good};r.c.opened(Place(0,1,0));r.read(Place(0,1,0),8);r.c.prepare();settle();r.inputs.clear()
        val far=Place(3,20,0);r.clock+=60_000;r.c.moved(far);r.c.prepare();settle()
        assertTrue(r.inputs.isEmpty());assertNull(r.c.returning(far).recap);assertNotNull(r.c.returning(far).lastLines)
        r.c.close()
    }
    @Test fun busyBacksOffAndFailureLeavesTheRestWorking()=run{
        var n=0;val r=Rig(this){_,_->n++;StoryModel.Reply.Later(600_000)}
        r.c.opened(Place(0,1,0));val at=r.read(Place(0,1,0),8);r.c.prepare();settle();r.c.prepare();settle()
        assertEquals(1,n);r.clock+=601_000;r.c.prepare();settle();assertEquals(2,n)
        val back=r.c.returning(at);assertNull(back.recap);assertNotNull(back.lastLines);assertNotNull(back.pause)
        r.c.close()
    }
    @Test fun refusedOutputIsNeitherShownNorAskedForever()=run{
        val r=Rig(this){_,_->StoryModel.Reply.Text("Captain Ahab hunts the whale and the ship sinks in the end.")}
        r.c.opened(Place(0,1,0));r.read(Place(0,1,0),8);repeat(6){r.c.prepare();settle()}
        assertTrue(r.c.state.notes.isEmpty()&&r.c.state.recaps.isEmpty());assertTrue("${r.inputs.size}",r.inputs.size<=6)
        r.c.close()
    }
    @Test fun interruptingCancelsTheRequestInProgress()=run{
        var cancelled=false
        val c=StoryCompanion("a".repeat(64),this,"en",4,{book[it]},StoryNotes(),{},{StoryModel{_,_,_->try{awaitCancellation()}finally{cancelled=true}}},{5L})
        c.opened(Place(0,20,0));c.prepare();settle();c.interrupt();settle();assertTrue(cancelled);c.close()
    }
    @Test fun aChapterOpeningRecallsTheEndOfThePreviousChapter()=run{
        val r=Rig(this){_,_->good};assertTrue(r.c.returning(Place(1,0,0)).lastLines!!.contains("Section 0 paragraph 30"));r.c.close()
    }
    @Test fun whoLooksOnlyBackwardsAcrossChapters()=run{
        val r=Rig(this){_,_->good};val w=r.c.who("keeper",Place(2,3,0))
        assertEquals(0,w.first!!.place.spine);assertTrue(w.recent.all{it.place<Place(2,3,0)});assertNull(r.c.who("Ahab",Place(2,3,0)).first);r.c.close()
    }
    @Test fun notesSurviveARestartAndADamagedFileStartsAgain(){
        val ctx=RuntimeEnvironment.getApplication();val id="b".repeat(64)
        val t=ReadingTrail(listOf(Place(0,1,0) to Place(0,9,4)),17.0)
        val s=StoryNotes(t).with(StoryNotes.Note(Place(0,1,0),Place(0,5,0),"A note.")).with(StoryNotes.Recap(Place(0,9,4),"A recap."))
        StoryNotes.write(ctx,id,s.encode());assertEquals(s.encode(),StoryNotes.read(ctx,id).encode())
        java.io.File(ctx.noBackupFilesDir,"story-notes/$id.json").writeText("{broken")
        assertTrue(StoryNotes.read(ctx,id).notes.isEmpty())
    }
}
