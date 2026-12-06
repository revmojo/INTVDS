package com.intvds

import android.content.Context
import android.net.Uri
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Optional ScreenScraper (screenscraper.fr) lookups: descriptions, release dates and more
 * art, plus manuals the Internet Archive doesn't have. Used only when the user has entered
 * their ScreenScraper account. ScreenScraper also requires the app's own developer ID; that
 * comes from this build (local.properties, never committed) or from the account screen.
 *
 * Request and field names follow ScreenScraper's API v2 (jeuInfos.php), as used by ES-DE.
 */
class ScreenScraper(private val account: Account) {

    data class Account(val user: String, val password: String, val devId: String, val devPassword: String)

    data class Game(
        val name: String?,
        val description: String?,
        val year: String?,
        val publisher: String?,
        val developer: String?,
        val genre: String?,
        val players: String?,
        /** Media type ("box-2D", "sstitle", "ss", "manuel", ...) -> URL without credentials. */
        val media: Map<String, String>,
    )

    /** Checks the account; returns a short status line for the settings screen. */
    fun check(): String = try {
        val (code, body) = get(api("ssuserInfos.php"))
        if (code != 200 || !body.trimStart().startsWith("{")) "Not accepted: " + reason(code, body)
        else {
            val u = JSONObject(body).getJSONObject("response").getJSONObject("ssuser")
            "Signed in as ${u.optString("id")} · ${u.optString("requeststoday", "0")} of " +
                "${u.optString("maxrequestsperday", "?")} lookups used today"
        }
    } catch (e: Exception) { "Couldn't reach ScreenScraper. Check the Wi-Fi and try again." }

    /**
     * Set when ScreenScraper refuses further lookups (wrong login, daily quota used up, server
     * closed...): a short reason for the user. Lookups stop once it is set.
     */
    var stopped: String? = null
        private set

    /** Looks a game up by checksum, size and file name; null if not found or on error. */
    fun game(crc: Long?, size: Long, romName: String): Game? = if (stopped != null) null else try {
        val url = api("jeuInfos.php") + "&systemeid=$INTELLIVISION&romtype=rom" +
            (if (crc != null) "&crc=" + "%08X".format(crc) else "") +
            "&romtaille=$size&romnom=" + Uri.encode(romName)
        val (code, body) = get(url)
        if (code == 200 && body.trimStart().startsWith("{")) {
            parse(JSONObject(body).getJSONObject("response").getJSONObject("jeu"))
        } else {
            if (code != 404) {
                Log.w(TAG, "ScreenScraper $code: ${body.trim().take(200)}")
                if (code in STOP_CODES || code == 200) stopped = reason(code, body)
            }
            null
        }
    } catch (e: Exception) { Log.w(TAG, "ScreenScraper lookup failed: ${e.javaClass.simpleName}"); null }

    private fun reason(code: Int, body: String) = when {
        body.contains("utilisateur", ignoreCase = true) -> "ScreenScraper didn't accept the username or password"
        body.contains("veloppeur", ignoreCase = true) -> "ScreenScraper didn't accept the developer ID"
        else -> when (code) {
        401, 403 -> "ScreenScraper didn't accept the login"
        429 -> "ScreenScraper is busy (too many lookups at once)"
        430 -> "your ScreenScraper lookups for today are used up"
        423, 503 -> "ScreenScraper's servers are closed for now"
        else -> "ScreenScraper said: " + body.trim().take(80)
        }
    }

    /** Downloads a media URL from [Game.media] (adds the credentials back). */
    fun download(url: String): ByteArray? = try {
        val c = URL(withAuth(url)).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 60000
        try { if (c.responseCode == 200) c.inputStream.use { it.readBytes() } else null } finally { c.disconnect() }
    } catch (e: Exception) { Log.w(TAG, "ScreenScraper media failed: ${e.javaClass.simpleName}"); null }

    private fun parse(j: JSONObject): Game {
        fun regional(arr: JSONArray?, key: String, prefs: List<String>): String? {
            if (arr == null) return null
            val items = (0 until arr.length()).map { arr.getJSONObject(it) }
            return prefs.firstNotNullOfOrNull { p -> items.firstOrNull { it.optString(key) == p }?.optString("text") }
                ?: items.firstOrNull()?.optString("text")
        }
        val genre = j.optJSONArray("genres")?.let { g ->
            (0 until g.length()).firstNotNullOfOrNull { regional(g.getJSONObject(it).optJSONArray("noms"), "langue", listOf("en")) }
        }
        val media = HashMap<String, String>()
        j.optJSONArray("medias")?.let { m ->
            val all = (0 until m.length()).map { m.getJSONObject(it) }
            for (type in all.map { it.optString("type") }.distinct()) {
                val ofType = all.filter { it.optString("type") == type }
                val pick = REGIONS.firstNotNullOfOrNull { r -> ofType.firstOrNull { it.optString("region") == r } } ?: ofType.first()
                pick.optString("url").takeIf { it.isNotEmpty() }?.let { media[type] = withoutAuth(it) }
            }
        }
        return Game(
            name = regional(j.optJSONArray("noms"), "region", REGIONS),
            description = regional(j.optJSONArray("synopsis"), "langue", listOf("en"))?.trim()?.ifEmpty { null },
            year = regional(j.optJSONArray("dates"), "region", REGIONS)?.take(4)?.takeIf { it.all(Char::isDigit) },
            publisher = j.optJSONObject("editeur")?.optString("text")?.ifEmpty { null },
            developer = j.optJSONObject("developpeur")?.optString("text")?.ifEmpty { null },
            genre = genre,
            players = j.optJSONObject("joueurs")?.optString("text")?.ifEmpty { null },
            media = media,
        )
    }

    private fun api(endpoint: String) = withAuth("$BASE/$endpoint?output=json&softname=$SOFT")

    private fun withAuth(url: String): String =
        url + (if ('?' in url) "&" else "?") +
            "devid=" + Uri.encode(account.devId) + "&devpassword=" + Uri.encode(account.devPassword) +
            "&ssid=" + Uri.encode(account.user) + "&sspassword=" + Uri.encode(account.password)

    /** Media URLs come back with the credentials in them; keep them out of what we store. */
    private fun withoutAuth(url: String): String {
        val u = Uri.parse(url)
        val b = u.buildUpon().clearQuery()
        for (k in u.queryParameterNames) if (k !in AUTH_KEYS) u.getQueryParameters(k).forEach { b.appendQueryParameter(k, it) }
        return b.build().toString()
    }

    private fun get(url: String): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        return try {
            val code = c.responseCode
            code to ((if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: "")
        } finally { c.disconnect() }
    }

    companion object {
        private const val TAG = "INTVDS"
        private const val BASE = "https://api.screenscraper.fr/api2"
        private const val SOFT = "INTVDS"
        private const val INTELLIVISION = 115
        private val REGIONS = listOf("wor", "us", "eu", "ss", "uk", "jp")
        private val STOP_CODES = setOf(400, 401, 403, 423, 426, 429, 430, 431, 503)
        private val AUTH_KEYS = setOf("devid", "devpassword", "ssid", "sspassword")

        private fun prefs(context: Context) = context.getSharedPreferences("screenscraper", Context.MODE_PRIVATE)

        /** The saved account, or null if the user hasn't set one up (or no developer ID is available). */
        fun account(context: Context): Account? {
            val p = prefs(context)
            val user = p.getString("user", "").orEmpty()
            val pass = p.getString("password", "").orEmpty()
            val devId = p.getString("devid", "").orEmpty().ifEmpty { BuildConfig.SS_DEVID }
            val devPass = p.getString("devpassword", "").orEmpty().ifEmpty { BuildConfig.SS_DEVPASSWORD }
            return if (user.isEmpty() || pass.isEmpty() || devId.isEmpty() || devPass.isEmpty()) null
            else Account(user, pass, devId, devPass)
        }

        fun saved(context: Context, key: String): String = prefs(context).getString(key, "").orEmpty()

        fun save(context: Context, user: String, password: String, devId: String, devPassword: String) {
            prefs(context).edit().putString("user", user.trim()).putString("password", password)
                .putString("devid", devId.trim()).putString("devpassword", devPassword).apply()
        }

        val buildHasDevId get() = BuildConfig.SS_DEVID.isNotEmpty()
    }
}
