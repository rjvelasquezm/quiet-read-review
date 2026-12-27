package com.quietpixel.readiumlab

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

/** In-book English WordNet and exact Spanish MCR synset associations.
 * Spanish entries have source Spanish synonyms and linked English glosses, not generated
 * Spanish definitions. No online lookup, AI, permission or text sent to another app. */
internal object OfflineDictionary{
    const val SOURCE="Princeton WordNet 3.0 · English · offline"
    private const val ASSET="dictionary/wordnet-3.0.sqlite"
    private const val SIZE=19644416L
    private const val HASH="18607081e7391d8c7f068492a4c0f83544612aa471fc8083eb072a9ad57e39e3"
    private const val SPANISH_ASSET="dictionary/spanish-wordnet.sqlite"
    private const val SPANISH_SIZE=3608576L
    private const val SPANISH_HASH="8e7ef53df966eb3ca79b4d39a698aa2e5d0be2a464a3369202d1b5cbfd240a0c"
    const val SPANISH_SOURCE="Spanish MCR 3.0 via OMW 1.4 · Gonzalez-Agirre, Laparra & Rigau · CC BY 3.0 (creativecommons.org/licenses/by/3.0/) · English glosses: Princeton WordNet 3.0 · offline"
    enum class Language{ENGLISH,SPANISH}
    private val mutex=Mutex()
    private val verifiedPaths=mutableSetOf<String>()
    data class Sense(val headword:String,val part:String,val definition:String,val synonyms:String)
    data class Result(val query:String,val senses:List<Sense>,val language:Language=Language.ENGLISH){
        fun body():String{
            val spanish=language==Language.SPANISH
            val source=if(spanish)SPANISH_SOURCE else SOURCE
            if(senses.isEmpty())return (if(spanish)"No exact Spanish dictionary match. Try the singular or infinitive, retaining accents."else "No English dictionary match. Try a base form or shorter phrase.")+"\n\n"+source
            return senses.mapIndexed{i,s->"${i+1}. ${s.headword} (${s.part})\n"+(if(spanish)"English gloss: " else "")+s.definition+
                if(s.synonyms.isNotBlank())"\n"+(if(spanish)"Related Spanish: "else "Related: ")+s.synonyms else ""}.joinToString("\n\n")+
                (if(spanish)"\n\nSource-linked senses, not ranked by reading context." else "")+"\n\n"+source
        }
    }
    private fun normalize(input:String):String?{
        val term=Normalizer.normalize(input,Normalizer.Form.NFKC).replace('’','\'').replace('–','-').replace('‑','-')
            .trim{it.isWhitespace()||it in "\"'“”‘’.,;:!?¡¿()[]{}"}
            .lowercase(Locale.ROOT).replace(Regex("\\s+"),"_")
        if(term.length !in 1..80||!term.matches(Regex("[\\p{L}\\p{N}_'\\-]+")))return null
        return term
    }
    private fun digest(file:File):String{
        val md=MessageDigest.getInstance("SHA-256")
        file.inputStream().use{stream->val buffer=ByteArray(65536);while(true){val n=stream.read(buffer);if(n<0)break;md.update(buffer,0,n)}}
        return md.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    private fun install(context:Context,asset:String=ASSET,size:Long=SIZE,hash:String=HASH,prefix:String="wordnet-3.0"):File{
        val dir=File(context.noBackupFilesDir,"dictionary")
        check(dir.isDirectory||dir.mkdirs()){"Dictionary folder unavailable."}
        val target=File(dir,prefix+"-"+hash.take(12)+".sqlite")
        if(target.isFile&&target.length()==size&&(target.absolutePath in verifiedPaths||digest(target)==hash)){
            verifiedPaths.add(target.absolutePath);return target
        }
        val temp=File.createTempFile(prefix+"-",".tmp",dir)
        try{
            var copied=0L
            context.assets.open(asset).use{source->FileOutputStream(temp).use{out->
                val buffer=ByteArray(65536)
                while(true){val n=source.read(buffer);if(n<0)break;copied+=n;check(copied<=size);out.write(buffer,0,n)}
                out.fd.sync()
            }}
            check(copied==size&&digest(temp)==hash){"Dictionary asset integrity check failed."}
            Files.move(temp.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
            verifiedPaths.add(target.absolutePath);return target
        }finally{temp.delete()}
    }
    /** WordNet's ordinary English morphological suffix rules. Exceptions and base forms
     * are looked up against the actual index; no invented definition from a guessed stem. */
    private val suffixes=mapOf(
        "n" to listOf("s" to "", "ses" to "s","xes" to "x","zes" to "z","ches" to "ch","shes" to "sh","men" to "man","ies" to "y"),
        "v" to listOf("s" to "","ies" to "y","es" to "e","es" to "","ed" to "e","ed" to "","ing" to "e","ing" to ""),
        "a" to listOf("er" to "","est" to "","er" to "e","est" to "e"),
        "r" to emptyList()
    )
    suspend fun lookup(context:Context,input:String,language:Language=Language.ENGLISH):Result{
        return if(language==Language.SPANISH)lookupSpanish(context,input) else lookupEnglish(context,input)
    }
    private suspend fun lookupEnglish(context:Context,input:String):Result=withContext(Dispatchers.IO){
        val query=normalize(input)?:return@withContext Result(input.trim().take(80),emptyList())
        mutex.withLock {
            val file=install(context.applicationContext)
            val senses=mutableListOf<Sense>()
            val seen=mutableSetOf<String>()
            SQLiteDatabase.openDatabase(file.absolutePath,null,SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use{db->
                for(pos in listOf("n","v","a","r")){
                    val base=linkedSetOf(query)
                    db.rawQuery("SELECT base FROM exception WHERE inflected=? AND pos=? ORDER BY base LIMIT 8",arrayOf(query,pos)).use{c->
                        while(c.moveToNext())base.add(c.getString(0))
                    }
                    for((ending,replacement) in suffixes.getValue(pos))if(query.endsWith(ending)&&query.length>ending.length+1)
                        base.add(query.dropLast(ending.length)+replacement)
                    var found=0
                    for(form in base){
                        if(found>=4)break
                        db.rawQuery("SELECT s.id,y.gloss,y.synonyms FROM sense s JOIN synset y ON y.id=s.id WHERE s.lemma=? AND s.pos=? ORDER BY s.rank LIMIT 4",arrayOf(form,pos)).use{c->
                            while(found<4&&c.moveToNext()){
                                if(seen.add(c.getString(0))){
                                    val part=when(pos){"n"->"noun";"v"->"verb";"a"->"adjective";else->"adverb"}
                                    val head=form.replace('_',' ')
                                    val related=c.getString(2).split(" · ").filter{it.lowercase(Locale.ROOT)!=head}.take(5).joinToString(", ")
                                    senses.add(Sense(head,part,c.getString(1),related));found++
                                }
                            }
                        }
                    }
                }
            }
            Result(query.replace('_',' '),senses)
        }
    }
    private suspend fun lookupSpanish(context:Context,input:String):Result=withContext(Dispatchers.IO){
        val term=normalize(input)?:return@withContext Result(input.trim().take(80),emptyList(),Language.SPANISH)
        mutex.withLock{
            val english=install(context.applicationContext)
            val spanish=install(context.applicationContext,SPANISH_ASSET,SPANISH_SIZE,SPANISH_HASH,"spanish-wordnet")
            val senses=mutableListOf<Sense>()
            val flags=SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
            SQLiteDatabase.openDatabase(spanish.absolutePath,null,flags).use{es->
                SQLiteDatabase.openDatabase(english.absolutePath,null,flags).use{en->
                    es.rawQuery("SELECT id,display FROM lemma WHERE word=? ORDER BY id LIMIT 16",arrayOf(term)).use{rows->
                        while(rows.moveToNext()){
                            val id=rows.getString(0)
                            val head=rows.getString(1)
                            val part=when(id.first()){'n'->"noun";'v'->"verb";'a'->"adjective";else->"adverb"}
                            val related=mutableListOf<String>()
                            es.rawQuery("SELECT display FROM lemma WHERE id=? AND word<>? ORDER BY word LIMIT 5",arrayOf(id,term)).use{synonyms->
                                while(synonyms.moveToNext())related.add(synonyms.getString(0))
                            }
                            en.rawQuery("SELECT gloss FROM synset WHERE id=?",arrayOf(id)).use{gloss->
                                if(gloss.moveToFirst())senses.add(Sense(head,part,gloss.getString(0),related.joinToString(", ")))
                            }
                        }
                    }
                }
            }
            Result(term.replace('_',' '),senses,Language.SPANISH)
        }
    }
}
