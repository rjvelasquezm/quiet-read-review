package com.quietpixel.readiumlab

import android.view.ActionMode
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.epub.EpubPreferences
import org.readium.r2.navigator.epub.css.FontStyle
import org.readium.r2.navigator.preferences.FontFamily
import org.readium.r2.navigator.preferences.Theme
import org.readium.r2.navigator.preferences.TextAlign
import org.readium.r2.shared.ExperimentalReadiumApi

@OptIn(ExperimentalReadiumApi::class)
object ReaderTypography {
    private val literata=FontFamily("Quiet Literata")
    private val garamond=FontFamily("Quiet EB Garamond")
    private val atkinson=FontFamily("Quiet Atkinson Hyperlegible Next")
    fun configuration(selectionCallback:ActionMode.Callback?=null)=EpubNavigatorFragment.Configuration {
        if(selectionCallback!=null)selectionActionModeCallback=selectionCallback
        // Only app-bundled, OFL-licensed font files are served. No font downloads.
        servedAssets += "fonts/.*"
        shouldApplyInsetsPadding=false // The native Activity safe-area owns all system insets.
        addFontFamilyDeclaration(literata, listOf(FontFamily.SERIF)){
            addFontFace{addSource("fonts/Literata.ttf");setFontStyle(FontStyle.NORMAL);setFontWeight(200..900)}
            addFontFace{addSource("fonts/Literata-Italic.ttf");setFontStyle(FontStyle.ITALIC);setFontWeight(200..900)}
        }
        addFontFamilyDeclaration(garamond,listOf(FontFamily.SERIF)){
            addFontFace{addSource("fonts/EBGaramond.ttf");setFontStyle(FontStyle.NORMAL);setFontWeight(400..800)}
            addFontFace{addSource("fonts/EBGaramond-Italic.ttf");setFontStyle(FontStyle.ITALIC);setFontWeight(400..800)}
        }
        addFontFamilyDeclaration(atkinson,listOf(FontFamily.SANS_SERIF)){
            addFontFace{addSource("fonts/Atkinson.ttf");setFontStyle(FontStyle.NORMAL);setFontWeight(200..800)}
            addFontFace{addSource("fonts/Atkinson-Italic.ttf");setFontStyle(FontStyle.ITALIC);setFontWeight(200..800)}
        }
    }
    fun preferences(style:ReaderStyle):EpubPreferences=EpubPreferences(
        fontFamily=when(style.face()){
            ReaderStyle.Face.LITERATA->literata
            ReaderStyle.Face.GARAMOND->garamond
            ReaderStyle.Face.ATKINSON->atkinson
            ReaderStyle.Face.PUBLISHER->null
        },
        theme=when(style.paper()){
            ReaderStyle.Paper.PAPER->Theme.SEPIA
            ReaderStyle.Paper.WHITE->Theme.LIGHT
            ReaderStyle.Paper.NIGHT->Theme.DARK
        },
        fontSize=style.effectiveScale(),
        fontWeight=if(style.authorLayout())null else style.weight().value,
        pageMargins=style.margin().value,
        publisherStyles=style.authorLayout(),
        // Expose deeper reflow only as an explicit choice, never silently strip layout.
        lineHeight=if(style.authorLayout())null else style.leading().value,
        textAlign=if(style.authorLayout())null else if(style.alignment()==ReaderStyle.Alignment.JUSTIFY)TextAlign.JUSTIFY else TextAlign.START,
        hyphens=if(style.authorLayout())null else style.hyphens(),
        paragraphSpacing=if(style.authorLayout())null else style.paragraph().value,
        scroll=style.scroll()
    )
}
