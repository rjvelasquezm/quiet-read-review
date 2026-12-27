package com.quietpixel.readiumlab

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class CursorAuthorityRuntimeTest {
    @Test fun persistedCursorRejectsOldRouteAndSilentActivityCallbackDuringNarration()=runBlocking {
        val app=RuntimeEnvironment.getApplication();FixtureStore.ensure(app)
        val book=FixtureStore.shelf.value.single{it.sample}
        val pub=FixtureStore.open(app,book.id)
        val first=requireNotNull(pub.locatorFromLink(pub.readingOrder.first()))
        val selected=requireNotNull(pub.locatorFromLink(pub.readingOrder.last()))
        val stale=first.copy(text=Locator.Text(highlight="Stale visual callback"))
        val actual=selected.copy(text=Locator.Text(highlight="First actual selected phrase"))
        var voice:CursorAuthority.Ticket?=null
        try{
            FixtureStore.position(book.id,first)
            val old=FixtureStore.claimNarrationCursor(book.id);voice=old
            FixtureStore.positionFromNarration(old,first)
            FixtureStore.position(book.id,stale)
            assertEquals(first,FixtureStore.snapshot(book.id)?.locator)
            // Same book, new explicit page seek, old controller teardown or
            // asynchronous location signal cannot regain persistence ownership.
            val fresh=FixtureStore.claimNarrationCursor(book.id);voice=fresh
            FixtureStore.positionFromNarration(fresh,selected)
            FixtureStore.releaseNarrationCursor(old)
            FixtureStore.positionFromNarration(old,stale)
            FixtureStore.position(book.id,first)
            assertEquals(selected,FixtureStore.snapshot(book.id)?.locator)
            FixtureStore.positionFromNarration(fresh,actual)
            assertEquals(actual,FixtureStore.snapshot(book.id)?.locator)
            FixtureStore.releaseNarrationCursor(fresh);voice=null
            FixtureStore.position(book.id,selected)
            FixtureStore.positionFromNarration(fresh,stale)
            assertEquals(selected,FixtureStore.snapshot(book.id)?.locator)
        }finally{FixtureStore.releaseNarrationCursor(voice);pub.close()}
    }
}
