package app.stratos

import app.stratos.data.PlaylistGraph
import org.junit.Assert.*
import org.junit.Test

class PlaylistGraphTest {
    @Test fun multipleParentsAndDiamonds() {
        val graph = PlaylistGraph(mapOf("trip" to listOf("drive","weekend"), "drive" to listOf("mix"),
            "weekend" to listOf("mix"), "mix" to emptyList(), "other" to emptyList()))
        assertEquals(listOf("trip","drive","mix","weekend"), graph.sources("trip"))
        assertEquals(listOf("weekend","mix"), graph.sources("weekend"))
        assertFalse(graph.canLink("mix","trip"))
        assertFalse(graph.canLink("trip","trip"))
        assertFalse(graph.canLink("drive","mix"))
        assertTrue(graph.canLink("other","mix"))
    }

    @Test fun unavailableOrCyclicLinksCannotLoop() {
        val graph = PlaylistGraph(mapOf("a" to listOf("b","gone","c"), "b" to listOf("a"), "c" to emptyList()))
        assertEquals(listOf("a","b","c"), graph.sources("a"))
        assertTrue(graph.sources("gone").isEmpty())
        assertFalse(graph.canLink("a","gone"))
    }

    @Test fun deepChainIsIterative() {
        val graph = PlaylistGraph((0..5000).associate { it.toString() to listOf((it + 1).toString()) })
        assertEquals(5001, graph.sources("0").size)
    }

    private val links = mapOf("parent" to listOf("a", "b"), "a" to listOf("shared"),
        "b" to listOf("shared"), "shared" to emptyList())
    private fun collect(graph: PlaylistGraph, root: String = "parent"): List<String> = buildList {
        val direct = mapOf("parent" to listOf("intro", "intro"), "a" to listOf("x", "y", "y"),
            "b" to listOf("intro", "x", "z"), "shared" to listOf("s"))
        val matches = mapOf("parent" to listOf("intro", "x"), "a" to listOf("y", "z"))
        graph.visit(root, direct, matches, { it }) { source, id, smart ->
            add("$source/$id" + if (smart) "*" else "")
        }
    }

    @Test fun directRepeatsSurviveAndFirstSourceWins() {
        assertEquals(listOf("parent/intro", "parent/intro", "parent/x*", "a/y", "a/y", "a/z*", "shared/s"),
            collect(PlaylistGraph(links)))
    }

    @Test fun hidingAtParentLeavesOtherPlaylistsUntouched() {
        val graph = PlaylistGraph(links, mapOf("parent" to setOf("intro", "x", "s")))
        assertEquals(listOf("parent/intro", "parent/intro", "a/y", "a/y", "a/z*"), collect(graph))
        assertEquals(listOf("a/x", "a/y", "a/y", "a/z*", "shared/s"), collect(graph, "a"))
    }

    @Test fun sharedSongIsBlockedOnlyWhenEveryPathHidesIt() {
        val one = mapOf("a" to setOf("s", "z"))
        assertTrue("shared/s" in collect(PlaylistGraph(links, one)))
        assertTrue("b/z" in collect(PlaylistGraph(links, one)))
        assertFalse("shared/s" in collect(PlaylistGraph(links, one + ("b" to setOf("s")))))
    }

    @Test fun newPathCanUnblockADeepSongAndCyclesTerminate() {
        val graph = PlaylistGraph(mapOf("p" to listOf("a", "b"), "a" to listOf("shared"),
            "shared" to listOf("leaf"), "leaf" to listOf("p"), "b" to listOf("c"), "c" to listOf("shared")),
            mapOf("a" to setOf("song")))
        val out = mutableListOf<String>()
        graph.visit("p", mapOf("leaf" to listOf("song")), emptyMap(), { it }) { _, id, _ -> out.add(id) }
        assertEquals(listOf("song"), out)
    }
}
