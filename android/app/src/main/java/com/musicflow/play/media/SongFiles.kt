package com.musicflow.play.media

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import java.io.File
import java.io.OutputStream

/**
 * Writing a song (or a small file next to it) into an exact folder, on the phone's own storage or on an SD card.
 * Three ways, the first that works: the file written directly (access to all files, or old Android), Android's
 * media store on the right storage, or a folder the person chose in Android's folder picker (kept permission).
 * Never somewhere else: when none works, nothing is written and the caller keeps the original.
 */
object SongFiles {
    /** A folder: the storage it is on ([root] like /storage/emulated/0 or /storage/1A2B-3C4D), its media store name, and its path inside. */
    data class Place(val root: String, val volume: String, val folder: String) {
        val dir: File get() = if (folder.isEmpty()) File(root) else File(root, folder)
        val onCard: Boolean get() = volume != MediaStore.VOLUME_EXTERNAL_PRIMARY
    }

    @Suppress("DEPRECATION")
    fun primaryRoot(): String = Environment.getExternalStorageDirectory().absolutePath

    /** The place of a folder given by its full path (/storage/emulated/0/Music/Rap, /storage/1A2B-3C4D/Music…). */
    fun placeOf(dirPath: String): Place {
        val primary = primaryRoot()
        val p = dirPath.trimEnd('/')
        if (p == primary || p.startsWith("$primary/")) return Place(primary, MediaStore.VOLUME_EXTERNAL_PRIMARY, p.removePrefix(primary).trim('/'))
        val m = Regex("^/storage/([^/]+)(/.*)?$").find(p)
        if (m != null && m.groupValues[1] != "emulated" && m.groupValues[1] != "self") {
            val id = m.groupValues[1]
            return Place("/storage/$id", id.lowercase(), m.groupValues[2].trim('/'))
        }
        return Place(primary, MediaStore.VOLUME_EXTERNAL_PRIMARY, p.removePrefix(primary).trim('/'))
    }

    /** A place from a storage root ("" = the phone) and a folder inside it. */
    fun place(root: String, folder: String): Place = placeOf((root.ifEmpty { primaryRoot() }).trimEnd('/') + "/" + folder.trim('/'))

    /** The folder chosen in Android's folder picker ("primary:Music/Rap", "1A2B-3C4D:Music"), as a place. */
    fun placeOfTree(tree: Uri): Place? = try {
        val id = DocumentsContract.getTreeDocumentId(tree)
        val vol = id.substringBefore(':')
        val path = id.substringAfter(':', "").trim('/')
        if (vol.isEmpty()) null
        else if (vol == "primary") Place(primaryRoot(), MediaStore.VOLUME_EXTERNAL_PRIMARY, path)
        else if (vol == "home") Place(primaryRoot(), MediaStore.VOLUME_EXTERNAL_PRIMARY, ("Documents/$path").trim('/'))
        else Place("/storage/$vol", vol.lowercase(), path)
    } catch (e: Exception) { null }

    /** The folder's name for the screens: only the folder, never "phone" or "SD card" (it depends on the device). */
    fun label(p: Place): String = p.folder.ifEmpty { "/" }

    /** Free bytes where [path] is (-1 when unknown). */
    fun freeBytes(path: String): Long = try {
        var f: File? = File(path)
        while (f != null && !f.exists()) f = f.parentFile
        android.os.StatFs((f ?: File(path)).absolutePath).availableBytes
    } catch (e: Throwable) { -1L }

    /** Space always left free on the device: the app stops before filling it. */
    const val KEEP_FREE = 500L * 1024 * 1024

    /** There is room for [bytes] more at [path], keeping [KEEP_FREE] free (true when unknown). */
    fun roomFor(path: String, bytes: Long): Boolean { val free = freeBytes(path); return free < 0 || free - bytes > KEEP_FREE }

    /** The app may write any file directly (old Android, or "access to all files" given). */
    fun direct(): Boolean {
        if (Build.VERSION.SDK_INT < 29) return true
        if (Build.VERSION.SDK_INT < 30) return false
        return try { Environment.isExternalStorageManager() } catch (e: Throwable) { false }
    }

    /**
     * Writes [name] into [to]. [tree]: a folder chosen in the picker (used when it holds [to]).
     * Returns the song's address in the library (content://media/external/audio/media/ID), its path when Android
     * did not index it yet, or null when the file could not be written there.
     * [unique]: a file of that name already there is kept, the new one gets "Name (2)".
     */
    fun write(ctx: Context, to: Place, name: String, mime: String, tree: Uri? = null, unique: Boolean = true, copy: (OutputStream) -> Unit): String? {
        val audio = mime.startsWith("audio/")
        // Songs: the media store first (as before, instant); small text files: directly first (written over).
        if (audio) store(ctx, to, name, mime, copy)?.let { return it }
        // 1. Directly.
        if (direct()) try {
            val dir = to.dir.apply { mkdirs() }
            if (dir.isDirectory) {
                val f = if (unique) free(dir, name) else File(dir, name)
                f.outputStream().use(copy)
                if (f.length() > 0) return if (audio) scan(ctx, f.absolutePath, mime) ?: f.absolutePath else f.absolutePath
                f.delete()
            }
        } catch (e: Exception) { }
        if (!audio) store(ctx, to, name, mime, copy)?.let { return it }
        // 3. Through the folder chosen in the picker.
        return if (tree != null) viaTree(ctx, tree, to, name, mime, audio, copy) else null
    }

    /** Android's media store, on the right storage (the phone or the SD card). */
    private fun store(ctx: Context, to: Place, name: String, mime: String, copy: (OutputStream) -> Unit): String? {
        val audio = mime.startsWith("audio/")
        if (Build.VERSION.SDK_INT >= 29) try {
            val top = to.folder.substringBefore('/')
            val collection = when {
                audio && top.equals("Download", true) -> MediaStore.Downloads.getContentUri(to.volume)
                audio -> MediaStore.Audio.Media.getContentUri(to.volume)
                else -> MediaStore.Files.getContentUri(to.volume)
            }
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, if (to.folder.isEmpty()) "" else to.folder + "/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(collection, cv)
            if (uri != null) {
                var ok = false
                try {
                    ctx.contentResolver.openOutputStream(uri)!!.use(copy)
                    ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                    // Android put it where asked (it may move a file it does not like to another folder): checked.
                    val rel = ctx.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0).orEmpty() else null
                    }
                    ok = rel == null || rel.trim('/').equals(to.folder, ignoreCase = true)
                } finally {
                    if (!ok) try { ctx.contentResolver.delete(uri, null, null) } catch (e: Exception) { }
                }
                if (ok) return if (audio) libraryUri(uri) else uri.toString()
            }
        } catch (e: Exception) { }
        return null
    }

    /** Through the folder chosen in the picker (its permission kept). */
    private fun viaTree(ctx: Context, tree: Uri, to: Place, name: String, mime: String, audio: Boolean, copy: (OutputStream) -> Unit): String? {
        try {
            val base = placeOfTree(tree) ?: return null
            if (base.volume != to.volume) return null
            val inside = when {
                to.folder.equals(base.folder, true) -> ""
                base.folder.isEmpty() -> to.folder
                to.folder.startsWith(base.folder + "/", true) -> to.folder.substring(base.folder.length + 1)
                else -> return null
            }
            var dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            for (part in inside.split('/').filter { it.isNotEmpty() }) dir = child(ctx, tree, dir, part) ?: return null
            val doc = DocumentsContract.createDocument(ctx.contentResolver, dir, mime, name) ?: return null
            ctx.contentResolver.openOutputStream(doc, "w")!!.use(copy)
            val docId = DocumentsContract.getDocumentId(doc)
            val path = File(to.root, docId.substringAfter(':', "")).absolutePath
            if (vol(docId) == "home") return path
            return if (audio) scan(ctx, path, mime) ?: path else path
        } catch (e: Exception) { }
        return null
    }

    /** Writes a file of the phone (a converted or downloaded song). */
    fun writeFile(ctx: Context, from: File, to: Place, name: String, mime: String, tree: Uri? = null): String? =
        write(ctx, to, name, mime, tree) { o -> from.inputStream().use { it.copyTo(o) } }

    private fun vol(docId: String) = docId.substringBefore(':')

    /** A subfolder in the picked folder, made when missing. */
    private fun child(ctx: Context, tree: Uri, parent: Uri, name: String): Uri? {
        val parentId = DocumentsContract.getDocumentId(parent)
        val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        ctx.contentResolver.query(kids, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use { c ->
            while (c.moveToNext()) if (c.getString(1).equals(name, true) && c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR)
                return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
        }
        return DocumentsContract.createDocument(ctx.contentResolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, name)
    }

    /** "Song.mp3", or "Song (2).mp3" when that name is taken. */
    fun free(dir: File, name: String): File {
        var f = File(dir, name)
        var n = 2
        val base = name.substringBeforeLast('.')
        val ext = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        while (f.exists()) f = File(dir, "$base ($n)$ext").also { n++ }
        return f
    }

    /** The library's form of a media address (the same song on the phone or the SD card). */
    fun libraryUri(u: Uri): String? = try { ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, ContentUris.parseId(u)).toString() } catch (e: Exception) { null }

    /** Android indexes the file now; its address in the library (null after 20 s without an answer). */
    fun scan(ctx: Context, path: String, mime: String?): String? {
        val latch = java.util.concurrent.CountDownLatch(1)
        var found: Uri? = null
        android.media.MediaScannerConnection.scanFile(ctx, arrayOf(path), if (mime != null) arrayOf(mime) else null) { _, u -> found = u; latch.countDown() }
        latch.await(20, java.util.concurrent.TimeUnit.SECONDS)
        return found?.let { libraryUri(it) }
    }

    /**
     * Android still lists this song but its file is gone (deleted by another way). Never true when its storage is not
     * there (an SD card taken out) or when the app just may not see the file.
     */
    fun missing(ctx: Context, uri: String, path: String): Boolean {
        if (!path.startsWith("/") || File(path).exists()) return false
        val root = File(placeOf(File(path).parent.orEmpty()).root)
        val state = try { Environment.getExternalStorageState(root) } catch (e: Exception) { return false }
        if (!root.isDirectory || state != Environment.MEDIA_MOUNTED) return false
        return try { ctx.contentResolver.openFileDescriptor(Uri.parse(uri), "r")?.close(); false } catch (e: java.io.FileNotFoundException) { true } catch (e: Exception) { false }
    }

    /**
     * The file and its entry in Android's music list, both deleted, and checked: an entry left behind showed the
     * song again in every music app, where it could not be played. False: Android must ask the person.
     */
    fun deleteForGood(ctx: Context, uri: String, path: String): Boolean {
        val asked = try { ctx.contentResolver.delete(Uri.parse(uri), null, null) > 0 } catch (e: Throwable) { false }
        if (!path.startsWith("/")) return asked
        val f = File(path)
        if (f.exists() && direct()) try { f.delete() } catch (e: Exception) { }
        if (f.exists()) return false
        // Read again: Android sees that nothing is there and drops what it still had.
        if (!asked) scan(ctx, path, null)
        return true
    }

    /**
     * New content for a song, in the same file: it keeps its address, so its playlists, heart and plays stay (a file
     * deleted then written again is another song for Android). [from] is kept aside until everything is written, and
     * written again at the next start if the app was stopped in the middle (that left songs cut, shown 0:00).
     * Throws SecurityException when Android must ask the person first.
     */
    fun overwrite(ctx: Context, uri: String, path: String, from: File): Boolean {
        val want = from.length()
        if (want <= 0) return false
        val id = uri.substringAfterLast('/')
        val keep = if (id.isNotEmpty() && id.all { it.isDigit() }) File(saving(ctx), id) else null
        if (keep != null) {
            val part = File(keep.path + ".part")
            from.copyTo(part, overwrite = true)
            if (!part.renameTo(keep)) { part.delete(); return false }
        }
        var refused: SecurityException? = null
        val direct = File(path)
        var ok = false
        if (path.startsWith("/") && direct.canWrite()) ok = try {
            java.io.FileOutputStream(direct).use { o -> from.inputStream().use { it.copyTo(o) } }
            direct.length() == want
        } catch (e: java.io.IOException) { false }
        if (!ok) ok = try {
            ctx.contentResolver.openOutputStream(Uri.parse(uri), "wt")!!.use { o -> from.inputStream().use { it.copyTo(o) } }
            ctx.contentResolver.openFileDescriptor(Uri.parse(uri), "r")?.use { it.statSize } == want
        } catch (e: SecurityException) { refused = e; false } catch (e: java.io.IOException) { false }
        if (ok || refused != null) keep?.delete()
        refused?.let { throw it }
        return ok
    }

    private fun saving(ctx: Context) = File(ctx.noBackupFilesDir, "saving").apply { mkdirs() }

    /** At start: the songs whose writing was cut are written again, whole. */
    fun finishWriting(ctx: Context) {
        for (f in saving(ctx).listFiles().orEmpty()) try {
            if (!f.name.endsWith(".part")) {
                val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, f.name.toLong())
                ctx.contentResolver.openOutputStream(uri, "wt")?.use { o -> f.inputStream().use { it.copyTo(o) } }
            }
            f.delete()
        } catch (e: java.io.IOException) { if (e is java.io.FileNotFoundException) f.delete() } catch (e: Exception) { f.delete() }
    }

    /** The library address of a file of the phone, when Android knows it. */
    fun uriOfPath(ctx: Context, path: String): String? = try {
        val base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        @Suppress("DEPRECATION")
        ctx.contentResolver.query(base, arrayOf(MediaStore.Audio.Media._ID), "${MediaStore.Audio.Media.DATA} = ?", arrayOf(path), null)?.use { c ->
            if (c.moveToFirst()) ContentUris.withAppendedId(base, c.getLong(0)).toString() else null
        }
    } catch (e: Exception) { null }

    /** The kept permissions of folders chosen in the picker: the one holding [dirPath], if any. */
    fun treeFor(ctx: Context, dirPath: String): Uri? = try {
        val want = placeOf(dirPath)
        ctx.contentResolver.persistedUriPermissions.filter { it.isWritePermission }.map { it.uri }.firstOrNull { t ->
            val p = placeOfTree(t) ?: return@firstOrNull false
            p.volume == want.volume && (p.folder.isEmpty() || want.folder.equals(p.folder, true) || want.folder.startsWith(p.folder + "/", true))
        }
    } catch (e: Exception) { null }
}
