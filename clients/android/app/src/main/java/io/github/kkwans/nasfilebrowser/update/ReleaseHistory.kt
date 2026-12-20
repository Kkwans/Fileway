package io.github.kkwans.nasfilebrowser.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class ReleaseHistoryState(
    val releases: List<AppRelease> = emptyList(),
    val loading: Boolean = false,
    val cached: Boolean = false,
    val message: String? = null,
)

/** A null selection is the installed build without a public record. It never borrows older notes. */
internal class ReleaseReading(
    releases: List<AppRelease>,
    installedVersion: String,
    candidate: AppRelease?,
    selectedTag: String?,
) {
    val records = UpdatePolicy.records(releases + listOfNotNull(candidate), candidate?.tag)
    val installed = UpdatePolicy.installedRecord(records, installedVersion)
    val localCandidate = installed == null && UpdatePolicy.aheadOfPublicReleases(records, installedVersion)
    val selected = when (selectedTag) {
        null -> candidate?.let { target -> records.firstOrNull { it.tag == target.tag } } ?: installed
        "" -> installed
        else -> records.firstOrNull { it.tag == selectedTag } ?: installed
    }
    val previous = selected?.let { records.getOrNull(records.indexOf(it) + 1) }
}

/** Main-thread owner. Opening notes and a simultaneous explicit check share the same network read.
 * Only the response from the live request may reach the installation policy. */
internal class ReleaseHistory(
    private val scope: CoroutineScope,
    private val readCache: suspend () -> List<AppRelease>,
    private val fetch: suspend () -> ReleaseCatalog,
) {
    private val mutable = MutableStateFlow(ReleaseHistoryState(loading = true))
    val state = mutable.asStateFlow()
    private var request: Deferred<Result<ReleaseCatalog>>? = null

    fun restore(release: AppRelease) {
        val current = mutable.value
        mutable.value = current.copy(releases = UpdatePolicy.records(current.releases + release, release.tag))
    }

    fun load(force: Boolean = false) {
        if (force || request == null) refresh()
    }

    suspend fun checkCatalog(): ReleaseCatalog {
        val snapshot = refresh().await().getOrThrow()
        check(snapshot.complete && !snapshot.stale) { snapshot.warning ?: "更新信息未完整读取，请重试" }
        return snapshot
    }

    private fun refresh(): Deferred<Result<ReleaseCatalog>> {
        request?.takeIf { it.isActive }?.let { return it }
        val firstLoad = request == null
        return scope.async {
            mutable.value = mutable.value.copy(loading = true, message = null)
            try {
                if (firstLoad || mutable.value.releases.isEmpty()) {
                    val cache = try {
                        readCache()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        emptyList()
                    }
                    if (cache.isNotEmpty()) {
                        mutable.value = ReleaseHistoryState(UpdatePolicy.records(cache + mutable.value.releases), loading = true, cached = true)
                    }
                }
                val snapshot = fetch()
                // Atom and the first GitHub page can cover different ranges. Preserve earlier notes
                // for reading; never merge them into the catalog returned to checkCatalog().
                val records = UpdatePolicy.records(snapshot.releases + mutable.value.releases)
                mutable.value = ReleaseHistoryState(
                    releases = records,
                    cached = snapshot.stale,
                    message = snapshot.warning ?: if (!snapshot.complete) "版本记录尚未全部读取" else null,
                )
                Result.success(snapshot)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val retained = mutable.value.releases.isNotEmpty()
                mutable.value = mutable.value.copy(
                    loading = false,
                    cached = retained,
                    message = if (retained) "暂时无法刷新，正在显示缓存记录" else "无法读取版本记录，请检查网络连接",
                )
                Result.failure(error)
            }
        }.also { request = it }
    }
}
