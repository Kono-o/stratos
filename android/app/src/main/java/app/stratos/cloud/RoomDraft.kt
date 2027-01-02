package app.stratos.cloud

import kotlinx.serialization.Serializable

@Serializable
internal data class RoomDraft(val room:String,val base:List<String>)

internal data class DraftPreview(val songs:List<SharedSong>,val conflict:String?=null)

/** Apply the edits relative to the saved copy. The server still checks the reviewed revision. */
internal fun mergeDraft(base:List<String>,local:List<SharedSong>,remote:List<SharedSong>,links:List<String>):DraftPreview {
    fun conflict(message:String)=DraftPreview(emptyList(),message)
    fun List<String>.positions()=withIndex().associate { it.value to it.index }
    val original=base.positions()
    val mine=local.map { it.id }.positions()
    val theirs=remote.map { it.id }.positions()
    val songs=(local+remote).associateBy { it.id }
    val ids=(theirs.keys+mine.keys).filter { it !in original || (it in mine && it in theirs) }
    if(ids.size>200) return conflict("The merged playlist exceeds 200 songs. Shorten your draft first.")
    if(ids.isEmpty()) return conflict("No songs would remain. Add a song to your draft first.")
    fun Map<String,Int>.before(a:String,b:String):Boolean? {
        val x=get(a) ?: return null
        return x<(get(b) ?: return null)
    }
    for(id in base) {
        if((id in mine)==(id in theirs)) continue
        val remaining=if(id in mine) mine else theirs
        if(ids.any { it in original && original.before(id,it)!=remaining.before(id,it) })
            return conflict("A song was moved on one side and removed on the other. Review the latest copy.")
    }
    // Resolve relative order for every pair. Independent additions use room order as a tie breaker.
    val edges=Array(ids.size){mutableListOf<Int>()}
    val degree=IntArray(ids.size)
    for(i in ids.indices) for(j in i+1 until ids.size) {
        val a=ids[i]
        val b=ids[j]
        val left=mine.before(a,b)
        val right=theirs.before(a,b)
        val old=original.before(a,b)
        val before=when {
            left==null -> right ?: continue
            right==null || left==right -> left
            old==left -> right
            old==right -> left
            else -> return conflict("Both copies added the same songs in different positions.")
        }
        val from=if(before)i else j
        val to=if(before)j else i
        edges[from].add(to)
        degree[to]++
    }
    val sorted=mutableListOf<String>()
    repeat(ids.size) {
        val i=degree.indexOf(0)
        if(i<0) return conflict("The two orders disagree. Reorder your draft or start from a fresh copy.")
        degree[i]=-1
        sorted.add(ids[i])
        edges[i].forEach { degree[it]-- }
    }
    val positions=sorted.positions()
    for((i,song) in remote.withIndex()) if(song.id in links) {
        val a=positions[song.id]
        val b=positions[remote.getOrNull(i+1)?.id]
        if(a==null && b==null) continue
        if(a==null || b!=a+1) return conflict("Keep linked songs together or unlink them in the room first.")
    }
    return DraftPreview(sorted.map { songs.getValue(it) })
}
