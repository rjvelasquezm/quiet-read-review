package com.quietpixel.neurallab;

import android.app.Activity;
import android.os.*;
import android.media.*;
import android.view.*;
import android.widget.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.style.BackgroundColorSpan;
import android.text.Spanned;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Foreground-only, fixed original text fixture: no real books, network, or system TTS.
 * Sentence highlight follows playback head, not synthesis completion.
 */
public final class NarratorActivity extends Activity {
    private static final String[] EN={
        "A decision looks simple from a distance.",
        "The difficult part is deciding what evidence would change your mind.",
        "An elegant mistake is still a mistake."};
    private static final String[] ES={
        "Una decisión parece sencilla desde lejos.",
        "Lo difícil es decidir qué evidencia cambiaría tu opinión.",
        "Un error elegante sigue siendo un error."};
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private SupertonicNarrator narrator; // worker-confined
    private AtomicBoolean canceled=new AtomicBoolean(true);
    private AudioTrack track; // main-confined
    private AudioFocusRequest focusRequest;
    private int samples, current=0, playingIndex=-1, mode=0;
    private long generation=0;
    private boolean active=false, heard=false, destroyed=false;
    private String lang="en";
    private TextView title,passage,status;
    private Button play;
    private String[] sentences(){return lang.equals("en")?EN:ES;}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xfff3efe4);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            int base=dp(16);int l=insets.getSystemWindowInsetLeft(),t=insets.getSystemWindowInsetTop(),r=insets.getSystemWindowInsetRight(),b=insets.getSystemWindowInsetBottom();
            if(Build.VERSION.SDK_INT>=30){android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());l=bars.left;t=bars.top;r=bars.right;b=bars.bottom;}
            v.setPadding(base+l,base+t,base+r,base+b);return insets;
        });
        title=new TextView(this);title.setTextSize(23);title.setTextColor(0xff29291f);root.addView(title);
        TextView note=new TextView(this);note.setText("Isolated offline voice fixture • no real books • foreground only");note.setTextSize(14);root.addView(note);
        LinearLayout languages=new LinearLayout(this);root.addView(languages);
        add(languages,"English",()->language("en"));add(languages,"Español",()->language("es"));
        LinearLayout modes=new LinearLayout(this);root.addView(modes);
        add(modes,"Read",()->mode(0));add(modes,"Read + listen",()->mode(1));add(modes,"Listen",()->mode(2));
        ScrollView scroll=new ScrollView(this);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        passage=new TextView(this);passage.setTypeface(Typeface.SERIF);passage.setTextSize(25);passage.setLineSpacing(dp(6),1.1f);passage.setTextColor(0xff29291f);passage.setPadding(0,dp(24),0,dp(24));scroll.addView(passage);
        status=new TextView(this);root.addView(status);
        LinearLayout ctr=new LinearLayout(this);root.addView(ctr);
        add(ctr,"Previous",()->seek(-1));play=add(ctr,"Play",()->{if(active)stop("Paused.");else{if(mode==0)mode=1;start(current);}});
        add(ctr,"Next",()->seek(1));
        setContentView(root);render("Ready. No audio will start automatically.");
    }
    private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
    private Button add(LinearLayout parent,String text,Runnable action){Button button=new Button(this);button.setText(text);button.setAllCaps(false);button.setOnClickListener(v->action.run());parent.addView(button,new LinearLayout.LayoutParams(0,-2,1));return button;}
    private void language(String next){if(lang.equals(next))return;stop("Language changed.");lang=next;current=0;render("Ready.");}
    private void mode(int next){if(next==mode)return;mode=next;if(next==0)stop("Silent reading.");else render(active?"Playing or preparing…":"Ready to listen.");}
    private void seek(int delta){boolean was=active;stop("Moved to another sentence.");current=Math.max(0,Math.min(sentences().length-1,current+delta));render("Ready.");if(was&&mode!=0)start(current);}
    private void render(String detail){
        title.setText((lang.equals("en")?"English":"Español")+" · "+(current+1)+"/"+sentences().length);
        if(mode==2){passage.setText("Listening mode\n\n"+(active?"Audio continues here.":"Press Play to listen."));}
        else{
            String[] s=sentences();String all=String.join("\n\n",s);
            SpannableString rich=new SpannableString(all);
            int from=0;for(int i=0;i<current;i++)from+=s[i].length()+2;
            if(mode==1&&heard)rich.setSpan(new BackgroundColorSpan(0xffd2ddc7),from,from+s[current].length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            passage.setText(rich);
        }
        status.setText(detail);play.setText(active?"Pause":"Play");
    }
    private void start(int index){
        if(destroyed||index<0||index>=sentences().length)return;
        if(active)stop("Restarting.");
        active=true;heard=false;playingIndex=index;long ticket=++generation;
        AtomicBoolean token=new AtomicBoolean(false);canceled=token;
        String text=sentences()[index],language=lang;
        render("Preparing local neural audio…");
        worker.execute(()->{
            long then=SystemClock.elapsedRealtime();
            try{
                if(token.get())return;
                if(narrator==null)narrator=new SupertonicNarrator(getApplicationContext().getAssets());
                var clip=narrator.speakSentence(text,language,0,1.0f,token);
                long ms=SystemClock.elapsedRealtime()-then;
                if(clip==null||token.get())return;
                main.post(()->{if(ticket==generation&&active&&!destroyed)playClip(clip,index,ticket,ms);});
            }catch(Throwable e){
                if(!token.get())main.post(()->{if(ticket==generation&&!destroyed)stop("Local engine failed: "+e.getClass().getSimpleName());});
            }
        });
    }
    private void playClip(SupertonicNarrator.Clip clip,int index,long ticket,long generationMs){
        try{
            AudioManager manager=(AudioManager)getSystemService(AUDIO_SERVICE);
            focusRequest=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener(change->{if(change<0&&ticket==generation&&active)stop("Paused for other audio.");},main)
                .build();
            if(manager.requestAudioFocus(focusRequest)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED){
                stop("Audio focus unavailable.");return;
            }
            track=new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(clip.sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(clip.samples.length*2).build();
            int written=track.write(clip.samples,0,clip.samples.length,AudioTrack.WRITE_BLOCKING);
            if(written!=clip.samples.length)throw new IllegalStateException("Incomplete audio buffer");
            samples=written;track.play();
            poll(index,ticket,generationMs,SystemClock.elapsedRealtime()+Math.max(10000,clip.samples.length*1000L/clip.sampleRate+5000));
        }catch(Exception e){stop("Audio output failed: "+e.getClass().getSimpleName());}
    }
    private void poll(int index,long ticket,long generationMs,long deadline){
        if(ticket!=generation||!active||track==null||destroyed)return;
        long frames=Integer.toUnsignedLong(track.getPlaybackHeadPosition());
        if(frames>0&&!heard){
            current=index;heard=true;render("Local generation "+generationMs+" ms · audio playback started.");
        }
        if(frames>=samples){
            releaseTrack();active=false;
            if(index+1<sentences().length)start(index+1);
            else render("Finished.");
            return;
        }
        if(SystemClock.elapsedRealtime()>deadline){stop("Audio stopped unexpectedly.");return;}
        main.postDelayed(()->poll(index,ticket,generationMs,deadline),50);
    }
    private void releaseTrack(){if(track!=null){try{track.pause();}catch(Exception ignored){}try{track.release();}catch(Exception ignored){}track=null;}if(focusRequest!=null){try{((AudioManager)getSystemService(AUDIO_SERVICE)).abandonAudioFocusRequest(focusRequest);}catch(Exception ignored){}focusRequest=null;}}
    private void stop(String detail){generation++;canceled.set(true);releaseTrack();active=false;heard=false;render(detail);}
    @Override protected void onStop(){if(active)stop("Paused on leaving fixture.");super.onStop();}
    @Override protected void onDestroy(){
        destroyed=true;canceled.set(true);generation++;active=false;releaseTrack();main.removeCallbacksAndMessages(null);
        worker.execute(()->{if(narrator!=null)narrator.close();});worker.shutdown();
        super.onDestroy();
    }
}
