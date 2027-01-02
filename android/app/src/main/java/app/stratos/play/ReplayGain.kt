package app.stratos.play

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.id3.InternalFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import kotlin.math.pow

/** Gain can increase only when a peak tag provides corresponding headroom. */
internal fun replayScale(tags:Map<String,String>,mode:Int):Float {
    if(mode !in 1..2) return 1f
    fun value(key:String)=tags["REPLAYGAIN_$key"]?.trim()?.substringBefore(' ')?.removeSuffix("dB")
        ?.toFloatOrNull()?.takeIf { it.isFinite() }
    val album=if(mode==2) value("ALBUM_GAIN") else null
    val gain=album ?: value("TRACK_GAIN") ?: return 1f
    val peak=(if(album!=null) value("ALBUM_PEAK") else null) ?: value("TRACK_PEAK")
    val ceiling=peak?.takeIf { it>0f }?.let { 1f/it } ?: 1f
    return minOf(ceiling,10f.pow(gain.coerceIn(-36f,12f)/20f))
}

@OptIn(UnstableApi::class)
internal fun Player.attachGain(rack:Rack) {
    addListener(object:Player.Listener {
        override fun onTracksChanged(tracks:Tracks) {
            val tags=mutableMapOf<String,String>()
            for(group in tracks.groups) {
                if(group.type!=C.TRACK_TYPE_AUDIO || !group.isSelected) continue
                for(i in 0 until group.length) {
                    if(!group.isTrackSelected(i)) continue
                    val metadata=group.getTrackFormat(i).metadata ?: continue
                    for(n in 0 until metadata.length()) {
                        when(val e=metadata[n]) {
                            is VorbisComment -> tags[e.key.uppercase()]=e.value
                            is InternalFrame -> tags[e.description.uppercase()]=e.text
                            is TextInformationFrame -> e.description?.let { key ->
                                e.values.firstOrNull()?.let { tags[key.uppercase()]=it }
                            }
                        }
                    }
                }
            }
            rack.tagGain(tags)
        }
    })
}
