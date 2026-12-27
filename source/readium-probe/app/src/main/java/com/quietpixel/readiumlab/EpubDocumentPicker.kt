package com.quietpixel.readiumlab

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract

/** A generic system document picker, because EPUB MIME mappings vary by provider.
 * No filesystem permission: selected URIs alone enter the existing validated import pipeline. */
internal class EpubDocumentPicker:ActivityResultContract<Unit,List<Uri>>(){
    override fun createIntent(context:Context,input:Unit)=
        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true)
    override fun parseResult(resultCode:Int,intent:Intent?):List<Uri>{
        if(resultCode!=Activity.RESULT_OK||intent==null)return emptyList()
        val result=linkedSetOf<Uri>()
        intent.data?.let{result.add(it)}
        intent.clipData?.let{clip->for(n in 0 until clip.itemCount)clip.getItemAt(n).uri?.let{result.add(it)}}
        return result.toList()
    }
}
