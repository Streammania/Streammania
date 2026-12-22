package app.embertv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import app.embertv.data.ALL
import app.embertv.data.Category
import app.embertv.data.Channel
import app.embertv.data.ContentType
import app.embertv.data.FAVOURITES
import app.embertv.data.RECENT
import app.embertv.data.Repository
import app.embertv.data.toChannel
import kotlinx.coroutines.CancellationException

/*
 * The categories of Live TV and the guide (TV, phone and over live TV), so they all agree: your own
 * first (Favourites, then what you watched last), then the provider's.
 */

/** The profile's favourite channels, or the ones watched last (newest first), as saved on the device. */
fun AppViewModel.savedChannels(categoryId: String): List<Channel>? = when (categoryId) {
    FAVOURITES -> favourites.filter { it.type == ContentType.LIVE }.map { it.toChannel() }
    // Leaving out anything since hidden, or in a category this profile can't see.
    RECENT -> recentChannels.map { it.toChannel() }.filter { c ->
        val r = repo
        r == null || (c.streamId !in r.hiddenChannels && (c.categoryId.isEmpty() || r.filter(ContentType.LIVE, c.categoryId)))
    }
    else -> null
}

/** [provider]'s categories with Favourites, Recently watched (once there are any) and All channels in front. */
@Composable
fun rememberLiveCategories(vm: AppViewModel, provider: List<Category>): List<Category> {
    val watched = vm.recentChannels.isNotEmpty()
    return remember(provider, watched) {
        listOfNotNull(
            Category(FAVOURITES, "Favourites"),
            if (watched) Category(RECENT, "Recently watched") else null,
            Category(ALL, "All channels"),
        ) + provider
    }
}

/**
 * The category to show: the one picked, or when first opened, Favourites if there are any, else the
 * one used last time, else the provider's first. It's then kept, so adding a first favourite doesn't
 * move you.
 */
@Composable
fun rememberLiveCategory(vm: AppViewModel, section: SectionState, categories: List<Category>, provider: List<Category>): String {
    val start = remember(section, provider) {
        when {
            vm.favourites.any { it.type == ContentType.LIVE } -> FAVOURITES
            else -> vm.prefs.lastLiveCategory.takeIf { id -> id != FAVOURITES && categories.any { it.id == id } }
                ?: provider.firstOrNull()?.id ?: ALL
        }
    }
    LaunchedEffect(section, start) {
        if (section.categoryId == null) {
            section.categoryId = start
            val at = categories.indexOfFirst { it.id == start }
            if (at > 4) runCatching { section.rail.scrollToItem(at - 2) }
        }
    }
    val picked = section.categoryId
    LaunchedEffect(picked) { if (picked != null) vm.prefs.lastLiveCategory = picked }
    return picked ?: start
}

/**
 * A category's channels. Favourites and Recently watched are on the device, so they show at once;
 * whether each has catch-up is then filled in from the provider.
 */
@Composable
fun rememberLiveChannels(vm: AppViewModel, repo: Repository, section: SectionState, categoryId: String): LoadResult<List<Channel>> {
    val saved = vm.savedChannels(categoryId)
    if (saved == null) {
        val load by rememberLoad(repo, categoryId, vm.reloadToken) { repo.channels(categoryId) }
        return load
    }
    // Fresh for each category, so one's channels are never shown under the other.
    val channels = androidx.compose.runtime.key(categoryId) {
        val list by produceState(saved, repo, vm.reloadToken, saved) {
            value = saved
            value = try {
                repo.resolveAll(saved)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                saved
            }
        }
        list
    }
    if (categoryId == RECENT) {
        // The last one watched has moved to the front: show it there.
        LaunchedEffect(saved.firstOrNull()?.streamId) { runCatching { section.list(categoryId).scrollToItem(0) } }
    }
    return remember(channels) { LoadResult.Ok(channels) }
}
