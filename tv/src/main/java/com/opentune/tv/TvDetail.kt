package com.opentune.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.opentune.data.MusicRepository
import com.opentune.data.offline.OfflineAccountStore
import com.opentune.data.releases.NewReleases

/** An album or playlist: its songs under a header with its cover. */
@Composable
fun CollectionScreen(nav: TvNav, dest: Dest.Collection) {
    val (state, retry) = rememberLoad(dest.browseId) { MusicRepository.collection(dest.browseId) }
    when (val s = state) {
        Load.Loading -> SongListPage(nav, dest.title.orEmpty(), "Loading…", emptyList(), dest.title ?: "Playlist", "", art = dest.art)
        Load.Failed -> LoadFailed(dest.title ?: "this page", retry)
        is Load.Done -> {
            val c = s.value
            SongListPage(
                nav, c.title, listOf(c.subtitle, "${c.songs.size} songs").filter { it.isNotBlank() }.joinToString(" · "),
                c.songs, c.title, "Nothing in here yet.", art = c.thumbnailUrl ?: dest.art,
            )
        }
    }
}

/** An artist: a face, their top songs, then their albums, singles and similar artists. */
@Composable
fun ArtistScreen(nav: TvNav, dest: Dest.Artist) {
    val (state, retry) = rememberLoad(dest.browseId) { MusicRepository.artist(dest.browseId) }
    when (val s = state) {
        Load.Loading -> SongListPage(nav, dest.name.orEmpty(), "Loading…", emptyList(), dest.name ?: "Artist", "", round = true)
        Load.Failed -> LoadFailed(dest.name ?: "this artist", retry)
        is Load.Done -> {
            val page = s.value
            val name = page.name ?: dest.name.orEmpty()
            SongListPage(
                nav, name, page.subscriberCountText, page.songs.take(TOP_SONGS), name, "No songs on this page.",
                art = page.thumbnailUrl, round = true, note = page.description,
                more = {
                    item(key = "follow") { ArtistFollowItem(browseId = dest.browseId, name = name) }
                    page.sections.filter { it.items.isNotEmpty() }.forEachIndexed { i, shelf ->
                        item(key = "shelf:$i:${shelf.title}") {
                            TvShelf(shelf.title, subtitle = shelf.subtitle.takeIf { it.isNotBlank() }) {
                                items(shelf.items, key = null) { item -> ShelfCard(item, { nav.openShelfItem(item, name) }) }
                            }
                        }
                    }
                },
            )
        }
    }
}

private const val TOP_SONGS = 8

/**
 * Follow or stop following this artist, from the offline account the device holds: no YouTube
 * sign-in needed, which is what makes it something a TV can do on its own.
 */
@Composable
private fun ArtistFollowItem(browseId: String, name: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val followed by OfflineAccountStore.followed.collectAsState()
    val following = followed.any { it.browseId == browseId }
    TvSurface(
        onClick = if (following) {
            { OfflineAccountStore.unfollow(browseId) }
        } else {
            {
                OfflineAccountStore.follow(browseId, name, null, emptySet())
                NewReleases.schedule(context)
            }
        },
        modifier = modifier,
    ) { _ ->
        Row(
            Modifier.fillMaxWidth().padding(horizontal = TvSafe.Horizontal, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f, fill = false))
            TvButton(
                if (following) "Following" else "Follow",
                if (following) {
                    { OfflineAccountStore.unfollow(browseId) }
                } else {
                    { OfflineAccountStore.follow(browseId, name, null, emptySet()) }
                },
                primary = !following,
            )
        }
    }
}

