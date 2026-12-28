package com.chmouel.liseur.reader

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.ReaderTheme
import com.chmouel.liseur.reader.chrome.ChromeEdgeFade
import com.chmouel.liseur.ui.windowWidth

/** Existing advanced chrome, extracted to keep ReaderScreen below the JVM method size limit. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderAdvancedChrome(
    theme: ReaderTheme,
    title: String,
    hasAudio: Boolean,
    chooseNarration: (() -> Unit)?,
    bookmarked: Boolean,
    onBack: () -> Unit,
    onStopAudio: () -> Unit,
    onSearch: () -> Unit,
    onTypography: () -> Unit,
    onContents: () -> Unit,
    onBookmark: () -> Unit,
    onMore: () -> Unit,
) {
    Column {
        // Back, six actions and edge padding take 344 dp before the title.
        val separateRow = (hasAudio || chooseNarration != null) && windowWidth() < 440.dp
        val narrationButton: @Composable () -> Unit = {
            if (hasAudio) {
                IconButton(
                    onClick = onStopAudio,
                ) {
                    Icon(Icons.AutoMirrored.Outlined.MenuBook, stringResource(R.string.audiobook_stop))
                }
            } else if (chooseNarration != null) {
                IconButton(onClick = chooseNarration) {
                    Icon(Icons.Outlined.Headphones, stringResource(R.string.audiobook_choose))
                }
            }
        }
        val bookTitle: @Composable (Modifier) -> Unit = { modifier ->
            Text(
                text = title,
                modifier = modifier,
                color = theme.chromeForeground,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TopAppBar(
            title = { if (!separateRow) bookTitle(Modifier) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.reader_back),
                    )
                }
            },
            actions = {
                if (!separateRow) narrationButton()
                IconButton(onClick = onSearch) {
                    Icon(
                        Icons.Outlined.Search,
                        contentDescription = stringResource(R.string.reader_search),
                    )
                }
                // "Aa" is what a reader looks for and what every other
                // reading app draws here, so it stays — but it is a
                // picture of two letters, not a word, and TalkBack
                // announcing "Aa" describes nothing. The button says
                // what it opens instead.
                val typographyLabel = stringResource(R.string.reader_typography)
                IconButton(
                    onClick = onTypography,
                    modifier = Modifier.semantics {
                        contentDescription = typographyLabel
                    },
                ) {
                    Text(
                        text = "Aa",
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                IconButton(onClick = onContents) {
                    Icon(
                        Icons.AutoMirrored.Outlined.List,
                        contentDescription = stringResource(R.string.reader_contents),
                    )
                }
                // The bar owns this corner while it is up, ribbon and
                // all, so it owns the bookmark with it. Next to the
                // corner, with only the overflow past it.
                IconButton(onClick = onBookmark) {
                    Icon(
                        if (bookmarked) {
                            Icons.Filled.Bookmark
                        } else {
                            Icons.Outlined.BookmarkBorder
                        },
                        contentDescription = stringResource(
                            if (bookmarked) {
                                R.string.reader_remove_bookmark
                            } else {
                                R.string.reader_add_bookmark
                            },
                        ),
                    )
                }
                IconButton(onClick = onMore) {
                    Icon(
                        Icons.Outlined.MoreVert,
                        contentDescription = stringResource(R.string.more_options),
                    )
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = theme.background,
                navigationIconContentColor = theme.chromeForeground,
                actionIconContentColor = theme.chromeForeground,
            ),
        )
        if (separateRow) {
            Surface(color = theme.background, contentColor = theme.chromeForeground) {
                Row(
                    Modifier.fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                        .padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    bookTitle(Modifier.weight(1f))
                    narrationButton()
                }
            }
        }
        ChromeEdgeFade(theme = theme, solidAtTop = true)
    }
}
