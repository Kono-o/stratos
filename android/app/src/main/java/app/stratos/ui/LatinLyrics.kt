package app.stratos.ui

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Conversion is scoped to this lyrics page and never writes the text to storage. */
@Composable
internal fun romanised(enabled: Boolean, source: Any, mode:Int, lines: () -> List<String>): List<String?> {
    if (!enabled || Build.VERSION.SDK_INT < 29) return emptyList()
    return key(source,mode) {
        produceState<List<String?>>(emptyList()) {
            value = withContext(Dispatchers.Default) {
                val input = lines()
                if (input.none { line -> line.any { it.code > 255 && it.isLetter() } }) return@withContext emptyList()
                val kana = mode==1 || mode!=2 && input.any { line -> line.any { it in '\u3040'..'\u30ff' } }
                val convert = converter(kana) ?: return@withContext emptyList()
                val cache = mutableMapOf<String, String?>()
                input.map { text ->
                    ensureActive()
                    if (text.isBlank() || text.length > 8192) null
                    else if (text in cache) cache[text]
                    else runCatching { convert(text) }.getOrNull()?.takeUnless { it == text || it.isBlank() }
                        .also { cache[text] = it }
                }
            }
        }.value
    }
}

@RequiresApi(29)
private fun converter(kana: Boolean): ((String) -> String)? = runCatching {
    // Avoid reading Japanese kanji as Mandarin when kana are present.
    val id = if (kana) "Hiragana-Latin; Katakana-Latin" else "Any-Latin"
    val transliterator = android.icu.text.Transliterator.getInstance(id)
    val convert: (String) -> String = { line ->
        val reading=if(kana) runCatching { JapaneseReadings.kana(line) }.getOrDefault(line) else line
        transliterator.transliterate(reading)
    }
    convert
}.getOrNull()
