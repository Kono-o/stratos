package app.stratos.data

import java.time.LocalDate
import java.time.ZoneId

const val MAX_SECTIONS = 12

/** A single unnamed active section still round-trips through the original object format. */
fun String?.smartSections(): List<SmartRule> {
    if (this == null) return emptyList()
    if (!trimStart().startsWith("[")) return listOfNotNull(smartRule())
    return runCatching { AppJson.decodeFromString<List<SmartRule>>(this) }.getOrNull()
        ?.takeIf { it.size <= MAX_SECTIONS && it.all(SmartRule::valid) }.orEmpty()
}

fun List<SmartRule>.legacyCompatible() = isEmpty() || (size == 1 && first().enabled &&
    first().groups.isEmpty() && first().name.isBlank() && first().order != SmartOrder.DAILY)

fun List<SmartRule>.encodeSections(): String? {
    require(size <= MAX_SECTIONS && all(SmartRule::valid))
    return when {
        isEmpty() -> null
        legacyCompatible() -> AppJson.encodeToString(first())
        else -> AppJson.encodeToString(this)
    }
}

internal data class SectionPick(val track: Track, val index: Int, val rule: SmartRule)

internal fun List<SmartRule>.composeSections(
    pool: List<RuleSong>, counts: Map<String, Int>, excluded: Set<String>,
    latest: Map<String, Long> = emptyMap(), skipped: Map<String, Long> = emptyMap(),
    zone: ZoneId = ZoneId.systemDefault(), today: LocalDate = LocalDate.now(zone),
): List<SectionPick> = buildList {
    val reserved = excluded.toMutableSet()
    for ((index, rule) in this@composeSections.withIndex()) {
        if (!rule.enabled) continue
        val selected = rule.select(pool, counts, reserved, latest, skipped, zone, today)
        selected.forEach { if (reserved.add(it.id)) add(SectionPick(it, index, rule)) }
        if (reserved.size - excluded.size >= pool.size) break
    }
}
