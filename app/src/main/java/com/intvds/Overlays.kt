package com.intvds

/**
 * Finds a game's controller overlays (the card that sat over the Intellivision keypad) in the
 * overlays folder, by name. Overlay files are named after the game, e.g. "Astrosmash.png",
 * "Bump _N_ Jump.png", "AD&D - Cloudy Mountain.png"; a game with more than one card has a
 * bracketed part, e.g. "Melody Blaster [Left].png" and "... [Right].png".
 *
 * Names are compared loosely (case, punctuation, "&"/"and", a leading or trailing "The" and
 * "Junior"/"Jr" don't matter), against the ROM's file name and its scraped No-Intro name and
 * each "~" alternative. A ROM whose title has a subtitle the overlay lacks (e.g. "Masters of
 * the Universe - The Power of He-Man") matches the longest overlay name it starts with.
 */
object Overlays {

    class Overlay(val name: String, val entry: Folders.Entry)

    fun forGame(all: List<Folders.Entry>, vararg names: String?): List<Overlay> {
        val groups = all.groupBy { key(it.name.substringBeforeLast('.').replace(Regex("\\s*\\[[^]]*]$"), "")) }
        val wanted = names.filterNotNull().flatMap { n ->
            n.substringBefore(" (").split(" ~ ").map(::key)
        }.map { if (it == "adandd") "adanddcloudymountain" else it }   // the first AD&D cartridge.filter { it.isNotEmpty() }
        val k = wanted.firstOrNull { it in groups }
            ?: wanted.flatMap { w -> groups.keys.filter { it.length >= 5 && w.startsWith(it) } }.maxByOrNull { it.length }
            ?: return emptyList()
        return groups.getValue(k).sortedBy { it.name }.map { Overlay(it.name.substringBeforeLast('.'), it) }
    }

    /** Which of a game's cards fits [player] (0 = left controller, 1 = right), if they're marked. */
    fun forPlayer(list: List<Overlay>, player: Int): Int {
        val side = if (player == 0) "left" else "right"
        return list.indexOfFirst { o -> Regex("\\[([^]]*)]$").find(o.name)?.groupValues?.get(1)?.lowercase()?.contains(side) == true }
    }

    fun key(s: String): String = s.lowercase()
        .replace("advanced dungeons & dragons", "ad&d").replace("advanced dungeons and dragons", "ad&d")
        .replace(", the", "").replace(Regex("^the "), "").replace(Regex("\\bjunior\\b"), "jr")
        .replace("&", "and").replace(Regex("[^a-z0-9]"), "")
}
