package com.quietpixel.readiumlab;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Exact UTF-16 ranges into the unchanged source. Normal words are never split.
 * Oversized standalone tokens prefer a natural punctuation boundary, otherwise
 * a character/grapheme boundary. Forced cuts use the character iterator and never bisect a surrogate. */
public final class SpeechSegments {
    public static final int MAX_SEGMENT = 460;
    static final int MAX_OVERSIZED_TOKEN_SEGMENT = 180;
    public record Segment(int start, int end) {}

    private static boolean space(char c) {
        return Character.isWhitespace(c)||Character.isSpaceChar(c)||c=='\u200b';
    }

    /** Only conventional, standalone ornamental scene-break glyphs. Do not skip
     * prose, numbers, mathematical expressions, a single footnote mark or an
     * ellipsis. In-prose symbols remain untouched. No source text is changed. */
    static boolean standaloneDivider(String text) {
        int glyph=-1,count=0;
        for(int offset=0;offset<text.length();){
            int cp=text.codePointAt(offset);
            offset+=Character.charCount(cp);
            if(Character.isWhitespace(cp)||Character.isSpaceChar(cp)||cp==0x200b)continue;
            if(cp!='*'&&cp!=0x2022&&cp!=0x00b7&&cp!=0x2014&&cp!='_'&&cp!='-'&&cp!=0x2042)return false;
            if(glyph<0)glyph=cp;
            if(cp!=glyph)return false;
            count++;
        }
        return glyph==0x2042&&count==1||count>=3;
    }

    private static boolean naturalBreak(char c) {
        return c=='/'||c=='?'||c=='&'||c=='='||c=='-'||c=='_'||c=='.'||c==','||c==';'||c==':';
    }

    private static int oversizedBoundary(String text,int start,int limit,BreakIterator boundaries) {
        // Prefer a meaningful separator near the end; never bisect a grapheme.
        int earliest=Math.max(start+1,limit-64);
        for(int cut=limit;cut>=earliest;cut--){
            if(naturalBreak(text.charAt(cut-1))&&boundaries.isBoundary(cut))return cut;
        }
        int cut=boundaries.isBoundary(limit)?limit:boundaries.preceding(limit);
        if(cut<=start){
            // A single large grapheme may exceed the preferred size. Preserve it
            // whole when it still fits the engine's hard input bound.
            cut=boundaries.following(start);
            if(cut==BreakIterator.DONE||cut-start>MAX_SEGMENT)
                throw new IllegalArgumentException("Oversized indivisible text cluster");
        }
        return cut;
    }

    /**
     * Smaller exact spoken ranges give the renderer a real new anchor during
     * long sentences. Prefer sentence punctuation, then a natural clause
     * or word boundary. Never manufacture per-word timestamps.
     * Unbroken pathological tokens keep the existing grapheme-safe policy.
     */
    public static List<Segment> narration(String text, String language) {
        List<Segment> safe=split(text);
        if(safe.isEmpty())return safe;
        BreakIterator sentences=BreakIterator.getSentenceInstance(Locale.forLanguageTag(language));
        List<Segment> result=new ArrayList<>();
        for(Segment outer:safe){
            String piece=text.substring(outer.start(),outer.end());
            if(piece.chars().noneMatch(c->space((char)c))){
                result.add(outer);continue;
            }
            sentences.setText(piece);
            int from=sentences.first();
            for(int to=sentences.next();to!=BreakIterator.DONE;from=to,to=sentences.next()){
                int start=outer.start()+from;
                int limit=outer.start()+to;
                while(start<limit&&space(text.charAt(start)))start++;
                while(limit>start&&space(text.charAt(limit-1)))limit--;
                while(start<limit){
                    int end=limit;
                    if(limit-start>160){
                        int candidate=start+160;
                        while(candidate>start&&!space(text.charAt(candidate)))candidate--;
                        if(candidate>start){
                            end=candidate;
                            // Prefer punctuation inside the latter half of a phrase.
                            for(int c=candidate;c>start+80;c--){
                                if(space(text.charAt(c))&&",;:—–".indexOf(text.charAt(c-1))>=0){end=c;break;}
                            }
                        }
                    }
                    while(end>start&&space(text.charAt(end-1)))end--;
                    if(end<=start)throw new IllegalArgumentException("Invalid narration phrase");
                    result.add(new Segment(start,end));
                    start=end;
                    while(start<limit&&space(text.charAt(start)))start++;
                }
            }
        }
        return List.copyOf(result);
    }

    /** Longer prosodic contexts independent of display page geometry.
     * Preserve whole sentences within the engine cap, pack adjacent complete
     * sentences into a bounded context, and only split pathological oversize
     * sentences/tokens with the existing safe text policy. */
    public static List<Segment> contextual(String text,String language,int idealSize) {
        if(text==null||text.length()>100000||idealSize<80||idealSize>MAX_SEGMENT)
            throw new IllegalArgumentException("invalid context");
        if(standaloneDivider(text))return List.of();
        BreakIterator sentences=BreakIterator.getSentenceInstance(Locale.forLanguageTag(language));
        sentences.setText(text);
        List<Segment> out=new ArrayList<>();
        int groupStart=-1,groupEnd=-1;
        for(int from=sentences.first(),to=sentences.next();to!=BreakIterator.DONE;from=to,to=sentences.next()){
            int start=from,end=to;while(start<end&&space(text.charAt(start)))start++;while(end>start&&space(text.charAt(end-1)))end--;
            if(start==end)continue;
            if(end-start>MAX_SEGMENT){
                if(groupStart>=0){out.add(new Segment(groupStart,groupEnd));groupStart=-1;}
                for(Segment safe:split(text.substring(start,end)))out.add(new Segment(start+safe.start(),start+safe.end()));
                continue;
            }
            if(groupStart<0){groupStart=start;groupEnd=end;}
            else if(end-groupStart<=idealSize){groupEnd=end;}
            else {out.add(new Segment(groupStart,groupEnd));groupStart=start;groupEnd=end;}
        }
        if(groupStart>=0)out.add(new Segment(groupStart,groupEnd));
        return List.copyOf(out);
    }

    public static List<Segment> split(String text) {
        if (text == null || text.length() > 100000) throw new IllegalArgumentException("invalid utterance");
        if(standaloneDivider(text))return List.of();
        List<Segment> out = new ArrayList<>();
        BreakIterator boundaries=null;
        int start=0,fragmentedTokenEnd=-1;
        while(start<text.length()){
            while(start<text.length()&&space(text.charAt(start)))start++;
            if(start==text.length())break;
            int end;
            if(fragmentedTokenEnd>start){
                // Keep every continuation of this pathological token bounded,
                // instead of producing a giant second chunk after a small first.
                int limit=Math.min(start+MAX_OVERSIZED_TOKEN_SEGMENT,fragmentedTokenEnd);
                end=limit==fragmentedTokenEnd?limit:oversizedBoundary(text,start,limit,boundaries);
            }else{
                end=Math.min(start+MAX_SEGMENT,text.length());
                if(end<text.length()&&!space(text.charAt(end))){
                    int cut=end;
                    while(cut>start&&!space(text.charAt(cut)))cut--;
                    if(cut>start)end=cut;
                    else{
                        if(boundaries==null){
                            boundaries=BreakIterator.getCharacterInstance(Locale.ROOT);
                            boundaries.setText(text);
                        }
                        fragmentedTokenEnd=end;
                        while(fragmentedTokenEnd<text.length()&&!space(text.charAt(fragmentedTokenEnd)))fragmentedTokenEnd++;
                        end=oversizedBoundary(text,start,Math.min(start+MAX_OVERSIZED_TOKEN_SEGMENT,fragmentedTokenEnd),boundaries);
                    }
                }
            }
            while(end>start&&space(text.charAt(end-1)))end--;
            if(end==start)throw new IllegalArgumentException("empty segment");
            // Sanity guard independent of the platform's character iterator.
            if(end<text.length()&&Character.isHighSurrogate(text.charAt(end-1))&&Character.isLowSurrogate(text.charAt(end)))
                throw new IllegalArgumentException("Invalid text boundary");
            out.add(new Segment(start,end));start=end;
        }
        return List.copyOf(out);
    }
}
