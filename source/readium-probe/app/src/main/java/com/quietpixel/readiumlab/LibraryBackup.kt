package com.quietpixel.readiumlab

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Explicit local archive only. The preview stages verified data in a private directory;
 * existing source bytes, cursor, bookmarks and edited notes always win. */
internal object LibraryBackup{
    const val MAX_BOOKS=500
    private const val BOOK=128L*1024*1024
    private const val NOTE=4L*1024*1024
    private const val SMALL=1024L*1024
    private const val TOTAL=1024L*1024*1024
    private val idFormat=Regex("[a-f0-9]{64}")
    private data class Digest(val length:Long,val sha:String){
        fun json()=JSONObject().put("size",length).put("sha256",sha)
    }
    private fun digest(data:JSONObject,limit:Long):Digest{
        val length=data.getLong("size");val sha=data.getString("sha256")
        require(length in 0..limit&&idFormat.matches(sha))
        return Digest(length,sha)
    }
    private suspend fun copy(input:InputStream,output:OutputStream?,limit:Long):Digest{
        val hash=MessageDigest.getInstance("SHA-256")
        val buffer=ByteArray(64*1024);var total=0L;var empty=0
        while(true){
            currentCoroutineContext().ensureActive()
            val n=input.read(buffer)
            if(n<0)break
            if(n==0){check(++empty<16){"Input did not advance."};continue}
            empty=0;total+=n;require(total<=limit){"Backup exceeds size limit."}
            hash.update(buffer,0,n);output?.write(buffer,0,n)
        }
        return Digest(total,hash.digest().joinToString(""){"%02x".format(it.toInt() and 255)})
    }
    private fun stage(context:Context)=java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(),"quiet-backup-").toFile()
    internal class Preview internal constructor(internal val dir:File,internal val editions:List<Edition>,internal val settings:JSONObject,
                         val newBooks:Int,val existingBooks:Int,val bookmarks:Int,val notes:Int):AutoCloseable{
        override fun close(){dir.deleteRecursively()}
    }
    internal data class Edition(val id:String,val book:File,val progress:File?,val annotations:File,val hidden:Boolean,val lastRead:Long,val appearance:ReaderStyle?=null,val organization:ShelfOrganization.State?=null)
    data class Result(val added:Int,val duplicates:Int,val bookmarks:Int,val notes:Int,val errors:List<String>,val settingsApplied:Boolean)
    /** Stage a complete archive before touching the destination selected by the user. */
    suspend fun export(context:Context):File{
        FixtureStore.ensure(context);FixtureStore.refresh(context)
        val books=FixtureStore.shelf.value.toList()
        require(books.size<=MAX_BOOKS)
        val hidden=ShelfVisibility.hidden(context)
        val recent=context.getSharedPreferences("quiet-library",Context.MODE_PRIVATE)
        val settings=BackupSettings.capture(context)
        val dir=ResourceHandoff.acquire(release={file:File->file.deleteRecursively()}){stage(context)}
        val archive=File(dir,"Quiet-Read-backup.zip")
        try{
            val entries=JSONArray();var total=0L
            val zip=ResourceHandoff.acquire(release={stream:ZipOutputStream->stream.close()}){ZipOutputStream(archive.outputStream().buffered())}
            try{
                suspend fun add(path:String,input:InputStream,limit:Long):Digest{
                    zip.putNextEntry(ZipEntry(path))
                    val d=input.use{copy(it,zip,minOf(limit,TOTAL-total))}
                    zip.closeEntry();total+=d.length;return d
                }
                for(book in books){
                    val state=FixtureStore.backupSnapshot(context,book.id)
                    val notes=Annotations.portable(context,book.id)
                    withContext(Dispatchers.IO){
                        val id=book.id;require(idFormat.matches(id))
                        val epub=add("books/$id.epub",book.file.inputStream(),BOOK)
                        require(epub.sha==id){"Stored book changed during backup."}
                        val mark=add("annotations/$id.json",notes.inputStream(),NOTE)
                        val item=JSONObject().put("id",id).put("book",epub.json()).put("annotations",mark.json())
                            .put("hidden",id in hidden&&!book.sample).put("recent",recent.getLong("last-read-$id",0L))
                        BookAppearance.getOverride(context,id)?.let{item.put("appearance",BookAppearance.encode(it))}
                        val organization=ShelfOrganization.get(context,id)
                        if(organization!=ShelfOrganization.State())item.put("organization",ShelfOrganization.encode(organization))
                        if(state.locator!=null){
                            val raw=ProgressAdapter.export(id,state)
                            item.put("progress",add("progress/$id.qrp",raw.inputStream(),SMALL).json())
                        }else require(state.marks.isEmpty())
                        entries.put(item)
                    }
                }
                withContext(Dispatchers.IO){
                    val manifest=JSONObject().put("version",1).put("editions",entries).put("settings",settings)
                        .toString().toByteArray(Charsets.UTF_8)
                    add("manifest.json",manifest.inputStream(),SMALL)
                }
            }finally{withContext(kotlinx.coroutines.NonCancellable+Dispatchers.IO){zip.close()}}
            return archive
        }catch(e:Throwable){dir.deleteRecursively();throw e}
    }
    suspend fun writeExport(context:Context,archive:File,uri:Uri):Boolean=withContext(Dispatchers.IO){
        require(uri.scheme=="content")
        val source=archive.inputStream().use{copy(it,null,TOTAL+8*SMALL)}
        val written=archive.inputStream().use{input->
            requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).use{output->copy(input,output,TOTAL+8*SMALL)}
        }
        check(source==written)
        val returned=context.contentResolver.openInputStream(uri)?.use{copy(it,null,TOTAL+8*SMALL)}
        source==returned
    }
    /** Only exact canonical names; no archive-supplied paths are used as extraction paths. */
    suspend fun preview(context:Context,uri:Uri):Preview{
        FixtureStore.ensure(context);FixtureStore.refresh(context)
        require(uri.scheme=="content"||uri.scheme=="file")
        val dir=ResourceHandoff.acquire(release={file:File->file.deleteRecursively()}){stage(context)}
        try{
            val parsed=withContext(Dispatchers.IO){
                val archive=File(dir,"incoming.zip")
                requireNotNull(context.contentResolver.openInputStream(uri)).use{input->archive.outputStream().use{copy(input,it,TOTAL+8*SMALL)}}
                ZipFile(archive).use{zip->
                    require(zip.size() in 1..(3*MAX_BOOKS+1))
                    val listed=zip.entries().toList();val names=listed.map{it.name}.toSet()
                    require(listed.size==names.size&&listed.none{it.isDirectory||it.size<0})
                    var total=0L
                    for(e in listed){require(e.size<=TOTAL-total);total+=e.size}
                    val entry=requireNotNull(zip.getEntry("manifest.json"))
                    require(entry.size in 1..SMALL)
                    val bytes=zip.getInputStream(entry).use{it.readNBytes((SMALL+1).toInt())}
                    require(bytes.size.toLong()==entry.size)
                    val manifest=JSONObject(bytes.toString(Charsets.UTF_8))
                    require(manifest.getInt("version")==1)
                    val settings=manifest.getJSONObject("settings");BackupSettings.validate(settings)
                    val values=manifest.getJSONArray("editions")
                    require(values.length()<=MAX_BOOKS)
                    val wanted=mutableSetOf("manifest.json");val ids=mutableSetOf<String>()
                    suspend fun take(path:String,name:String,expected:Digest):File{
                        require(wanted.add(path))
                        val entry=requireNotNull(zip.getEntry(path));require(entry.size==expected.length)
                        val target=File(dir,name)
                        val actual=zip.getInputStream(entry).use{input->target.outputStream().use{copy(input,it,expected.length)}}
                        require(actual==expected){"Backup entry checksum mismatch."}
                        return target
                    }
                    val editions=mutableListOf<Edition>()
                    for(i in 0 until values.length()){
                        val item=values.getJSONObject(i);val id=item.getString("id")
                        require(idFormat.matches(id)&&ids.add(id))
                        val book=digest(item.getJSONObject("book"),BOOK);require(book.sha==id)
                        val epub=take("books/$id.epub","$id.epub",book)
                        val marks=take("annotations/$id.json","$id.json",digest(item.getJSONObject("annotations"),NOTE))
                        val progress=if(item.has("progress"))take("progress/$id.qrp","$id.qrp",digest(item.getJSONObject("progress"),SMALL))else null
                        val recent=item.getLong("recent");require(recent>=0)
                        val appearance=if(item.has("appearance"))BookAppearance.decode(item.getJSONObject("appearance"))else null
                        val organization=if(item.has("organization"))ShelfOrganization.decode(item.getJSONObject("organization"))else null
                        editions.add(Edition(id,epub,progress,marks,item.getBoolean("hidden"),recent,appearance,organization))
                    }
                    require(names==wanted){"Unexpected backup entries."}
                    editions to settings
                }
            }
            var marks=0;var notes=0
            for(e in parsed.first){
                val pub=FixtureStore.inspectBackupBook(context,e.book,e.id)
                try{
                    if(e.progress!=null){
                        val source=e.progress.inputStream().use{ProgressAdapter.read(e.id,it)}
                        val state=FixtureStore.State(e.id,ready=true,writable=true)
                        marks+=ProgressAdapter.preview(e.id,pub,state,source,PortableProgress.CursorChoice.KEEP_LOCAL).marks.size
                    }
                    notes+=Annotations.verifyPortable(e.id,pub,withContext(Dispatchers.IO){e.annotations.readBytes()}).size
                }finally{pub.close()}
            }
            val existing=FixtureStore.shelf.value.map{it.id}.toSet()
            return Preview(dir,parsed.first,parsed.second,parsed.first.count{it.id !in existing},parsed.first.count{it.id in existing},marks,notes)
        }catch(e:Throwable){dir.deleteRecursively();throw e}
    }
    /** Explicitly confirmed merge. Each edition is admitted again, not blindly extracted.
     * Any write conflict is reported, and never deletes or overwrites existing local data. */
    suspend fun restore(context:Context,preview:Preview,applySettings:Boolean=false):Result{
        var added=0;var duplicates=0;var marks=0;var notes=0
        val errors=mutableListOf<String>()
        val importedStyles=mutableListOf<Pair<String,ReaderStyle>>()
        try{
            for(e in preview.editions){
                currentCoroutineContext().ensureActive()
                try{
                    val imported=FixtureStore.import(context,Uri.fromFile(e.book))
                    require(imported.book.id==e.id)
                    if(imported.duplicate)duplicates++ else added++
                    val pub=FixtureStore.open(context,e.id)
                    try{
                        if(e.progress!=null){
                            val local=FixtureStore.backupSnapshot(context,e.id)
                            val incoming=e.progress.inputStream().use{ProgressAdapter.read(e.id,it)}
                            // Validate all incoming source anchors, then dedupe on ID or exact bookmark location.
                            val verified=ProgressAdapter.preview(e.id,pub,FixtureStore.State(e.id,ready=true,writable=true),incoming,PortableProgress.CursorChoice.KEEP_LOCAL)
                            val merged=local.marks.toMutableList()
                            for(mark in verified.marks)if(merged.none{it.id==mark.id||BookmarkPlace.find(listOf(it),mark.locator)!=null})merged.add(mark)
                            val cursor=local.locator?:verified.cursor
                            if(cursor!=local.locator||merged!=local.marks){
                                FixtureStore.applyBackupProgress(e.id,local,cursor,merged)
                                marks+=merged.size-local.marks.size
                            }
                        }
                        notes+=Annotations.mergeVerified(context,e.id,pub,withContext(Dispatchers.IO){e.annotations.readBytes()}).added
                    }finally{pub.close()}
                    if(!imported.duplicate){
                        if(!imported.book.sample)ShelfVisibility.set(context,e.id,e.hidden)
                        check(context.getSharedPreferences("quiet-library",Context.MODE_PRIVATE).edit().putLong("last-read-"+e.id,e.lastRead).commit())
                        e.appearance?.let{importedStyles.add(e.id to it)}
                        e.organization?.let{ShelfOrganization.restoreIfAbsent(context,e.id,it)}
                    }
                }catch(e:CancellationException){throw e}catch(error:Exception){
                    errors.add("Edition "+e.id.take(12)+": "+(error.message?:"could not fully restore").take(180))
                }
            }
            var applied=false
            if(applySettings&&errors.isEmpty())try{
                BackupSettings.apply(context,preview.settings)
                for((id,appearance) in importedStyles)BookAppearance.restoreIfAbsent(context,id,appearance)
                applied=true
            }catch(e:Exception){errors.add("Settings: "+(e.message?:"could not restore"))}
            return Result(added,duplicates,marks,notes,errors,applied)
        }finally{preview.close()}
    }
}
