package com.quietpixel.readiumlab;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/** Conservative, offline, on-demand retrieval from exact user-marked excerpts in other editions.
 * Does not infer contradiction, claim semantic understanding, or silently send a cross-book prompt. */
public final class MarkedConnections {
    private static final Pattern WORD=Pattern.compile("[\\p{L}\\p{Nd}]+");
    private static final Set<String> STOP=Set.of(
      "this","that","there","their","these","those","which","would","could","should","about","after","before",
      "while","where","when","from","have","with","were","been","into","then","than","them","they","what","some","more",
      "most","only","other","such","also","each","same","through","between","because","being","very","make","made",
      "todos","todas","esto","esta","estos","estas","ellos","ellas","otros","otras","donde","cuando","cual","como","porque",
      "desde","sobre","entre","para","pero","aunque","mientras","antes","despues","tambien","habia","tiene","puede","podria",
      "mucho","mismo","misma","alguna","algunos","entonces","usted","cada","nunca","siempre");
    public record Match(EvidenceLedger.Evidence evidence, List<String> overlap,double score){
        public Match{overlap=List.copyOf(overlap);}
    }
    private MarkedConnections(){}
    static Set<String> terms(String s){
        String flat=Normalizer.normalize(s.toLowerCase(Locale.ROOT),Normalizer.Form.NFD).replaceAll("\\p{M}+","");
        var m=WORD.matcher(flat);var out=new LinkedHashSet<String>();
        while(m.find()){
            String w=m.group();
            if(w.codePointCount(0,w.length())>=4&&!STOP.contains(w)&&w.codePoints().anyMatch(Character::isLetter))out.add(w);
            if(out.size()>=100)break;
        }
        return out;
    }
    public static List<Match> find(String currentBook,String selection,List<EvidenceLedger.Evidence> marked,int max){
        if(currentBook==null||!currentBook.matches("[a-f0-9]{64}")||selection==null||selection.length()>5000||max<1||max>5||marked.size()>512)
            throw new IllegalArgumentException("retrieval bound");
        var query=terms(selection);if(query.size()<2)return List.of();
        var candidates=marked.stream().filter(e->e.receipt().proof()==EvidenceLedger.Proof.USER_MARKED&&!e.receipt().book().equals(currentBook)).toList();
        var docs=new ArrayList<Set<String>>();
        var frequencies=new HashMap<String,Integer>();
        for(var candidate:candidates){
            var set=terms(candidate.text());docs.add(set);for(String term:set)frequencies.merge(term,1,Integer::sum);
        }
        var ranked=new ArrayList<Match>();
        for(int i=0;i<candidates.size();i++){
            var shared=new TreeSet<>(docs.get(i));shared.retainAll(query);
            // No one-word triggers; avoid suggestions with only generic vocabulary in common.
            if(shared.size()<2)continue;
            double score=0;for(String term:shared)score+=1.0+Math.log((candidates.size()+1.0)/(frequencies.getOrDefault(term,0)+1.0));
            score/=Math.sqrt(Math.max(query.size(),docs.get(i).size()));
            if(score<0.55)continue;
            ranked.add(new Match(candidates.get(i),List.copyOf(shared),score));
        }
        ranked.sort(Comparator.comparingDouble(Match::score).reversed()
                .thenComparing(m->m.evidence.receipt().book()).thenComparing(m->m.evidence.receipt().start()));
        // At most one result from another edition. Never present this as an assertion of contradiction.
        var distinct=new HashSet<String>();var out=new ArrayList<Match>();
        for(Match m:ranked)if(distinct.add(m.evidence.receipt().book())){out.add(m);if(out.size()==max)break;}
        return List.copyOf(out);
    }
}
