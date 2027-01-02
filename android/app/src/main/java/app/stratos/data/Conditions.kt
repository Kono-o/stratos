package app.stratos.data

import kotlinx.serialization.Serializable

@Serializable
enum class MatchField(val label:String) {
    ARTIST("Artist"), ALBUM("Album"), GENRE("Genre"), TITLE("Title"), MOOD("Mood"), TAG("Tag")
}

@Serializable
data class Condition(val field:MatchField=MatchField.ARTIST,val text:String="",val exclude:Boolean=false) {
    fun matches(t:Track):Boolean {
        val query=text.trim()
        val hit=when(field) {
            MatchField.ARTIST -> t.artist.contains(query,true)
            MatchField.ALBUM -> t.album?.contains(query,true)==true
            MatchField.GENRE -> t.genre?.contains(query,true)==true || t.genres.any { it.contains(query,true) }
            MatchField.TITLE -> t.title.contains(query,true)
            MatchField.MOOD -> t.mood?.contains(query,true)==true
            MatchField.TAG -> t.tags.any { it.contains(query,true) }
        }
        return hit!=exclude
    }
    val description get()=field.label+(if(exclude) " excludes " else " contains ")+text.trim()
}

@Serializable
data class ConditionGroup(val conditions:List<Condition>,val any:Boolean=false) {
    val valid get()=conditions.size in 1..8 && conditions.all { it.text.isNotBlank() && it.text.length<=100 }
    fun matches(t:Track)=if(any) conditions.any { it.matches(t) } else conditions.all { it.matches(t) }
    val description get()=conditions.joinToString(if(any)" or " else " and ","(",")"){it.description}
}
