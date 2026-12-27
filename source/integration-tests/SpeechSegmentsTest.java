import com.quietpixel.readiumlab.SpeechSegments;
import java.util.*;
public final class SpeechSegmentsTest {
 static int count=0;
 static void check(boolean v,String msg){count++;if(!v)throw new AssertionError(msg);}
 static void reconstructed(String text) {
  var parts=SpeechSegments.split(text);
  var joined=new StringBuilder();
  for(var p:parts){
   check(p.end()-p.start()<=460,"maximum");
   check(p.start()>=0&&p.end()<=text.length()&&p.start()<p.end(),"range");
   check(!Character.isHighSurrogate(text.charAt(p.end()-1))&&!Character.isLowSurrogate(text.charAt(p.start())),"surrogate");
   joined.append(text.substring(p.start(),p.end())).append(' ');
  }
  check(joined.toString().strip().replaceAll("\\s+"," ").equals(text.strip().replaceAll("\\s+"," ")),"unchanged source words");
 }
 public static void main(String[] args){
  check(SpeechSegments.split("   \n\t  ").isEmpty(),"blank");
  check(SpeechSegments.split("A question?").size()==1,"short sentence");
  check(SpeechSegments.split("x ".repeat(230)).size()==1,"boundary");
  reconstructed("A decision looks simple. ".repeat(100));
  reconstructed("José Velásquez pagó $1,250.50. 📚 ".repeat(90));
  reconstructed("  many    spaces\n\n remain  in  source\t ".repeat(100));
  try{SpeechSegments.split("x".repeat(461));throw new AssertionError();}catch(IllegalArgumentException ok){count++;}
  try{SpeechSegments.split("x".repeat(100001));throw new AssertionError();}catch(IllegalArgumentException ok){count++;}
  System.out.println(count+" segment checks passed");
 }
}
