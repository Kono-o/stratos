package app.stratos.data

import kotlinx.serialization.Serializable

@Serializable
enum class CollectionOrder(val label: String) { IN_ORDER("In order"), RANDOM("Random"), BALANCED("Balanced") }

@Serializable
data class CollectionPlayback(
    val order: CollectionOrder = CollectionOrder.IN_ORDER,
    val offline: Boolean = false,
    val linked: Boolean? = null,
    val skipExplicit: Boolean = false,
    val crossfade: Int? = null,
) {
    fun balanced(default: Boolean) = when (order) {
        CollectionOrder.IN_ORDER -> default
        CollectionOrder.RANDOM -> false
        CollectionOrder.BALANCED -> true
    }
    fun eligible(tracks: List<Track>, saved: Set<String>?): List<Int> = tracks.indices.filter { i ->
        (!skipExplicit || tracks[i].explicit != true) && (saved == null || tracks[i].id in saved)
    }

    val summary get() = buildList {
        add(order.label)
        if (offline) add("Saved only")
        if (linked != null) add(if (linked) "Links on" else "Links off")
        if (skipExplicit) add("Skip explicit")
    }.joinToString(" · ")
}
