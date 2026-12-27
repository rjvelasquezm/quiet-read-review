package com.quietpixel.readiumlab;
import org.junit.Test;
import static org.junit.Assert.*;
public class ContextualSpeechAlignmentTest {
 @Test public void contextualSpeechPreservesLongSentenceBeyondOld160CharacterCut(){
  String s="The traveler carried a small letter in his pocket, but when he reached the station he discovered that the person waiting for him had already read the letter and knew exactly why he had come.";
  var spans=SpeechSegments.contextual(s,"en",240);
  assertEquals(1,spans.size());assertEquals(s,s.substring(spans.get(0).start(),spans.get(0).end()));
 }
 @Test public void contextualSpeechPacksNaturalSentenceBoundaries(){
  String s="A woman waited at the railway station. Her brother had already gone. She could see the train approaching.";
  var spans=SpeechSegments.contextual(s,"en",240);
  assertEquals(1,spans.size());assertEquals(s.length(),spans.get(0).end());
 }
 @Test public void alignedRecognizedSubwordsUseActualTimestampsAndSourceOffsets(){
  String s="El viajero llegó.";
  var marks=SpeechAlignment.map(s,new String[]{" El"," via","jero"," llegó","."},new float[]{.13f,.32f,.43f,.77f,.99f},10000,12000);
  assertEquals(3,marks.size());assertEquals(3200,marks.get(1).frame());assertEquals("viajero",s.substring(marks.get(1).start(),marks.get(1).end()));
  assertEquals(7700,marks.get(2).frame());
 }
 @Test public void noInventedTimingForEmptyTimestampsOrMismatchedTranscript(){
  assertTrue(SpeechAlignment.map("The book",new String[]{" The"," book"},new float[]{},10000,12000).isEmpty());
  assertTrue(SpeechAlignment.map("The book",new String[]{" Something"," else"},new float[]{.1f,.2f},10000,12000).isEmpty());
 }
 @Test public void noFabricatedTimingForTiedOrReversedTokens(){
  var s=SpeechAlignment.map("One two three",new String[]{" One"," two"," three"},new float[]{.1f,.1f,.4f},10000,12000);
  assertEquals(2,s.size());assertEquals(0,s.get(0).start());assertEquals(8,s.get(1).start());
  assertTrue(SpeechAlignment.map("One two",new String[]{" One"," two"},new float[]{.3f,.1f},10000,12000).isEmpty());
 }
}
