package com.quietpixel.readiumlab;
import java.util.*;

/**
 * Executable reference reducer for a single-book semantic reading/audio position.
 * Android player and renderer adapters are deliberately not part of this host test.
 * Every source anchor is resolved against the same immutable publication revision.
 */
public final class Continuity {
    enum Mode { READ, IMMERSIVE, LISTEN }
    record Anchor(String bookRevision, String spineHref, String sourceSentenceId, int characterOffset) {
        Anchor {
            if (bookRevision == null || bookRevision.isBlank() || spineHref == null || spineHref.isBlank()
                    || sourceSentenceId == null || sourceSentenceId.isBlank() || characterOffset < 0)
                throw new IllegalArgumentException("Invalid semantic anchor");
        }
    }
    record Bookmark(String id, Anchor anchor, String label) {}
    record State(Mode mode, Anchor cursor, boolean playing, boolean followText,
                 long generation, long eventSequence, List<Bookmark> bookmarks) {
        State {
            Objects.requireNonNull(mode); Objects.requireNonNull(cursor);
            bookmarks = List.copyOf(bookmarks);
            if (mode == Mode.READ && playing) throw new IllegalArgumentException("Silent reading cannot be playing");
        }
    }
    static State start(Anchor cursor) {
        return new State(Mode.READ, cursor, false, false, 0, -1, List.of());
    }
    private static void sameBook(State s, Anchor next) {
        if (!s.cursor.bookRevision.equals(next.bookRevision))
            throw new IllegalArgumentException("Cannot silently move across publication revisions");
    }
    /** A new generation invalidates outstanding synthesis/playback callbacks. */
    static State mode(State s, Mode next) {
        if (s.mode == next) return s;
        boolean sameAudioSession = s.mode != Mode.READ && next != Mode.READ;
        return new State(next, s.cursor, next != Mode.READ && s.playing,
                next == Mode.IMMERSIVE, sameAudioSession ? s.generation : s.generation + 1,
                sameAudioSession ? s.eventSequence : -1, s.bookmarks);
    }
    static State play(State s) {
        if (s.mode == Mode.READ) throw new IllegalStateException("Choose a listening mode before play");
        if (s.playing) return s;
        return new State(s.mode, s.cursor, true, s.followText, s.generation+1, -1, s.bookmarks);
    }
    static State pause(State s) {
        if (!s.playing) return s;
        return new State(s.mode, s.cursor, false, s.followText, s.generation+1, -1, s.bookmarks);
    }
    // Call only after actual audible playback reaches anchor, never merely after synthesis.
    static State audiblePosition(State s, long generation, long eventSequence, Anchor heard) {
        if (!s.playing || generation != s.generation || eventSequence <= s.eventSequence || s.mode == Mode.READ) return s;
        sameBook(s, heard);
        return new State(s.mode, heard, true, s.followText, generation, eventSequence, s.bookmarks);
    }
    // Visual scroll while listening does not change the audible truth; explicit seek does.
    static State visiblePosition(State s, Anchor displayed, boolean manual) {
        sameBook(s, displayed);
        if (s.mode == Mode.READ) return new State(s.mode, displayed, false, false, s.generation, s.eventSequence, s.bookmarks);
        if (manual && s.mode == Mode.IMMERSIVE)
            return new State(s.mode, s.cursor, s.playing, false, s.generation, s.eventSequence, s.bookmarks);
        return s;
    }
    static State refollow(State s) {
        return new State(s.mode, s.cursor, s.playing, s.mode == Mode.IMMERSIVE, s.generation, s.eventSequence, s.bookmarks);
    }
    static State seek(State s, Anchor target) {
        sameBook(s, target);
        return new State(s.mode, target, s.playing, s.mode == Mode.IMMERSIVE, s.generation+1, -1, s.bookmarks);
    }
    // Voice replacement keeps position, and invalidates late callbacks from old voice.
    static State switchVoice(State s) {
        return new State(s.mode, s.cursor, s.playing, s.followText, s.generation+1, -1, s.bookmarks);
    }
    static State failure(State s, long generation) {
        if (generation != s.generation) return s;
        return pause(s); // preserves last heard anchor and avoids silent retry/online fallback.
    }
    static State mark(State s, String id, String label) {
        if (id == null || id.isBlank() || s.bookmarks.stream().anyMatch(b -> b.id.equals(id)))
            throw new IllegalArgumentException("Bookmark must have a unique ID");
        ArrayList<Bookmark> list = new ArrayList<>(s.bookmarks);
        list.add(new Bookmark(id, s.cursor, label == null ? "" : label));
        return new State(s.mode, s.cursor, s.playing, s.followText, s.generation, s.eventSequence, list);
    }
    static State jumpToBookmark(State s, String id) {
        Bookmark b = s.bookmarks.stream().filter(x -> x.id.equals(id)).findFirst().orElseThrow();
        return seek(s,b.anchor);
    }
    // Durable restoration starts paused, never auto-plays on process launch.
    static State restore(State stored) {
        return new State(stored.mode, stored.cursor, false, stored.mode == Mode.IMMERSIVE,
                stored.generation+1, -1, stored.bookmarks);
    }
}
