package com.intvds

import android.content.Context
import android.net.Uri
import android.util.Log
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.CRC32
import java.util.zip.ZipInputStream

/**
 * Scrapes box art and game info from libretro's public databases (no account needed):
 *  - libretro-database: the No-Intro list (checksum -> official name) and metadata lists
 *    (publisher, developer, release year, genre, players), keyed by that name.
 *  - libretro-thumbnails: box art (or the title screen when there's no box art), title
 *    screens and gameplay screenshots, by name.
 *  - Internet Archive's "intellivisionmanuals" collection: which item holds each game's
 *    manual. The PDF itself is downloaded the first time the manual is opened.
 * Games are matched by checksum, so the ROM's file name doesn't matter; a game whose checksum
 * isn't listed is tried by its file name. Results are kept in app storage and reused.
 */
class Scraper(private val context: Context) {

    data class Info(
        val name: String,
        val year: String? = null,
        val publisher: String? = null,
        val developer: String? = null,
        val genre: String? = null,
        val players: String? = null,
        /** Internet Archive item with the manual, or "ss:" + a ScreenScraper media URL. */
        val manual: String? = null,
        /** A paragraph about the game (from ScreenScraper). */
        val description: String? = null,
    ) {
        /** "1981 · Mattel Electronics · Shooter · 1 player" */
        fun line(): String = listOfNotNull(
            year, publisher ?: developer, genre,
            players?.let { if (it == "1") "1 player" else "$it players" }
        ).joinToString("  ·  ")
    }

    private val dir = File(context.filesDir, "scraped").apply { mkdirs() }
    private val artDir = File(dir, "art").apply { mkdirs() }
    private val titleDir = File(dir, "titles").apply { mkdirs() }
    private val snapDir = File(dir, "snaps").apply { mkdirs() }
    private val manualDir = File(dir, "manuals").apply { mkdirs() }
    private val metaFile = File(dir, "info.tsv")

    /** Title screen and gameplay screenshot for a game (by display name), where scraped. */
    fun screens(base: String): List<Uri> = listOf(File(titleDir, "$base.png"), File(snapDir, "$base.png"))
        .filter { it.length() > 0 }.map { Uri.fromFile(it) }

    /** The game's manual, if it was downloaded already. */
    fun manualFile(base: String): File? = File(manualDir, "$base.pdf").takeIf { it.length() > 0 }

    /** Downloads a game's manual PDF (Internet Archive item or ScreenScraper URL); null if that fails. */
    fun downloadManual(base: String, item: String): File? = if (item.startsWith("ss:")) {
        val bytes = ScreenScraper.account(context)?.let { ScreenScraper(it).download(item.removePrefix("ss:")) }
        if (bytes == null || !String(bytes, 0, minOf(5, bytes.size), Charsets.US_ASCII).startsWith("%PDF")) null
        else File(manualDir, "$base.pdf").also { f -> File(f.path + ".tmp").apply { writeBytes(bytes); renameTo(f) } }
    } else try {
        val files = org.json.JSONObject(fetchText("https://archive.org/metadata/$item")).getJSONArray("files")
        val pdfs = (0 until files.length()).map { files.getJSONObject(it) }
            .filter { it.optString("name").endsWith(".pdf", ignoreCase = true) }
        // The scan as uploaded, else the text version the Archive made from it.
        val pick = pdfs.firstOrNull { it.optString("source") == "original" } ?: pdfs.firstOrNull()
        pick?.let {
            val bytes = fetch("https://archive.org/download/$item/" + Uri.encode(it.getString("name")))
            bytes?.let { b -> File(manualDir, "$base.pdf").also { f -> File(f.path + ".tmp").apply { writeBytes(b); renameTo(f) } } }
        }
    } catch (e: Exception) { Log.w(TAG, "manual $item", e); null }

    /** Scraped info by ROM file name. */
    fun info(): Map<String, Info> = try {
        metaFile.readLines().mapNotNull { line ->
            val f = line.split('\t')
            if (f.size < 7) null else f[0] to Info(f[1], f[2].nz(), f[3].nz(), f[4].nz(), f[5].nz(), f[6].nz(),
                f.getOrNull(7)?.nz(), f.getOrNull(8)?.nz()?.replace("\\n", "\n"))
        }.toMap()
    } catch (_: Exception) { emptyMap() }

    /** Scraped art by art key (see [Folders.artKey]) of the ROM's display name. */
    fun art(): Map<String, Uri> =
        (artDir.listFiles() ?: emptyArray()).filter { it.length() > 0 }
            .associate { Folders.artKey(it.nameWithoutExtension) to Uri.fromFile(it) }

    /** How a scrape went. [screenScraper] is null when no ScreenScraper account is set up. */
    data class Result(val withArt: Int, val withInfo: Int, val screenScraper: Int?, val ssStopped: String?)

    /**
     * Scrapes every game. [progress] gets (done, total) on the calling thread. Art already
     * scraped is kept; info is refreshed. With a ScreenScraper account, each game is also looked
     * up there for a description and for whatever libretro didn't have.
     */
    fun scrape(games: List<Folders.Entry>, progress: (Int, Int) -> Unit): Result {
        val byCrc = HashMap<Long, String>()
        parseDat(fetchText("$DB/metadat/no-intro/$SYSTEM_URL.dat")) { name, fields ->
            fields["crc"]?.toLongOrNull(16)?.let { byCrc[it] = name }
        }
        val meta = HashMap<String, MutableMap<String, String>>()
        for (kind in listOf("publisher", "developer", "releaseyear", "genre", "maxusers")) {
            val text = try { fetchText("$DB/metadat/$kind/$SYSTEM_URL.dat") } catch (e: Exception) {
                Log.w(TAG, "no $kind list", e); continue
            }
            parseDat(text) { name, fields ->
                val value = fields[if (kind == "maxusers") "users" else kind] ?: return@parseDat
                meta.getOrPut(name.lowercase()) { HashMap() }[kind] = value
            }
        }

        val manuals = try { manualIndex() } catch (e: Exception) { Log.w(TAG, "no manual list", e); emptyMap() }

        val ss = ScreenScraper.account(context)?.let { ScreenScraper(it) }
        var fromSs = 0

        val out = StringBuilder()
        var withArt = 0
        var withInfo = 0
        games.forEachIndexed { i, game ->
            progress(i, games.size)
            val base = Folders.displayName(game)
            val rom = romOf(game)
            val name = rom?.crc?.let { byCrc[it] } ?: base
            val m = meta[name.lowercase()] ?: meta[base.lowercase()]
            val manual = (alternatives(name) + alternatives(base)).firstNotNullOfOrNull { manuals[it] }
            var info = Info(name, m?.get("releaseyear"), m?.get("publisher"), m?.get("developer"),
                m?.get("genre"), m?.get("maxusers"), manual)

            val artFile = File(artDir, "$base.png")
            val titleFile = File(titleDir, "$base.png")
            val snapFile = File(snapDir, "$base.png")
            if (artFile.length() == 0L && !fetchArt(name, artFile) && name != base) fetchArt(base, artFile)
            if (titleFile.length() == 0L) fetchArt(name, titleFile, listOf("Named_Titles"))
            if (snapFile.length() == 0L) fetchArt(name, snapFile, listOf("Named_Snaps"))

            val g = if (ss != null && rom != null) ss.game(rom.crc, rom.size, rom.name) else null
            if (g != null) {
                fromSs++
                info = info.copy(
                    year = info.year ?: g.year, publisher = info.publisher ?: g.publisher,
                    developer = info.developer ?: g.developer, genre = info.genre ?: g.genre,
                    players = info.players ?: g.players?.substringAfterLast('-')?.trim(),
                    manual = info.manual ?: g.media["manuel"]?.let { "ss:$it" },
                    description = g.description,
                )
                for ((file, types) in listOf(artFile to listOf("box-2D", "sstitle"), titleFile to listOf("sstitle"), snapFile to listOf("ss"))) {
                    if (file.length() > 0) continue
                    val url = types.firstNotNullOfOrNull { g.media[it] } ?: continue
                    ss?.download(url)?.let { b -> File(file.path + ".tmp").apply { writeBytes(b); renameTo(file) } }
                }
            }
            if (artFile.length() > 0) withArt++
            if (m != null || g != null) withInfo++
            out.append(listOf(game.name, info.name, info.year, info.publisher, info.developer, info.genre,
                info.players, info.manual, info.description?.replace("\r", "")?.replace("\n", "\\n"))
                .joinToString("\t") { (it ?: "").replace('\t', ' ') }).append('\n')
        }
        metaFile.writeText(out.toString())
        progress(games.size, games.size)
        return Result(withArt, withInfo, ss?.let { fromSs }, ss?.stopped)
    }

    private fun fetchArt(name: String, to: File, kinds: List<String> = listOf("Named_Boxarts", "Named_Titles")): Boolean {
        val file = name.replace(Regex("[&*/:`<>?\\\\|]"), "_") + ".png"
        for (kind in kinds) {
            val url = "$THUMBS/$kind/" + Uri.encode(file)
            try {
                val bytes = fetch(url) ?: continue
                val tmp = File(to.path + ".tmp")
                tmp.writeBytes(bytes)
                return tmp.renameTo(to)
            } catch (e: Exception) { Log.w(TAG, "art $url", e) }
        }
        return false
    }

    /**
     * Manual items in the Internet Archive collection, by matching key (see [key]). Items are
     * titled several ways ("Mattel Intellivision: Astrosmash (1981)(Mattel)", "Astrosmash
     * (Intellivision)", "Zaxxon game manual Intellivision (1983)", "Space Hawk Manual"); the
     * consistent "Mattel Intellivision:" scans are preferred. Hardware, service, overlay and
     * Brazilian-catalogue items are skipped.
     */
    private fun manualIndex(): Map<String, String> {
        val json = org.json.JSONObject(fetchText(
            "https://archive.org/advancedsearch.php?q=collection%3Aintellivisionmanuals" +
                "&fl%5B%5D=identifier&fl%5B%5D=title&fl%5B%5D=mediatype&rows=1000&output=json"))
        val docs = json.getJSONObject("response").getJSONArray("docs")
        val best = HashMap<String, Pair<Int, String>>()
        for (i in 0 until docs.length()) {
            val d = docs.getJSONObject(i)
            if (d.optString("mediatype") != "texts") continue
            val title = d.optString("title")
            if (SKIP.containsMatchIn(title)) continue
            val rank = if (title.startsWith("Mattel Intellivision:")) 0 else 1
            var t = title.removePrefix("Mattel Intellivision:").trim()
            t = t.replace(Regex("(?i)\\s*(-\\s*(mattel\\s+)?intellivision\\s*-\\s*manual|game manual.*|manual$|\\(\\s*intellivision\\s*\\).*)"), "")
            t = t.replace(Regex("(?i)^intellivision\\s+"), "").substringBefore("(").trim()
                .replace(Regex("(?i)\\s+intellivision$"), "")
            val k = key(t)
            if (k.isEmpty()) continue
            val prev = best[k]
            if (prev == null || rank < prev.first) best[k] = rank to d.getString("identifier")
        }
        return best.mapValues { it.value.second }
    }

    /** Matching keys for a game name: each "~" alternative, without region tags. */
    private fun alternatives(name: String): List<String> =
        name.substringBefore(" (").split(" ~ ").map { key(it) }.filter { it.isNotEmpty() }

    private fun key(s: String) = s.lowercase().replace("&", "and").replace(Regex("^the "), "")
        .replace(Regex("[^a-z0-9]"), "")

    private class Rom(val crc: Long, val size: Long, val name: String)

    /** CRC32, size and file name of the ROM (the first ROM inside a .zip), or null if it can't be read. */
    private fun romOf(game: Folders.Entry): Rom? = try {
        context.contentResolver.openInputStream(game.uri)?.use { raw ->
            val crc = CRC32()
            val buf = ByteArray(64 * 1024)
            var size = 0L
            var name = game.name
            val input = if (game.name.endsWith(".zip", ignoreCase = true)) {
                val zip = ZipInputStream(raw)
                while (true) {
                    val e = zip.nextEntry ?: return@use null
                    if (!e.isDirectory && e.name.substringAfterLast('.').lowercase() in Folders.ROM_EXTS) { name = e.name.substringAfterLast('/'); break }
                }
                zip
            } else raw
            while (true) { val n = input.read(buf); if (n < 0) break; crc.update(buf, 0, n); size += n }
            Rom(crc.value, size, name)
        }
    } catch (e: Exception) { Log.w(TAG, "crc ${game.name}", e); null }

    /** clrmamepro DAT: game ( name "X" | comment "X", key "value"..., rom ( ... crc ABCD ... ) ). */
    private fun parseDat(text: String, each: (String, Map<String, String>) -> Unit) {
        for (block in text.split(Regex("\\ngame \\(")).drop(1)) {
            val fields = HashMap<String, String>()
            for (m in FIELD.findAll(block)) fields.putIfAbsent(m.groupValues[1], m.groupValues[2].ifEmpty { m.groupValues[3] })
            val name = fields["comment"] ?: fields["name"] ?: continue
            each(name, fields)
        }
    }

    private fun fetchText(url: String): String = fetch(url)?.toString(Charsets.UTF_8) ?: error("not found: $url")

    private fun fetch(url: String): ByteArray? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 30000
        c.setRequestProperty("User-Agent", "INTVDS")
        return try {
            if (c.responseCode == 200) c.inputStream.use { it.readBytes() } else null
        } finally { c.disconnect() }
    }

    private fun String.nz() = ifEmpty { null }

    companion object {
        private const val TAG = "INTVDS"
        private const val SYSTEM_URL = "Mattel%20-%20Intellivision"
        private const val DB = "https://raw.githubusercontent.com/libretro/libretro-database/master"
        private const val THUMBS = "https://raw.githubusercontent.com/libretro-thumbnails/Mattel_-_Intellivision/master"
        // key "quoted value" or key bare-value (crc inside rom ( ... ) is bare)
        private val SKIP = Regex("(?i)brasil|overlay|service|owner|component|module|bedienung|specification|" +
            "system|keyboard|joystick|flashback|productions|fr/us|fr manuel|intellivision ii|intellivision manual|booklet$|^\\(")
        private val FIELD = Regex("""(\w+) (?:"([^"]*)"|([^\s()"]+))""")
    }
}
