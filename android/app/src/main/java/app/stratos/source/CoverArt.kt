package app.stratos.source

import coil3.intercept.Interceptor
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.size.pxOrElse

/**
 * Lists from YouTube carry covers of about 120 pixels, which look smeared on anything larger than a thumbnail.
 * The same picture is served at any size, so the address is rewritten to fit the space it's shown in.
 */
object CoverArt {
    /** Few enough that one cover is reused between screens instead of being fetched for each. */
    val SIZES = listOf(226, 544, 1200)
    private val GOOGLE = Regex("""^https://(?:lh\d|yt\d)\.(?:googleusercontent|ggpht)\.com/.+=""")
    private val GOOGLE_SIZE = Regex("""=(?:w\d+-h\d+|s\d+)[^/=]*$""")
    private val APPLE = Regex("""/\d+x\d+bb(?:-\d+)?(\.\w+)$""")
    private val STILL = Regex("""^(https://i\.ytimg\.com/vi/[\w-]{11}/)(?:mqdefault|hqdefault|hq720|sddefault|default|maxresdefault)\.jpg""")

    fun step(pixels: Int) = SIZES.firstOrNull { it >= pixels * .85f } ?: SIZES.last()

    fun at(address: String, step: Int): String = when {
        GOOGLE.containsMatchIn(address) && GOOGLE_SIZE.containsMatchIn(address) -> address.replace(GOOGLE_SIZE, "=w$step-h$step-l90-rj")
        address.contains("mzstatic.com/") -> address.replace(APPLE) { "/${step}x${step}bb${it.groupValues[1]}" }
        // Only the smallest and the widest stills come without black bars above and below.
        else -> STILL.find(address)?.let { it.groupValues[1] + if (step <= SIZES.first()) "mqdefault.jpg" else "hq720.jpg" } ?: address
    }

    /** Every size of a cover, largest first. Just the address itself when it can't be resized. */
    fun all(address: String) = SIZES.reversed().map { at(address, it) }.distinct()
}

/** Gives every picture in the app the size it's shown at, and falls back on any size that's already on the phone. */
class SharpCovers(private val largest: () -> Int) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val address = chain.request.data as? String ?: return chain.proceed()
        val pixels = maxOf(chain.size.width.pxOrElse { 0 }, chain.size.height.pxOrElse { 0 }).takeIf { it > 0 } ?: 1200
        val wanted = CoverArt.at(address, minOf(CoverArt.step(pixels), largest()))
        if (wanted == address) return chain.proceed()
        suspend fun load(url: String, network: Boolean) = chain.withRequest(
            chain.request.newBuilder().data(url).memoryCacheKey(url).diskCacheKey(url).apply { if (!network) networkCachePolicy(CachePolicy.DISABLED) }.build(),
        ).proceed()
        val first = load(wanted, true)
        if (first !is ErrorResult) return first
        // Offline, or a video without a wide still. Another size is better than none.
        for (other in (CoverArt.all(address) + address).distinct() - wanted) load(other, false).let { if (it !is ErrorResult) return it }
        return load(address, true)
    }
}
