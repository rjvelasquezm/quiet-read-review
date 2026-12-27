package com.quietpixel.readiumlab;
import org.junit.Test;
import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.Arrays;
public class PcmStreamPumpTest {
    @Test public void partialZeroWritesResumeWithoutDroppingOrRepeatingSamples(){
        short[] input={1,2,3,4,5,6,7};
        PcmStreamPump p=new PcmStreamPump(input,3);
        var written=new ArrayList<Short>();
        int[] quotas={2,0,1,3,1};int[] call={0};
        var sink=(PcmStreamPump.Sink)(data,offset,count)->{
            int n=Math.min(count,quotas[call[0]++]);
            for(int i=0;i<n;i++)written.add(data[offset+i]);return n;
        };
        p.pump(sink);assertEquals(2,p.queued());assertFalse(p.observe(1));
        p.pump(sink);assertEquals(2,p.queued());assertFalse(p.observe(2));
        p.pump(sink);p.pump(sink);p.pump(sink);
        assertEquals(Arrays.asList((short)1,(short)2,(short)3,(short)4,(short)5,(short)6,(short)7),written);
        assertEquals(7,p.queued());assertFalse(p.observe(6));assertTrue(p.observe(7));
    }
    @Test public void badWriteOrPlaybackCannotFakeCompletion(){
        var p=new PcmStreamPump(new short[]{1,2,3},2);
        for(int error:new int[]{-1,-3,-6,3})try{
            p.pump((data,offset,count)->error);fail();
        }catch(IllegalStateException ex){assertEquals(0,p.queued());}
        try{p.observe(3);fail();}catch(IllegalStateException expected){}
        p.pump((d,o,n)->n);assertFalse(p.observe(2));
        try{p.observe(1);fail();}catch(IllegalStateException expected){}
    }
    @Test public void longClipUsesBoundedWritesAndNeverEndsUntilPlayback(){
        var p=new PcmStreamPump(new short[441000],4410);
        int[] writes={0};
        while(p.queued()<p.total())p.pump((d,o,n)->{assertTrue(n<=4410);writes[0]++;return n;});
        assertEquals(100,writes[0]);assertFalse(p.observe(0));assertTrue(p.observe(441000));
    }
}
