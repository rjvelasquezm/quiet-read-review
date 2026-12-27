package com.quietpixel.readiumlab

import android.app.AlertDialog
import android.content.Context

/** Dialogs match the explicit book paper rather than the phone's unrelated light/dark preference.
 * Use platform alert layout so touch targets and safe area remain Android's responsibility. */
internal object QuietDialogs {
    fun theme(paper:ReaderStyle.Paper)=when(paper){
        ReaderStyle.Paper.PAPER->R.style.QuietDialogPaper
        ReaderStyle.Paper.WHITE->R.style.QuietDialogWhite
        ReaderStyle.Paper.NIGHT->R.style.QuietDialogNight
    }
    fun builder(context:Context,paper:ReaderStyle.Paper)=AlertDialog.Builder(context,theme(paper))
}
