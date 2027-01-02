package app.stratos.ui

import com.atilika.kuromoji.ipadic.Tokenizer
import java.lang.ref.SoftReference

/** Only initialize the dictionary for Japanese text with kanji. Never retain the input. */
internal object JapaneseReadings {
    private var cached=SoftReference<Tokenizer>(null)

    @Synchronized fun kana(text:String):String {
        if(text.none { it in '\u3400'..'\u9fff' } || text.length>1024) return text
        val tokenizer=cached.get() ?: Tokenizer().also { cached=SoftReference(it) }
        return buildString {
            for(token in tokenizer.tokenize(text)) {
                val surface=token.surface
                val reading=token.reading
                append(if(surface.any { it in '\u3400'..'\u9fff' } && !reading.isNullOrBlank() && reading!="*") reading else surface)
            }
        }
    }
}
