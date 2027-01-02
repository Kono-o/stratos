package app.stratos.play

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

/** Keeps moving covers that were shown lately, in space the phone may take back. */
@OptIn(UnstableApi::class)
internal fun filmCache(context: Context): Cache =
    SimpleCache(File(context.cacheDir, "films"), LeastRecentlyUsedCacheEvictor(160L * 1024 * 1024), StandaloneDatabaseProvider(context))
