package com.quietpixel.readiumlab;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Match actually decoded time-stamped tokens to immutable source offsets.
 * The decoder is not the book; recognition never changes the text. No
 * interpolation, character-rate guess, or timing for ambiguous/missing words.
 * This is a conservative host-testable alignment experiment, not a release gate. */
final class SpeechAlignment {
    private static final Pattern WORD=Pattern.compile("[\\p{L}\\p{M}\\p{N}]+(?:['’][\\p{L}\\p{M}\\p{N}]+)*");
    record Mark(int start,int end,int frame){}
    private record Word(String key,int start,int end){}
    static int spokenOffset(String text,int offset){
        int i=Math.max(0,offset);
        while(i<text.length()){int c=text.codePointAt(i);if(Character.isLetterOrDigit(c))return i;i+=Character.charCount(c);}
        return offset;
    }
    private static List<Word> words(String text){
        var out=new ArrayList<Word>();var m=WORD.matcher(text);
        while(m.find())out.add(new Word(Normalizer.normalize(m.group().replace('’','\''),Normalizer.Form.NFC).toLowerCase(Locale.ROOT),m.start(),m.end()));
        return out;
    }
    private static boolean unique(List<Word> words,int at,int length){
        if(at<0||at+length>words.size())return false;
        int count=0;
        for(int i=0;i+length<=words.size();i++){
            boolean same=true;for(int k=0;k<length;k++)if(!words.get(i+k).key().equals(words.get(at+k).key())){same=false;break;}
            if(same&&++count>1)return false;
        }
        return count==1;
    }
    static List<Mark> map(String source,String[] tokens,float[] seconds,int rate,int frameCount) {
        if(source==null||source.length()>500||tokens==null||seconds==null||tokens.length==0||tokens.length!=seconds.length||tokens.length>1000||rate<=0||frameCount<=0)return List.of();
        StringBuilder decoded=new StringBuilder();var charTime=new ArrayList<Float>();float last=-1;
        for(int i=0;i<tokens.length;i++){
            if(tokens[i]==null||!Float.isFinite(seconds[i])||seconds[i]<last||seconds[i]<0||seconds[i]*rate>=frameCount&&WORD.matcher(tokens[i]).find())return List.of();
            last=seconds[i];decoded.append(tokens[i]);for(int k=0;k<tokens[i].length();k++)charTime.add(last);
        }
        var a=words(source);var b=words(decoded.toString());
        int n=a.size(),m=b.size();if(n==0||m==0||n>180||m>180)return List.of();
        int[][] dp=new int[n+1][m+1];
        for(int i=n-1;i>=0;i--)for(int j=m-1;j>=0;j--)
            dp[i][j]=a.get(i).key().equals(b.get(j).key())?1+dp[i+1][j+1]:Math.max(dp[i+1][j],dp[i][j+1]);
        // An almost exact transcript is necessary, not sufficient. At least
        // 90% of BOTH source and decoded words must agree.
        if(dp[0][0]*10<Math.max(n,m)*9)return List.of();
        int[] match=new int[n];java.util.Arrays.fill(match,-1);
        for(int i=0,j=0;i<n&&j<m;){
            if(a.get(i).key().equals(b.get(j).key())){match[i]=j;i++;j++;}
            else if(dp[i+1][j]>=dp[i][j+1])i++;else j++;
        }
        var marks=new ArrayList<Mark>();int lastFrame=-1;
        for(int i=0;i<n;i++){
            int j=match[i];if(j<0)continue;
            // Exact transcript has a unique monotonic one-to-one mapping.
            // Otherwise insist on neighboring exact context; don't guess around errors.
            boolean exact=n==m&&dp[0][0]==n;
            boolean left=i>0&&j>0&&match[i-1]==j-1;
            boolean right=i<n-1&&j<m-1&&match[i+1]==j+1;
            boolean prefix=i==0&&j==0&&right;
            boolean suffix=i==n-1&&j==m-1&&left;
            // At a recognition error, independent unique matching triples on
            // either side still support the nearby word. Do not align an omitted
            // term, split/merged spelling ("por qué" / "porque"), or duplicate.
            boolean leftTriple=i>=2&&j>=2&&left&&match[i-2]==j-2&&unique(a,i-2,3)&&unique(b,j-2,3);
            boolean rightTriple=i+2<n&&j+2<m&&right&&match[i+2]==j+2&&unique(a,i,3)&&unique(b,j,3);
            boolean middleTriple=left&&right&&unique(a,i-1,3)&&unique(b,j-1,3);
            if(!exact&&!(prefix||suffix||leftTriple||rightTriple||middleTriple))continue;
            int frame=Math.round(charTime.get(b.get(j).start())*rate);
            if(frame<=lastFrame)continue;  // no invented start time for tied decoder tokens
            var w=a.get(i);marks.add(new Mark(w.start(),w.end(),frame));lastFrame=frame;
        }
        return List.copyOf(marks);
    }
}
