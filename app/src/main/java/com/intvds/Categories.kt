package com.intvds

/**
 * The library's category filter. Each game's category comes from a built-in list of Intellivision
 * titles; games not on it (homebrew, hacks) fall back to the genre scraping found, or "Other".
 */
enum class Category(val label: String) {
    SPORTS("Sports"),
    ACTION("Action & Arcade"),
    STRATEGY("Strategy, Simulation & RPGs"),
    RACING("Racing"),
    BOARD("Board & Card Games"),
    CASINO("Gambling & Casino"),
    EDUCATIONAL("Educational"),
    OTHER("Other");

    companion object {
        /** The category of a game, from its display name and (optionally) its scraped genre. */
        fun of(name: String, genre: String?): Category {
            for (alt in titles(name)) {
                TABLE[alt]?.let { return it }
                TABLE.entries.firstOrNull { alt.startsWith(it.key) && it.key.length >= 6 }?.let { return it.value }
            }
            return fromGenre(genre) ?: OTHER
        }

        /** "NFL Football ~ Football (World)" -> ["nflfootball", "football"]. */
        private fun titles(name: String): List<String> =
            name.substringBefore(" (").split("~").map(::norm).filter { it.isNotEmpty() }

        private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

        private fun fromGenre(genre: String?): Category? {
            val g = genre?.lowercase() ?: return null
            return when {
                "sport" in g -> SPORTS
                "racing" in g || "driving" in g -> RACING
                "educat" in g -> EDUCATIONAL
                "gambl" in g || "casino" in g -> CASINO
                "board" in g || "card" in g || "chess" in g -> BOARD
                "strateg" in g || "simulat" in g || "role" in g || "rpg" in g || "adventure" in g -> STRATEGY
                "action" in g || "shoot" in g || "platform" in g || "pinball" in g || "maze" in g ||
                    "arcade" in g || "puzzle" in g -> ACTION
                else -> null
            }
        }

        private val TABLE: Map<String, Category> = buildMap {
            fun put(c: Category, vararg names: String) = names.forEach { put(norm(it), c) }
            put(SPORTS,
                "Major League Baseball", "Big League Baseball", "Baseball", "World Series Major League Baseball",
                "World Championship Baseball", "NFL Football", "Football", "Super Pro Football", "World Cup Football",
                "World Cup Soccer", "NASL Soccer", "Soccer", "NBA Basketball", "Basketball",
                "Slam Dunk - Super Pro Basketball", "NHL Hockey", "Hockey", "Slap Shot - Super Pro Hockey", "Boxing",
                "Body Slam! - Super Pro Wrestling", "Championship Tennis", "Tennis", "PGA Golf", "Golf",
                "Chip Shot - Super Pro Golf", "PBA Bowling", "Bowling", "US Ski Team Skiing", "Skiing",
                "Mountain Madness - Super Pro Skiing", "Spiker - Super Pro Volleyball", "Super Pro Decathlon",
                "Deep Pockets - Super Pro Pool & Billiards", "Super Pro Pool & Billiards",
            )
            put(RACING,
                "Auto Racing", "Motocross", "Stadium Mud Buggies", "Bump 'n' Jump", "Pole Position", "Racing Cars",
                "Turbo", "Truckin'",
            )
            put(BOARD,
                "USCF Chess", "Chess", "ABPA Backgammon", "Backgammon", "Checkers", "Draughts", "Reversi",
                "Royal Dealer", "Triple Challenge", "Crosswords", "Word Hunt", "Scrabble",
            )
            put(CASINO,
                "Las Vegas Poker & Blackjack", "Las Vegas Roulette", "Horse Racing", "Las Vegas Blackjack",
            )
            put(EDUCATIONAL,
                "Electric Company, The - Math Fun", "Electric Company, The - Word Fun", "Math Fun", "Word Fun",
                "Jetsons' Ways with Words, The", "Jetsons' Ways with Words", "Factor Fun", "Learning Fun",
                "Math Master", "Memory Fun", "Word Wizard", "Word Rockets", "Mr. BASIC Meets Bits 'N Bytes",
                "Melody Blaster", "Peanut Butter and Jelly", "Number Jumble", "Spelling Challenge",
                "Electric Company", "ECS Computer Adapter",
            )
            put(STRATEGY,
                "Advanced Dungeons & Dragons", "AD&D Cloudy Mountain", "Cloudy Mountain", "Treasure of Tarmin",
                "Tower of Doom", "Utopia", "Sea Battle", "Space Battle", "B-17 Bomber", "Sub Hunt",
                "Swords & Serpents", "Mind Strike", "Minotaur",
            )
            put(ACTION,
                "Astrosmash", "Star Strike", "BurgerTime", "Lock 'N' Chase", "TRON Deadly Discs", "TRON Maze-A-Tron",
                "TRON Solar Sailer", "Armor Battle", "Atlantis", "BattleTanks", "Beamrider", "Beauty & the Beast",
                "Biplanes", "Blockade Runner", "Bomb Squad", "Buzz Bombers", "Carnival", "Centipede", "Commando",
                "Congo Bongo", "Defender", "Demon Attack", "Dig Dug", "Diner", "Donkey Kong", "Donkey Kong Junior",
                "Dracula", "Dragonfire", "Dreadnaught Factor, The", "Dreadnaught Factor", "Fathom", "Frog Bog",
                "Frogger", "Happy Trails", "Hover Force", "Ice Trek", "Kool-Aid Man", "Lady Bug", "Loco-Motion",
                "Masters of the Universe", "Microsurgeon", "Mission X", "Mouse Trap", "Night Stalker", "Nova Blast",
                "Pac-Man", "Pinball", "Pitfall!", "Popeye", "Q-bert", "River Raid", "SNAFU", "Safecracker",
                "Scooby Doo's Maze Chase", "Sewer Sam", "Shark! Shark!", "Sharp Shot", "Space Armada",
                "Space Hawk", "Space Spartans", "Stampede", "Star Wars - The Empire Strikes Back", "Super Cobra",
                "Thin Ice", "Triple Action", "Tropical Trouble", "Tutankham", "White Water!", "Worm Whomper",
                "Zaxxon", "Choplifter!", "Hard Hat", "Land Battle", "Vanguard", "Venture", "Thunder Castle", "Vectron",
            )
            put(OTHER,
                "Demonstration Cartridge", "International Demonstration Cartridge", "IMI Test Cartridge",
                "MTE201 Intellivision Test Cartridge", "Intellivision Test Cartridge",
            )
        }
    }
}
