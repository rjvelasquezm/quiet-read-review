import java.util.*;

/** Host reference contract. Actual EPUB canonical paragraph/offset resolution and evidence
 * capture must be wired before using this in-app. No promise that a generative model won't
 * recall spoilers from its training; this gates INPUT and enables extractive verification.
 */
public final class SpoilerEnvelope {
    public record Pos(int spine,int paragraph,int offset) implements Comparable<Pos>{
        public Pos{if(spine<0||paragraph<0||offset<0)throw new IllegalArgumentException("bad canonical location");}
        public int compareTo(Pos p){
            int c=Integer.compare(spine,p.spine);if(c!=0)return c;
            c=Integer.compare(paragraph,p.paragraph);return c!=0?c:Integer.compare(offset,p.offset);
        }
    }
    public enum Evidence { AUDIO_COMPLETED, USER_MARKED, PREVIOUSLY_DISPLAYED }
    public record Passage(String bookId,String id,Pos start,Pos end,String exactText,Evidence proof){
        public Passage{
            if(bookId==null||!bookId.matches("[a-f0-9]{64}")||id==null||id.isBlank()||start==null||end==null||
                exactText==null||exactText.isBlank()||proof==null||start.spine!=end.spine||
                start.paragraph!=end.paragraph||end.offset-start.offset!=exactText.length())
                throw new IllegalArgumentException("not an exact anchored source span");
        }
    }
    public record Context(String bookId,Pos cursor,List<Passage> sources){
        public Context{sources=List.copyOf(sources);}
        /** A user-visible quoted excerpt must be byte-for-byte actual supplied source, not invented. */
        public boolean verifiesQuote(String passageId,String text){
            if(text==null||text.isBlank())return false;
            return sources.stream().anyMatch(p->p.id.equals(passageId)&&p.exactText.contains(text));
        }
    }
    public static Context build(String bookId,Pos now,List<Passage> candidates,int maxChars,boolean includeDisplayed){
        if(bookId==null||!bookId.matches("[a-f0-9]{64}")||now==null||maxChars<1||maxChars>8000)
            throw new IllegalArgumentException("invalid context request");
        List<Passage> sorted=candidates.stream().filter(p->p.bookId.equals(bookId)&&p.end.compareTo(now)<=0)
            .filter(p->includeDisplayed||p.proof!=Evidence.PREVIOUSLY_DISPLAYED)
            .sorted(Comparator.comparing(Passage::end).reversed().thenComparing(Passage::id)).toList();
        List<Passage> kept=new ArrayList<>();Set<String> ids=new HashSet<>();int used=0;
        for(Passage p:sorted){
            if(ids.contains(p.id)||p.exactText.length()>maxChars-used)continue;
            // Reject overlapping source spans rather than double-counting ambiguous text.
            if(kept.stream().anyMatch(other->p.start.compareTo(other.end)<0&&other.start.compareTo(p.end)<0))continue;
            ids.add(p.id);kept.add(p);used+=p.exactText.length();
        }
        kept.sort(Comparator.comparing(Passage::start));
        return new Context(bookId,now,kept);
    }
}
