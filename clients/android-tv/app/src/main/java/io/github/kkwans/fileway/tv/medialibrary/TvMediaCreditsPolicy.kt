package io.github.kkwans.fileway.tv.medialibrary

import io.github.kkwans.nasfilebrowser.data.*
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** A credit may represent a single declaration, even if another credit has exactly the same name. */
internal data class TvPersonOrigin(val work: MediaCatalogRef, val revision: Long, val creditIds: Set<String>)

internal data class TvCreditProfile(
    val id: String, val name: String, val roles: List<String>, val portraitEndpoint: String?, val kind: String = "",
) {
    override fun toString() = "TvCreditProfile(redacted)"
}

private val onlinePersonId = Regex("tmdb_person_[1-9][0-9]*")

// The person search endpoint supplies its own browsable identities. A detail credit, however,
// may use an NFO person key or a per-item, per-revision provider credit key.
internal fun tvUsesPersonWorks(personId: String, fromCredit: Boolean): Boolean =
    !fromCredit || onlinePersonId.matches(personId)

private fun MediaCredit.roleLabels(): List<String> {
    val labels = (listOf(role) + roles).map(String::trim).filter(String::isNotBlank).distinct()
    return when (kind) {
        "actor" -> labels
            .filterNot { it == "演员" || it.equals("actor", true) }
            .map { it.removePrefix("饰").trim() }
            .filter(String::isNotBlank)
            .ifEmpty { listOf("演员") }
        "director" -> listOf("导演")
        "writer" -> listOf("编剧")
        else -> labels.ifEmpty { listOf("主创") }
    }
}

internal fun tvCreditProfiles(credits: List<MediaCredit>): List<TvCreditProfile> =
    credits.groupBy { it.personId }.map { (id, rows) ->
        val kind = when {
            rows.any { it.kind.equals("director", true) } -> "director"
            rows.any { it.kind.equals("actor", true) } -> "actor"
            rows.any { it.kind.equals("writer", true) } -> "writer"
            else -> rows.firstOrNull()?.kind?.lowercase().orEmpty()
        }
        TvCreditProfile(id, rows.firstNotNullOfOrNull { it.name.trim().takeIf(String::isNotEmpty) } ?: "演职人员",
            rows.flatMap { it.roleLabels() }.distinct(), rows.firstNotNullOfOrNull { it.portraitEndpoint }, kind)
    }

internal fun TvCatalogArtworkRequests.peopleFromCredits(credits: List<MediaCredit>): List<TvMediaPerson> =
    tvCreditProfiles(credits).map {
        TvMediaPerson(it.id, it.name, it.roles.joinToString(" · "), portrait = it.portraitEndpoint?.let(::forEndpoint), kind = it.kind)
    }

internal fun tvPersonError(kind: MediaFailureKind): String? = when (kind) {
    MediaFailureKind.FORBIDDEN -> "当前账号无权查看这位演职人员的作品。"
    MediaFailureKind.NOT_FOUND -> "演职人员资料或关联作品已不存在，或当前账号无法访问。"
    MediaFailureKind.CONFLICT, MediaFailureKind.CURSOR_STALE, MediaFailureKind.CURSOR_EXPIRED ->
        "演职人员资料已变化，请重试或返回作品详情重新打开。"
    else -> null
}

internal fun tvVerifiedProfile(
    person: MediaCatalogPersonRef, item: MediaItemSummary, workId: String, revision: Long,
    ids: Set<String>, credits: List<MediaCredit>,
): TvCreditProfile? {
    if (person.libraryId != item.libraryId || workId != item.id || revision != item.revision || ids.isEmpty()) return null
    val matching = credits.filter { it.personId == person.personId && it.id in ids }
    if (matching.mapTo(mutableSetOf()) { it.id } != ids) return null
    val profile = tvCreditProfiles(matching).singleOrNull() ?: return null
    val prefix = "/api/media-library/v1/libraries/${item.libraryId}/items/${item.id}/artwork/"
    return profile.copy(portraitEndpoint = profile.portraitEndpoint?.takeIf { it.startsWith(prefix) })
}

internal class TvVerifiedCredit(val profile: TvCreditProfile, val card: MediaCatalogCard?)

/** Re-read the actual work under its live account and device session. Replaying the paged
 * credits is necessary when the selected person was beyond the detail's first 20 entries. */
internal suspend fun MediaLibraryRepository.verifyTvPersonOrigin(
    person: MediaCatalogPersonRef, origin: TvPersonOrigin,
): MediaReadResult<TvVerifiedCredit> {
    val work = origin.work
    fun failure(kind: MediaFailureKind) = MediaReadResult.Failure(scope, MediaFailure(kind))
    if (work.scope != scope || work.libraryId != person.libraryId || origin.creditIds.isEmpty()) {
        return failure(MediaFailureKind.FORBIDDEN)
    }
    var cursor: MediaCatalogCursor? = null
    for (index in 1..50) {
        val result = catalogDetail(work, cursor)
        coroutineContext.ensureActive()
        if (result.scope != scope) return failure(MediaFailureKind.FORBIDDEN)
        val detail = when (result) {
            is MediaReadResult.Failure -> return result
            is MediaReadResult.Success -> result.value
        }
        if (detail is MediaCatalogDetail.Partial) {
            cursor = detail.nextCursor
            continue
        }
        val complete = detail as MediaCatalogDetail.Complete
        val item = complete.detail.item
        if (item.id != work.itemId || item.libraryId != work.libraryId || item.revision != origin.revision ||
            complete.card?.let { it.ref != work || it.revision != origin.revision } == true) {
            return failure(MediaFailureKind.CONFLICT)
        }
        var page = complete.detail.credits
        val matched = linkedMapOf<String, MediaCredit>()
        for (part in 1..50) {
            if (page.revision != origin.revision) return failure(MediaFailureKind.CONFLICT)
            for (credit in page.items) {
                if (credit.id in origin.creditIds && credit.personId == person.personId) matched[credit.id] = credit
            }
            if (matched.size == origin.creditIds.size) {
                val profile = tvVerifiedProfile(person, item, work.itemId, origin.revision, origin.creditIds, matched.values.toList())
                    ?: return failure(MediaFailureKind.CONFLICT)
                val card = complete.card?.takeIf { it.actions.can(MediaCatalogAction.OPEN_DETAILS) }
                return MediaReadResult.Success(scope, TvVerifiedCredit(profile, card), null)
            }
            val after = page.nextCursor ?: return failure(MediaFailureKind.CONFLICT)
            val next = listItemCredits(work.libraryId, work.itemId, origin.revision, limit = 100, cursor = after)
            coroutineContext.ensureActive()
            if (next.scope != scope) return failure(MediaFailureKind.FORBIDDEN)
            page = when (next) {
                is MediaReadResult.Failure -> return next
                is MediaReadResult.Success -> next.value
            }
        }
        return failure(MediaFailureKind.UNAVAILABLE)
    }
    return failure(MediaFailureKind.UNAVAILABLE)
}
