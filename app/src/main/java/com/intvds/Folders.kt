package com.intvds

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.File
import java.util.zip.ZipInputStream

/**
 * The BIOS and ROM folders the user picked with Android's folder picker (Storage Access Framework).
 * The picks are saved, with persistent read permission, and can be changed later.
 *
 * The core wants real file paths, so the BIOS files are copied into app-private storage and the
 * chosen ROM into the cache just before it loads. Nothing is ever bundled with the app.
 */
class Folders(private val context: Context) {

    enum class Kind(val key: String, val write: Boolean = false) {
        BIOS("bios_tree"), ROMS("roms_tree"), ART("art_tree"), STATES("states_tree", write = true),
        OVERLAYS("overlays_tree")
    }

    data class Entry(val name: String, val uri: Uri)

    private val prefs = context.getSharedPreferences("folders", Context.MODE_PRIVATE)

    fun get(kind: Kind): Uri? {
        val uri = prefs.getString(kind.key, null)?.let(Uri::parse) ?: return null
        // The permission can disappear (folder deleted, app data cleared): treat that as "not set".
        val ok = context.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission && (!kind.write || it.isWritePermission)
        }
        return if (ok) uri else null
    }

    fun set(kind: Kind, tree: Uri) {
        context.contentResolver.takePersistableUriPermission(tree, flags(kind))
        val old = prefs.getString(kind.key, null)?.let(Uri::parse)
        prefs.edit().putString(kind.key, tree.toString()).apply()
        // Let go of the old folder unless the other kind still uses it.
        val others = Kind.entries.filter { it != kind }.map { prefs.getString(it.key, null) }
        if (old != null && old != tree && old.toString() !in others) {
            try {
                context.contentResolver.releasePersistableUriPermission(old, flags(kind))
            } catch (_: SecurityException) {}
        }
    }

    private fun flags(kind: Kind) =
        Intent.FLAG_GRANT_READ_URI_PERMISSION or (if (kind.write) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)

    // ---------- save states: "<game>.state", RetroArch's name for slot 0 ----------
    // In the picked save states folder (e.g. RetroArch's states/FreeIntv), else in app storage.

    private fun stateName(game: String) = "$game.state"
    private val privateStates get() = File(context.filesDir, "states").apply { mkdirs() }

    fun stateExists(game: String): Boolean {
        val tree = get(Kind.STATES) ?: return File(privateStates, stateName(game)).isFile
        return list(tree).any { it.name == stateName(game) }
    }

    fun readState(game: String): ByteArray? = try {
        val tree = get(Kind.STATES)
        if (tree == null) File(privateStates, stateName(game)).takeIf { it.isFile }?.readBytes()
        else list(tree).firstOrNull { it.name == stateName(game) }
            ?.let { e -> context.contentResolver.openInputStream(e.uri)?.use { it.readBytes() } }
    } catch (_: Exception) { null }

    fun writeState(game: String, data: ByteArray): Boolean = try {
        val tree = get(Kind.STATES)
        if (tree == null) {
            val f = File(privateStates, stateName(game))
            val tmp = File(privateStates, stateName(game) + ".tmp")
            tmp.writeBytes(data)
            tmp.renameTo(f)
        } else {
            val uri = list(tree).firstOrNull { it.name == stateName(game) }?.uri
                ?: DocumentsContract.createDocument(
                    context.contentResolver,
                    DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)),
                    "application/octet-stream", stateName(game))
            uri != null && (context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(data); true } ?: false)
        }
    } catch (e: Exception) {
        android.util.Log.e("INTVDS", "save state failed", e); false
    }

    /** A readable name for a picked folder, such as "Emulation/BIOS". */
    fun label(tree: Uri?): String {
        if (tree == null) return "Not chosen"
        val id = DocumentsContract.getTreeDocumentId(tree)
        return id.substringAfter(':').ifEmpty { id }.ifEmpty { tree.toString() }
    }

    /** Files directly in the folder. GUESS: sub-folders are not searched yet. */
    fun list(tree: Uri): List<Entry> = children(tree, DocumentsContract.getTreeDocumentId(tree), dirs = false)

    /** Files (or, with dirs = true, sub-folders) inside one folder of a picked tree. */
    private fun children(tree: Uri, docId: String, dirs: Boolean): List<Entry> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val out = ArrayList<Entry>()
        try {
            context.contentResolver.query(
                children,
                arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE),
                null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    if ((c.getString(2) == Document.MIME_TYPE_DIR) != dirs) continue
                    out += Entry(c.getString(1), DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)))
                }
            }
        } catch (_: Exception) {}
        return out
    }

    private fun findBios(tree: Uri): Map<String, Uri> =
        list(tree).filter { it.name.lowercase() in BIOS_FILES }.associate { it.name.lowercase() to it.uri }

    fun biosReady(): Boolean = get(Kind.BIOS)?.let { findBios(it).size == BIOS_FILES.size } ?: false

    /** Copies exec.bin and grom.bin into app storage and returns that folder, or null if missing. */
    fun prepareBios(): File? {
        val tree = get(Kind.BIOS) ?: return null
        val found = findBios(tree)
        if (found.size != BIOS_FILES.size) return null
        val dir = File(context.filesDir, "bios").apply { mkdirs() }
        for ((name, uri) in found) copy(uri, File(dir, name))
        return dir
    }

    /** Games in the ROM folder: .int/.bin/.rom files, and .zip files (the first ROM inside is used). */
    fun roms(): List<Entry> {
        val tree = get(Kind.ROMS) ?: return emptyList()
        return list(tree).filter { !it.name.startsWith(".") && it.name.substringAfterLast('.', "").lowercase() in ROM_EXTS + "zip" }
            .filter { it.name.lowercase() !in BIOS_FILES }   // in case both picks are the same folder
            .sortedBy { it.name.lowercase() }
    }

    /**
     * Box art, keyed by lower-case game name, so "Astrosmash (USA, Europe).png" matches
     * "Astrosmash (USA, Europe).zip". Anything after "__" is ignored, which covers Cocoon's
     * "Name__cocoon_edit_....jpg" files. The art folder can be a plain folder of images, or a
     * scraper media folder: we look for a covers sub-folder (ES-DE "covers", Cocoon "icon"),
     * also one level down under "intellivision".
     */
    fun art(): Map<String, Uri> {
        val tree = get(Kind.ART) ?: return emptyMap()
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        fun sub(id: String, names: List<String>): String? {
            val dirs = children(tree, id, dirs = true)
            return names.firstNotNullOfOrNull { n -> dirs.firstOrNull { it.name.equals(n, ignoreCase = true) } }
                ?.let { DocumentsContract.getDocumentId(it.uri) }
        }
        val dirId = sub(rootId, COVER_DIRS)
            ?: sub(rootId, listOf("intellivision"))?.let { sub(it, COVER_DIRS) }
            ?: rootId
        val out = HashMap<String, Uri>()
        children(tree, dirId, dirs = false)
            .filter { !it.name.startsWith(".") && it.name.substringAfterLast('.', "").lowercase() in setOf("png", "jpg", "jpeg", "webp") }
            .sortedBy { it.name }
            .forEach { out.putIfAbsent(artKey(it.name.substringBeforeLast('.')), it.uri) }
        return out
    }

    /**
     * Controller overlay images in the overlays folder (or, if it has none, in its subfolders,
     * as when the folder an overlay pack was unzipped into is picked).
     */
    fun overlays(): List<Entry> {
        val tree = get(Kind.OVERLAYS) ?: return emptyList()
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        // Hidden files are skipped: copying from a Mac adds a "._Name.png" twin per image.
        fun images(id: String) = children(tree, id, dirs = false)
            .filter { !it.name.startsWith(".") && it.name.substringAfterLast('.', "").lowercase() in setOf("png", "jpg", "jpeg", "webp") }
        return images(rootId).ifEmpty {
            children(tree, rootId, dirs = true).flatMap { images(DocumentsContract.getDocumentId(it.uri)) }
        }
    }

    /** Copies (or unzips) the chosen game into the cache and returns its path. */
    fun prepareRom(entry: Entry): File? {
        val dir = File(context.cacheDir, "rom").apply { deleteRecursively(); mkdirs() }
        val ext = entry.name.substringAfterLast('.', "").lowercase()
        if (ext != "zip") return File(dir, safe(entry.name)).also { copy(entry.uri, it) }
        context.contentResolver.openInputStream(entry.uri)?.use { raw ->
            ZipInputStream(raw).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val name = e.name.substringAfterLast('/')
                    if (!e.isDirectory && name.substringAfterLast('.', "").lowercase() in ROM_EXTS) {
                        val out = File(dir, safe(name))
                        out.outputStream().use { zip.copyTo(it) }
                        return out
                    }
                }
            }
        }
        return null
    }

    private fun copy(uri: Uri, to: File) {
        context.contentResolver.openInputStream(uri)!!.use { input -> to.outputStream().use { input.copyTo(it) } }
    }

    private fun safe(name: String) = name.replace(Regex("[^A-Za-z0-9._ ()-]"), "_")

    companion object {
        val BIOS_FILES = setOf("exec.bin", "grom.bin")
        val ROM_EXTS = setOf("int", "bin", "rom")

        fun displayName(entry: Entry) = entry.name.substringBeforeLast('.')

        /** Lower-case name used to match a game with its art. */
        fun artKey(name: String) = name.substringBefore("__").trim().lowercase()

        // GUESS: front-cover folder names used by common scrapers, in order of preference.
        private val COVER_DIRS = listOf("covers", "icon", "boxart", "box art", "boxfront")
    }
}
