package com.quietpixel.readiumlab;

import android.content.res.AssetManager;
import com.k2fsa.sherpa.onnx.*;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** Direct, in-process offline neural TTS. No Android system TTS, cloud or network fallback.
 * Single worker owns this engine and serializes initialization, generation, teardown.
 */
final class SupertonicNarrator implements AutoCloseable {
    private static final String MODEL="sherpa-onnx-supertonic-3-tts-int8-2026-05-11/";
    private final OfflineTts tts;
    private final LocalSpeechAligner aligner;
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
        aligner=new LocalSpeechAligner(assets);
    }
    void warmAlignment(String language){aligner.warm(language);}
    static final class Clip {
        final short[] samples;final int sampleRate;final List<SpeechAlignment.Mark> marks;
        Clip(short[] samples,int sampleRate){this(samples,sampleRate,List.of());}
        Clip(short[] samples,int sampleRate,List<SpeechAlignment.Mark> marks){this.samples=samples;this.sampleRate=sampleRate;this.marks=List.copyOf(marks);}
        /** Seek into ORIGINAL contextual audio at a decoder-confirmed source word.
         * Preserve a tiny preroll and every later original sample. No resynthesis. */
        Clip fromWord(int offset) {
            if(offset==0)return this;
            for(var mark:marks)if(mark.start()==offset){
                int cut=Math.max(0,mark.frame()-sampleRate/20);
                if(cut>=samples.length)return null;
                var shifted=new java.util.ArrayList<SpeechAlignment.Mark>();
                for(var m:marks)if(m.start()>=offset)shifted.add(new SpeechAlignment.Mark(m.start(),m.end(),m.frame()-cut));
                return new Clip(java.util.Arrays.copyOfRange(samples,cut,samples.length),sampleRate,shifted);
            }
            return null;
        }
    }
    Clip speakSentence(String text,String language,int speaker,float rate,AtomicBoolean canceled){
        if(!language.equals("en")&&!language.equals("es"))throw new IllegalArgumentException("Fixture supports English and Spanish");
        if(text==null||text.isBlank()||text.length()>500||speaker<0||speaker>=tts.numSpeakers()||
                !Float.isFinite(rate)||rate<0.7f||rate>1.6f)throw new IllegalArgumentException("Invalid local sentence request");
        if(canceled.get())return null;
        GenerationConfig config=new GenerationConfig();
        config.setSid(speaker);config.setSpeed(rate);config.setNumSteps(8);
        config.setExtra(Map.of("lang",language,"max_len","500","seed","2027"));
        GeneratedAudio audio=tts.generateWithConfigAndCallback(text,config,partial->canceled.get()?0:1);
        if(canceled.get())return null;
        int sr=audio.getSampleRate();
        short[] samples=PcmAudio.trimModelEdges(PcmAudio.toPcm16(audio.getSamples(),sr,tts.sampleRate()),sr,text);
        long alignStart=android.os.SystemClock.elapsedRealtime();
        var marks=aligner.align(text,samples,sr,language,canceled);
        if(canceled.get())return null;
        android.util.Log.d("QuietNarration","alignment t="+android.os.SystemClock.elapsedRealtime()+" ms="+(android.os.SystemClock.elapsedRealtime()-alignStart)+" marks="+marks.size()+" frames="+samples.length);
        return new Clip(samples,sr,marks);
    }
    @Override public void close(){try{aligner.close();}finally{tts.release();}}
}
