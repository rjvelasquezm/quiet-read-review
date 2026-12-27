package com.quietpixel.readiumlab;

import android.content.res.AssetManager;
import android.util.Log;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import com.k2fsa.sherpa.onnx.*;

/** Local, worker-confined timing model. Feeds only the exact synthesized PCM.
 * Never reads microphone audio, calls the network, modifies publication text,
 * or substitutes recognition text for narration. */
final class LocalSpeechAligner implements AutoCloseable {
    private static final String MODEL="quiet-alignment-whisper-tiny/";
    private final AssetManager assets;
    private OfflineRecognizer recognizer;
    private String activeLanguage="";
    LocalSpeechAligner(AssetManager assets){this.assets=assets;}
    private boolean ensure(String language) throws java.io.IOException {
        if(recognizer!=null&&language.equals(activeLanguage))return true;
        close();
        for(String name:new String[]{"tiny-encoder.int8.onnx","tiny-decoder.int8.onnx","tiny-tokens.txt"})
            try(var in=assets.open(MODEL+name)){if(in.read()<0)return false;}
        var whisper=new OfflineWhisperModelConfig();
        whisper.setEncoder(MODEL+"tiny-encoder.int8.onnx");
        whisper.setDecoder(MODEL+"tiny-decoder.int8.onnx");
        whisper.setLanguage(language);whisper.setTask("transcribe");
        whisper.setEnableTokenTimestamps(true);
        var model=new OfflineModelConfig();model.setWhisper(whisper);model.setTokens(MODEL+"tiny-tokens.txt");
        model.setNumThreads(2);model.setProvider("cpu");model.setDebug(false);
        var config=new OfflineRecognizerConfig();config.setModelConfig(model);
        recognizer=new OfflineRecognizer(assets,config);activeLanguage=language;return true;
    }
    void warm(String language){
        if(!language.equals("en")&&!language.equals("es"))return;
        try{ensure(language);}catch(Exception|LinkageError e){close();}
    }
    List<SpeechAlignment.Mark> align(String source,short[] samples,int rate,String language,AtomicBoolean canceled){
        if(canceled.get()||samples.length<rate/4||samples.length>rate*29L||!language.equals("en")&&!language.equals("es"))return List.of();
        try{
            if(!ensure(language)||canceled.get())return List.of();
            var stream=recognizer.createStream();
            try{
                float[] audio=new float[samples.length];
                for(int i=0;i<audio.length;i++)audio[i]=samples[i]/32768f;
                stream.acceptWaveform(audio,rate);
                recognizer.decode(stream);
                if(canceled.get())return List.of();
                var result=recognizer.getResult(stream);
                return SpeechAlignment.map(source,result.getTokens(),result.getTimestamps(),rate,samples.length);
            } finally{stream.release();}
        }catch(Exception|LinkageError e){
            Log.w("QuietNarration","Timing model unavailable: "+e.getClass().getSimpleName());
            close();return List.of();
        }
    }
    @Override public void close(){if(recognizer!=null){recognizer.release();recognizer=null;}activeLanguage="";}
}
