package com.quietpixel.readiumlab;

import org.junit.Test;
import static org.junit.Assert.*;

public class PcmAudioTest {
    @Test public void actualBundledVoiceRate44100IsAcceptedWithNoResample(){
        float[] input={0f,.5f,-.5f,1.2f,-1.2f};
        assertArrayEquals(new short[]{0,16384,-16383,32767,-32767},PcmAudio.toPcm16(input,44100,44100));
        assertEquals(input.length,PcmAudio.toPcm16(input,24000,24000).length);
    }
    @Test public void inconsistentOrInvalidAudioNeverReachesTrack(){
        for(int[] rates:new int[][]{{44100,24000},{0,0},{100000,100000}}){
            try{PcmAudio.toPcm16(new float[]{.5f},rates[0],rates[1]);fail("Should reject invalid sample rate");}
            catch(IllegalStateException expected){}
        }
        for(float[] bad:new float[][]{null,new float[0],new float[]{0},new float[]{Float.NaN},new float[]{Float.POSITIVE_INFINITY}}){
            try{PcmAudio.toPcm16(bad,44100,44100);fail("Should reject invalid waveform");}
            catch(IllegalStateException expected){}
        }
    }
}
