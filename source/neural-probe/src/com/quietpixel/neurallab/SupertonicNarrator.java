package com.quietpixel.neurallab;

import android.content.res.AssetManager;
import com.k2fsa.sherpa.onnx.*;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;

/** Direct, in-process offline neural TTS. No Android system TTS, cloud or network fallback.
 * Single worker owns this engine and serializes initialization, generation, teardown.
 */
final class SupertonicNarrator implements AutoCloseable {
    private static final String MODEL="sherpa-onnx-supertonic-3-tts-int8-2026-05-11/";
    private final OfflineTts tts;
    SupertonicNarrator(AssetManager assets){
        OfflineTtsSupertonicModelConfig supertonic=new OfflineTtsSupertonicModelConfig(
            MODEL+"duration_predictor.int8.onnx", MODEL+"text_encoder.int8.onnx",
            MODEL+"vector_estimator.int8.onnx", MODEL+"vocoder.int8.onnx",
            MODEL+"tts.json", MODEL+"unicode_indexer.bin", MODEL+"voice.bin");
        OfflineTtsModelConfig model=new OfflineTtsModelConfig();
        model.setSupertonic(supertonic);model.setNumThreads(2);
        model.setProvider("cpu");model.setDebug(false);
        OfflineTtsConfig config=new OfflineTtsConfig(model,"","",1,0.2f);
        tts=new OfflineTts(assets,config);
    }
    static final class Clip {
        final short[] samples;final int sampleRate;
        Clip(short[] samples,int sampleRate){this.samples=samples;this.sampleRate=sampleRate;}
    }
    Clip speakSentence(String text,String language,int speaker,float rate,AtomicBoolean canceled){
        if(!language.equals("en")&&!language.equals("es"))throw new IllegalArgumentException("Fixture supports English and Spanish");
        if(text==null||text.isBlank()||text.length()>500||speaker<0||speaker>=tts.numSpeakers()||
                !Float.isFinite(rate)||rate<0.7f||rate>1.6f)throw new IllegalArgumentException("Invalid local sentence request");
        if(canceled.get())return null;
        GenerationConfig config=new GenerationConfig();
        config.setSid(speaker);config.setSpeed(rate);config.setNumSteps(8);
        config.setExtra(Collections.singletonMap("lang",language));
        GeneratedAudio audio=tts.generateWithConfigAndCallback(text,config,partial->canceled.get()?0:1);
        if(canceled.get())return null;
        float[] pcm=audio.getSamples();int sr=audio.getSampleRate();
        if(sr!=tts.sampleRate()||sr<8000||sr>96000||pcm==null||pcm.length==0||pcm.length>sr*90)throw new IllegalStateException("Invalid generated PCM");
        short[] out=new short[pcm.length];boolean nonzero=false;
        for(int i=0;i<pcm.length;i++){
            if(!Float.isFinite(pcm[i]))throw new IllegalStateException("Non-finite sample");
            out[i]=(short)Math.round(Math.max(-1f,Math.min(1f,pcm[i]))*32767f);
            nonzero|=out[i]!=0;
        }
        if(!nonzero)throw new IllegalStateException("Empty audio");
        return new Clip(out,sr);
    }
    @Override public void close(){tts.release();}
}
