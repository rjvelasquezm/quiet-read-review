package com.quietpixel.readiumlab;

/** A playback receipt is admissible only after every synthesized segment reached its actual
 * audio playback head end AND matched the current navigation utterance in a live session.
 * This does not prove that a person heard or understood the audio. */
final class PlaybackEvidenceGate {
    private PlaybackEvidenceGate(){}
    static boolean completedAll(boolean started,int segments,int completed,boolean canceled,boolean valid){
        return started&&segments>0&&completed==segments&&!canceled&&valid;
    }
    static boolean matches(String completedText,String currentUtterance,
                           boolean optedIn,boolean currentSession,boolean playing,boolean hasLocator){
        if(!optedIn||!currentSession||!playing||!hasLocator||completedText==null||currentUtterance==null)return false;
        String a=normalize(completedText), b=normalize(currentUtterance);
        return a.length()>=8&&a.length()<=5000&&!a.isBlank()&&a.equals(b);
    }
    static String normalize(String s){return s.replaceAll("[\\s\\u00A0\\u2007\\u202F]+"," ").trim();}
}
