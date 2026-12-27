package com.quietpixel.readiumlab;
import java.nio.file.*;
import java.util.*;
/** Host exploratory timing, not a phone benchmark. No external calls or output of book text. */
public class AdmissionTiming {
    static long millis(long start){return Math.round((System.nanoTime()-start)/1_000_000.0);}
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("quiet-admission-timing-");
        try{
            for(String arg:args){
                Path input=Path.of(arg);Path copy=root.resolve("book.epub");
                Files.copy(input,copy,StandardCopyOption.REPLACE_EXISTING);
                String hash=EpubArchive.hash(copy);
                Path receipt=copy.resolveSibling("book.epub.admission");
                long[] full=new long[5],cached=new long[5];
                // Same host process, warm disk cache, alternate full and cached checks.
                for(int i=0;i<5;i++){
                    Files.deleteIfExists(receipt);
                    long start=System.nanoTime();EpubArchive.verifyAdmission(copy,hash);full[i]=millis(start);
                    start=System.nanoTime();EpubArchive.verifyAdmission(copy,hash);cached[i]=millis(start);
                }
                Arrays.sort(full);Arrays.sort(cached);
                System.out.printf("%s %d bytes, host median full %d ms [%d-%d], receipt+hash %d ms [%d-%d]%n",
                    input.getFileName(),Files.size(input),full[2],full[0],full[4],cached[2],cached[0],cached[4]);
                check(Files.mismatch(input,copy)==-1,"original bytes");
            }
        }finally{EpubArchiveTest.cleanup(root);}
    }
    static void check(boolean ok,String note){if(!ok)throw new AssertionError(note);}
}
