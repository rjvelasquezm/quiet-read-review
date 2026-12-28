package com.chmouel.liseur.reader

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.ReaderTheme

/** Temporary top navigation; never re-lay out the book for this row. */
@Composable
internal fun QuietReaderNavigation(
    theme: ReaderTheme,
    bookmarked: Boolean,
    onLibrary: () -> Unit,
    onContents: () -> Unit,
    onBookmark: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(color = theme.background, contentColor = theme.chromeForeground, modifier = modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            QuietButton(stringResource(R.string.quiet_library), onLibrary, Modifier.weight(1f))
            QuietButton(stringResource(R.string.reader_contents), onContents, Modifier.weight(1.2f))
            IconButton(onClick = onBookmark) {
                Icon(if (bookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                    stringResource(if (bookmarked) R.string.reader_remove_bookmark else R.string.reader_add_bookmark))
            }
            QuietButton("⋮", onMore, Modifier.widthIn(min = 48.dp), stringResource(R.string.more_options))
        }
    }
}

/** One unobtrusive transport target remains within the same thin bottom reserve. */
@Composable
internal fun QuietReaderControls(
    theme: ReaderTheme,
    playing: Boolean,
    pausedHere: Boolean,
    revealed: Boolean,
    showNarrationTools: Boolean,
    modeEnabled: Boolean,
    onListen: () -> Unit,
    onAudioOnly: () -> Unit,
    onTypography: () -> Unit,
    speed: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(color = theme.background, contentColor = theme.chromeForeground, modifier = modifier.fillMaxWidth()) {
        val transport = stringResource(when {
            playing -> R.string.whole_book_pause
            pausedHere -> R.string.whole_book_resume
            else -> R.string.home_listen
        })
        Row(
            Modifier.fillMaxWidth().windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
            ),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!revealed) {
                QuietButton(transport, onListen, Modifier.widthIn(min = 96.dp))
            } else {
                QuietButton(transport, onListen, Modifier.weight(1f))
                if (showNarrationTools) {
                    speed()
                    QuietButton(stringResource(R.string.quiet_audio_only), onAudioOnly,
                        Modifier.weight(1.35f), enabled = modeEnabled)
                }
                QuietButton("Aa", onTypography, Modifier.weight(.65f), stringResource(R.string.reader_typography))
            }
        }
    }
}

@Composable
private fun QuietButton(label: String, action: () -> Unit, modifier: Modifier,
                        description: String = label, enabled: Boolean = true) {
    Box(
        modifier.heightIn(min = 48.dp).widthIn(min = 48.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = action)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Non-inline boundary: the existing ReaderScreen exceeds JVM's 64 KiB
 * method limit when the giant reading surface is inlined into it. */
@Composable
internal fun ReaderSurface(
    modifier: Modifier,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    Box(modifier = modifier, content = content)
}
