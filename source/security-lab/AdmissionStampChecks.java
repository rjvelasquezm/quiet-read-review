package com.quietpixel.readiumlab;
import java.io.*;
import java.nio.file.*;
import java.util.*;
public final class AdmissionStampChecks {
    static int count;
    static void check(boolean ok,String note){if(!ok)throw new AssertionError(note);count++;}
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("quiet-admission-stamp-");
        try{
            var valid=EpubArchiveTest.archive(EpubArchiveTest.normal(EpubArchiveTest.XHTML));
            EpubArchive.Edition edition;
            try(var s=EpubArchiveTest.stage(root,valid)){edition=s.commit("Synthetic");}
            Path marker=edition.file().resolveSibling("book.epub.admission");
            check(Files.readString(marker).contains(edition.id()),"stamp bound to validated bytes");
            EpubArchive.verifyAdmission(edition.file(),edition.id());
            check(Arrays.equals(valid,Files.readAllBytes(edition.file())),"original unchanged");
            Files.writeString(marker,"old-policy\n"+edition.id());
            EpubArchive.verifyAdmission(edition.file(),edition.id());
            check(Files.readString(marker).startsWith("quiet-epub-passive-3\n"),"old stamp revalidated");
            Files.write(edition.file(),new byte[]{0});
            try{EpubArchive.verifyAdmission(edition.file(),edition.id());throw new AssertionError("changed file admitted");}
            catch(EpubArchive.ImportError ok){count++;}
            check(Arrays.equals(new byte[]{0},Files.readAllBytes(edition.file())),"damaged bytes preserved");
            Path old=Files.createTempDirectory(root,"old-edition").resolve("book.epub");
            var bad=EpubArchiveTest.archive(PassiveResourceChecks.book("<img src='file:///quiet-test-missing.png'/>",""));
            Files.write(old,bad);
            String id=EpubArchive.hash(old);
            Path oldStamp=old.resolveSibling("book.epub.admission");
            Files.writeString(oldStamp,"quiet-epub-passive-2\n"+id+"\n");
            try{EpubArchive.verifyAdmission(old,id);throw new AssertionError("old policy bypass");}
            catch(EpubArchive.ImportError ok){count++;}
            check(Arrays.equals(bad,Files.readAllBytes(old)),"old rejected publication preserved");
            check(Files.readString(oldStamp).startsWith("quiet-epub-passive-2"),"no new receipt for rejected publication");
            try(var s=EpubArchiveTest.stage(root,valid)){
                Files.write(s.file(),new byte[]{9});
                try{s.commit("Changed staging");throw new AssertionError("changed stage committed");}
                catch(EpubArchive.ImportError ok){count++;}
            }
            check(EpubArchive.list(root).size()==1,"no new edition after modified stage");
            System.out.println(count+" admission receipt/upgrade assertions passed; all synthetic files.");
        }finally{EpubArchiveTest.cleanup(root);}
    }
}
