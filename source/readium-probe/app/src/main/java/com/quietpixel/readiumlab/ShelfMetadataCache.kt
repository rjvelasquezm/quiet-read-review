package com.quietpixel.readiumlab

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest

/** Discardable private cache of already-read local metadata. It is never consulted
 * to admit/open an EPUB, validate progress or alter its source. No usage history. */
internal object ShelfMetadataCache{
    private const val MAX_RECORD=512*1024
    private const val MAX_TOTAL=32*1024*1024L
    private const val MAX_ENTRIES=256
    private const val MAGIC=0x51524331
    data class Stamp(val bytes:Long,val modified:Long)
    fun stamp(book:FixtureStore.Book):Stamp?=book.file.takeIf{it.isFile}?.let{Stamp(it.length(),it.lastModified())}
    private fun directory(context:Context)=File(context.noBackupFilesDir,"shelf-metadata-v1")
    private fun record(context:Context,book:FixtureStore.Book):AtomicFile{
        require(book.id.matches(Regex("[a-f0-9]{64}")))
        return AtomicFile(File(directory(context),book.id+".meta"))
    }
    private fun hash(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes)
    @Synchronized fun read(context:Context,book:FixtureStore.Book,expected:Stamp):ShelfMetadata.Detail?=runCatching{
        if(stamp(book)!=expected)return null
        val data=record(context,book).openRead().use{it.readNBytes(MAX_RECORD+1)}
        require(data.size in 33..MAX_RECORD)
        val payload=data.copyOfRange(0,data.size-32)
        require(MessageDigest.isEqual(hash(payload),data.copyOfRange(data.size-32,data.size)))
        DataInputStream(ByteArrayInputStream(payload)).use{input->
            require(input.readInt()==MAGIC&&input.readUTF()==book.id&&input.readLong()==expected.bytes&&input.readLong()==expected.modified)
            val author=input.readUTF();require(author.length<=500)
            val n=input.readInt();require(n in 0..(MAX_RECORD-128))
            val cover=if(n==0)null else{
                val bytes=input.readNBytes(n);require(bytes.size==n)
                val options=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
                require(options.outWidth in 1..320&&options.outHeight in 1..320)
                requireNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size))
            }
            require(input.read()==-1)
            if(stamp(book)!=expected)return null
            ShelfMetadata.Detail(author,cover)
        }
    }.getOrNull()
    @Synchronized fun write(context:Context,book:FixtureStore.Book,expected:Stamp,detail:ShelfMetadata.Detail){
        // A cache failure must never obstruct or alter a successfully parsed book.
        runCatching{
            require(stamp(book)==expected&&detail.author.length<=500)
            val cover=detail.cover?.let{bitmap->
                require(bitmap.width in 1..320&&bitmap.height in 1..320)
                ByteArrayOutputStream().use{out->check(bitmap.compress(Bitmap.CompressFormat.PNG,100,out));out.toByteArray()}
                    .also{require(it.size in 1..(MAX_RECORD-128))}
            }?:byteArrayOf()
            val body=ByteArrayOutputStream().use{out->
                DataOutputStream(out).use{data->
                    data.writeInt(MAGIC);data.writeUTF(book.id);data.writeLong(expected.bytes);data.writeLong(expected.modified)
                    data.writeUTF(detail.author);data.writeInt(cover.size);data.write(cover)
                }
                out.toByteArray()
            }
            val bytes=body+hash(body);require(bytes.size<=MAX_RECORD)
            val dir=directory(context);check(dir.isDirectory||dir.mkdirs())
            val target=record(context,book)
            val stream=target.startWrite()
            try{stream.write(bytes);target.finishWrite(stream)}catch(e:Exception){target.failWrite(stream);throw e}
            val entries=dir.listFiles().orEmpty().filter{it.isFile&&it.name.matches(Regex("[a-f0-9]{64}\\.meta"))}
                .sortedBy{it.lastModified()}
            var total=entries.sumOf{it.length()};var count=entries.size
            for(file in entries){
                if(total<=MAX_TOTAL&&count<=MAX_ENTRIES)break
                if(file==target.baseFile)continue
                val length=file.length()
                if(file.delete()){total-=length;count--}
            }
        }
    }
}
