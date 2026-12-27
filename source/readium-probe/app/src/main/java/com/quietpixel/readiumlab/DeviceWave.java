package com.quietpixel.readiumlab;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** Read only bounded local RIFF/WAVE PCM from the opted-in device service.
 * AudioTrack receives the actual sample rate; no invented timings or silent samples. */
final class DeviceWave {
    static final int MAX_BYTES=36*1024*1024;
    private static boolean tag(byte[] a,int at,String tag){
        if(at<0||at+4>a.length)return false;
        for(int i=0;i<4;i++)if(a[at+i]!=(byte)tag.charAt(i))return false;
        return true;
    }
    static SupertonicNarrator.Clip decode(byte[] bytes){
        if(bytes==null||bytes.length<44||bytes.length>MAX_BYTES||!tag(bytes,0,"RIFF")||!tag(bytes,8,"WAVE"))
            throw new IllegalStateException("Device voice returned invalid WAVE audio.");
        ByteBuffer b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        long end=8L+Integer.toUnsignedLong(b.getInt(4));
        if(end>bytes.length||end<44)throw new IllegalStateException("Device voice returned truncated WAVE audio.");
        int format=0,channels=0,rate=0,bits=0,align=0,data=-1,size=0;boolean fmt=false;
        for(int at=12;at+8<=end;){
            long count=Integer.toUnsignedLong(b.getInt(at+4)); long next=at+8L+count+(count&1);
            if(next>end||count>MAX_BYTES)throw new IllegalStateException("Device voice returned a malformed WAVE chunk.");
            if(tag(bytes,at,"fmt ")){
                if(fmt||count<16)throw new IllegalStateException("Device voice returned invalid WAVE format.");
                fmt=true;format=Short.toUnsignedInt(b.getShort(at+8));channels=Short.toUnsignedInt(b.getShort(at+10));
                rate=b.getInt(at+12);align=Short.toUnsignedInt(b.getShort(at+20));bits=Short.toUnsignedInt(b.getShort(at+22));
            }else if(tag(bytes,at,"data")){
                if(data>=0)throw new IllegalStateException("Device voice returned duplicate audio data.");
                data=at+8;size=(int)count;
            }
            at=(int)next;
        }
        boolean supported=(format==1&&(bits==8||bits==16))||(format==3&&bits==32);
        if(!fmt||data<0||!supported||channels<1||channels>2||rate<8000||rate>96000||
            align!=channels*(bits/8)||size<=0||size%align!=0||size/(long)align>(long)rate*90)
            throw new IllegalStateException("Device voice returned unsupported PCM audio.");
        int frames=size/align;short[] samples=new short[frames];boolean nonzero=false;
        for(int i=0;i<frames;i++){
            int base=data+i*align;double sum=0;
            for(int ch=0;ch<channels;ch++){
                int pos=base+ch*(bits/8);
                if(format==3){float v=b.getFloat(pos);if(!Float.isFinite(v))throw new IllegalStateException("Device voice returned invalid PCM samples.");sum+=Math.max(-1f,Math.min(1f,v))*32767d;}
                else if(bits==16)sum+=b.getShort(pos);
                else sum+=(Byte.toUnsignedInt(bytes[pos])-128)*256;
            }
            samples[i]=(short)Math.round(sum/channels);nonzero|=samples[i]!=0;
        }
        if(!nonzero)throw new IllegalStateException("Device voice returned silent audio.");
        return new SupertonicNarrator.Clip(samples,rate);
    }
}
