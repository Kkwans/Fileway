package io.github.kkwans.fileway.tv

import io.github.kkwans.nasfilebrowser.app.ResourceRef
import java.text.Collator
import java.time.Instant
import java.util.Locale

enum class TvDirectoryOrder(val label: String) {
    DEFAULT("默认顺序"), ASC("名称升序"), DESC("名称降序"), MODIFIED("最近修改"), SIZE("大小降序")
}

/** Presentation only. Keep raw server rows and opaque paths for explicit opens. */
internal fun ResourceRef.visibleInTvBrowser(hideHashFolders: Boolean) =
    !hideHashFolders || !directory || !name.startsWith('#')

internal fun List<ResourceRef>.tvFolderVisibility(hideHashFolders: Boolean): List<ResourceRef> =
    if (hideHashFolders) filter { it.visibleInTvBrowser(true) } else this

internal fun orderedTvDirectory(visible: List<ResourceRef>, order: TvDirectoryOrder): List<ResourceRef> {
    val folders = compareBy<ResourceRef> { !it.directory }
    // Keep the existing stable default. Explicit name sorting also collates Chinese with Latin titles.
    val defaultOrder = compareBy<ResourceRef> { it.name.lowercase(Locale.ROOT) }
    val comparison = when (order) {
        TvDirectoryOrder.DEFAULT -> defaultOrder
        TvDirectoryOrder.ASC, TvDirectoryOrder.DESC -> {
            val collator = Collator.getInstance(Locale.CHINA).apply { strength = Collator.SECONDARY }
            val names = Comparator<ResourceRef> { a, b -> collator.compare(a.name, b.name) }
            if (order == TvDirectoryOrder.DESC) names.reversed() else names
        }
        TvDirectoryOrder.SIZE -> compareByDescending<ResourceRef> { it.size }.then(defaultOrder)
        TvDirectoryOrder.MODIFIED -> {
            val dates = visible.associate { file ->
                file.modified to file.modified.takeIf { it.isNotBlank() }?.let { runCatching { Instant.parse(it) }.getOrNull() }
            }
            compareByDescending<ResourceRef> { dates[it.modified] }.thenByDescending { it.modified }.then(defaultOrder)
        }
    }
    return visible.sortedWith(folders.then(comparison))
}
