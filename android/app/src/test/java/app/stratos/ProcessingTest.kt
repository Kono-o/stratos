package app.stratos

import app.stratos.play.replayScale
import app.stratos.ui.JapaneseReadings
import org.junit.Assert.*
import org.junit.Test

class ProcessingTest {
    @Test fun tagGainUsesPeakAndAlbumFallback() {
        val tags=mapOf("REPLAYGAIN_TRACK_GAIN" to "+6.0 dB","REPLAYGAIN_TRACK_PEAK" to "0.8",
            "REPLAYGAIN_ALBUM_GAIN" to "-6 dB")
        assertEquals(1f,replayScale(tags,0),0f)
        assertEquals(1.25f,replayScale(tags,1),.001f)
        assertEquals(.501f,replayScale(tags,2),.001f)
        assertEquals(1.25f,replayScale(tags-"REPLAYGAIN_ALBUM_GAIN",2),.001f)
        assertEquals(1f,replayScale(tags-"REPLAYGAIN_TRACK_PEAK",1),0f)
        assertEquals(1f,replayScale(mapOf("REPLAYGAIN_TRACK_GAIN" to "NaN"),1),0f)
    }
    @Test fun contextualKanjiAndLatinWords() {
        val text=JapaneseReadings.kana("東京の大学で Android")
        assertTrue(text.contains("トウキョウ"))
        assertTrue(text.contains("ダイガク"))
        assertTrue(text.contains("Android"))
        assertEquals("こんにちは",JapaneseReadings.kana("こんにちは"))
    }
}
