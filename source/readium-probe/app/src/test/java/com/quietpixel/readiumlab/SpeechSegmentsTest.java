package com.quietpixel.readiumlab;

import static org.junit.Assert.*;
import java.util.List;
import java.text.BreakIterator;
import java.util.Locale;
import org.junit.Test;

public class SpeechSegmentsTest {
    private static String content(String s){
        StringBuilder b=new StringBuilder();
        s.codePoints().filter(cp->!Character.isWhitespace(cp)&&!Character.isSpaceChar(cp)&&cp!=0x200b).forEach(b::appendCodePoint);
        return b.toString();
    }
    private static List<SpeechSegments.Segment> intact(String text){
        List<SpeechSegments.Segment> segments=SpeechSegments.split(text);
        StringBuilder result=new StringBuilder();
        int previous=0;
        for(var segment:segments){
            assertTrue(segment.start()>=previous);
            assertTrue(segment.end()>segment.start());
            assertTrue(segment.end()-segment.start()<=SpeechSegments.MAX_SEGMENT);
            if(segment.start()>0)assertFalse(Character.isLowSurrogate(text.charAt(segment.start())));
            if(segment.end()<text.length())assertFalse(Character.isLowSurrogate(text.charAt(segment.end())));
            assertEquals("",content(text.substring(previous,segment.start())));
            result.append(text,segment.start(),segment.end());
            previous=segment.end();
        }
        assertEquals("",content(text.substring(previous)));
        assertEquals(content(text),content(result.toString()));
        return segments;
    }
    @Test public void emptyUnicodeSpacingAndStandaloneDividersDoNotNarrate(){
        for(String text:List.of(""," \t\u00a0\u202f\u2007\u200b\n","***","* * *","• • •","· · ·","— — —","___","---","⁂"))
            assertTrue(text,SpeechSegments.split(text).isEmpty());
    }
    @Test public void substantivePunctuationNumbersAndEmbeddedDecorationsRemainExact(){
        for(String text:List.of("—","*","**","...","$","−$100.50","x² + y² = z²","2026","* — *","Start. *** End.","☀","¿Cuánto costó?"))
            assertEquals(text, text.substring(intact(text).get(0).start(),intact(text).get(0).end()));
    }
    @Test public void unicodeWhitespaceBreaksLongNormalTextWithoutChangingItsContent(){
        String text=("A\u00a0quiet\u202fpage\u2007can\u200bstill be read. ").repeat(75);
        var segments=intact(text);
        assertTrue(segments.size()>1);
        for(var s:segments) if(s.end()<text.length()){
            char following=text.charAt(s.end());
            assertTrue(Character.isWhitespace(following)||Character.isSpaceChar(following)||following==0x200b);
        }
    }
    @Test public void hugeUnbrokenUrlUsesNaturalBoundariesAndNeverLosesText(){
        String text="https://example.org/"+("chapter-12/section_3?part=abc&").repeat(36);
        var segments=intact(text);
        assertTrue(segments.size()>1);
        for(var s:segments){
            assertTrue(s.end()-s.start()<=SpeechSegments.MAX_OVERSIZED_TOKEN_SEGMENT);
            if(s.end()<text.length())assertTrue("/?&=-_.,;:".indexOf(text.charAt(s.end()-1))>=0);
        }
    }
    @Test public void pathologicalLongTokenUsesRealCharacterBoundaries(){
        for(String text:List.of("x"+"a\u0301".repeat(360),"x"+"👩‍💻".repeat(200),"x".repeat(1100))){
            var segments=intact(text);assertTrue(segments.size()>1);
            var boundaries=BreakIterator.getCharacterInstance(Locale.ROOT);boundaries.setText(text);
            for(var s:segments){assertTrue(boundaries.isBoundary(s.start()));assertTrue(boundaries.isBoundary(s.end()));}
        }
    }
    @Test public void indivisibleOversizedClusterFailsWithoutManufacturingRanges(){
        assertThrows(IllegalArgumentException.class,()->SpeechSegments.split("a"+"\u0301".repeat(500)));
        String fits="a"+"\u0301".repeat(210)+"x".repeat(320);
        var fitting=intact(fits);
        assertEquals(211,fitting.get(0).end());
        assertTrue(fitting.get(0).end()<=SpeechSegments.MAX_SEGMENT);
        assertThrows(IllegalArgumentException.class,()->SpeechSegments.split("x".repeat(100001)));
        assertThrows(IllegalArgumentException.class,()->SpeechSegments.split(null));
    }
}
