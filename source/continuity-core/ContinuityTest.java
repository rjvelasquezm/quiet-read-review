public final class ContinuityTest {
    static int passed;
    static void check(boolean b, String name) { if (!b) throw new AssertionError(name); passed++; }
    static Continuity.Anchor a(String ch, String id, int i) { return new Continuity.Anchor("revision-sha256",ch,id,i); }
    static void reject(Runnable r, String name) {
        try { r.run(); throw new AssertionError(name); } catch (IllegalArgumentException e) { passed++; }
    }
    public static void main(String[] args) {
        var s0=Continuity.start(a("c1.xhtml","same-phrase-1",0));
        var s=Continuity.visiblePosition(s0,a("c1.xhtml","same-phrase-2",5),true);
        check(s.cursor().sourceSentenceId().equals("same-phrase-2"),"visual updates correct repeated sentence ID");
        var s2=Continuity.mark(s,"b1","Morning");
        var imm=Continuity.mode(s2,Continuity.Mode.IMMERSIVE);
        check(imm.cursor().equals(s.cursor()) && imm.followText(),"start immersion from original cursor");
        check(!imm.playing(),"no autoplay on mode change from silent");
        var play=Continuity.play(imm);
        var g=play.generation();
        // Simulate scrolling away while audio continues.
        var away=Continuity.visiblePosition(play,a("c2.xhtml","same-phrase-1",0),true);
        check(!away.followText()&&away.cursor().equals(play.cursor()),"manual scroll does not destroy playhead");
        var heard=Continuity.audiblePosition(away,g,1,a("c1.xhtml","same-phrase-2",7));
        check(heard.cursor().characterOffset()==7,"played text advances cursor");
        var follow=Continuity.refollow(heard);
        check(follow.followText()&&follow.cursor().equals(heard.cursor()),"follow restores audible position");
        var audio=Continuity.mode(follow,Continuity.Mode.LISTEN);
        check(audio.playing()&&!audio.followText()&&audio.cursor().equals(heard.cursor()),"switch to listening retains audio anchor");
        check(audio.generation()==g,"listen and immersive share running playback generation");
        check(Continuity.audiblePosition(audio,g,0,a("c2.xhtml","same-phrase-1",0)).equals(audio),"out-of-order audible callbacks ignored");
        audio=Continuity.audiblePosition(audio,audio.generation(),2,a("c2.xhtml","same-phrase-1",9));
        check(audio.cursor().spineHref().equals("c2.xhtml"),"chapter boundary correct");
        var switched=Continuity.switchVoice(audio);
        check(switched.cursor().equals(audio.cursor()),"different voice, same position");
        check(Continuity.audiblePosition(switched,audio.generation(),3,a("c2.xhtml","same-phrase-1",42)).equals(switched),"old-voice callback ignored");
        var failed=Continuity.failure(switched,switched.generation());
        check(!failed.playing()&&failed.cursor().equals(switched.cursor()),"failure pauses without losing position");
        var read=Continuity.mode(failed,Continuity.Mode.READ);
        check(read.cursor().equals(failed.cursor())&&!read.playing(),"pure reading opens heard sentence");
        var marked=Continuity.mark(read,"b2","Walk");
        check(marked.bookmarks().size()==2 && marked.bookmarks().get(0).anchor().equals(s.cursor()),"bookmarks independent of progress");
        var back=Continuity.jumpToBookmark(marked,"b1");
        check(back.cursor().equals(s.cursor())&&back.bookmarks().size()==2,"jump back exact saved anchor");
        var restored=Continuity.restore(Continuity.play(Continuity.mode(back,Continuity.Mode.LISTEN)));
        check(!restored.playing()&&restored.cursor().equals(back.cursor())&&restored.bookmarks().size()==2,"restart preserves position and bookmarks, paused");
        var other=new Continuity.Anchor("other-revision","c1.xhtml","same-phrase-2",0);
        reject(()->Continuity.seek(restored,other),"different edition must not auto-map");
        reject(()->Continuity.mark(restored,"b1","Duplicate"),"no overwriting bookmark");
        System.out.println(passed+" continuity assertions passed (host reducer only).");
    }
}
