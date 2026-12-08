package org.phuniverse.projnotes.boox

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document

/**
 * The notes folder, reached through the storage access framework (the folder the user
 * picked once, permission persisted).
 *
 * Paths are relative to the notes folder and use "/" ("pmls/boox/may.pdf"). The Boox has
 * only what it needs from the laptop: the shelf list (`_boox/shelf.tsv`) and each source's
 * PDF in its project's `boox/` folder. It writes only where [writable] says: next to the
 * PDFs (a source's data and sheet, never the PDF), `_ink/` (handwriting), `_boox/` (review
 * log, state; not the shelf list) and `inbox/phone/` (fleeting notes for the laptop). Every other file belongs
 * to the laptop, and a second writer would make Syncthing produce conflict copies.
 */
class Tree(ctx: Context, val root: Uri) {
    private val cr = ctx.contentResolver
    private val rootId: String = DocumentsContract.getTreeDocumentId(root)

    data class Entry(val name: String, val path: String, val mime: String, val size: Long, val modified: Long) {
        val isDir get() = mime == Document.MIME_TYPE_DIR
    }

    companion object {
        private val BOOX_DIR = Regex("^[^/_.][^/]*/boox(/.*)?$")

        /** Whether the Boox may write [p] (a normalized path). */
        fun writable(p: String): Boolean = when {
            p == "_boox/shelf.tsv" -> false                 // written by notes-shelf on the laptop
            p == "_boox/laptop.json" -> false               // questions and answers written on the laptop
            p == "_boox" || p.startsWith("_boox/") -> true
            p == "inbox/phone" || p.startsWith("inbox/phone/") -> true
            p == "_ink" || p.startsWith("_ink/") -> true      // handwriting: its own folder, a one-way backup
            // the PDFs and their layouts (notes-ocr) are the laptop's
            BOOX_DIR.matches(p) -> !p.endsWith(".pdf", ignoreCase = true) && !p.endsWith(".layout.json")
            else -> false
        }
        private val COLS = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED,
        )

        fun join(dir: String, name: String) = if (dir.isEmpty()) name else "$dir/$name"
        fun parent(path: String) = path.substringBeforeLast('/', "")
        fun name(path: String) = path.substringAfterLast('/')

        /** Resolve "a/b/../c" and "./x" segments. */
        fun normalize(path: String): String {
            val out = ArrayList<String>()
            for (seg in path.split('/')) when (seg) {
                "", "." -> {}
                ".." -> if (out.isNotEmpty()) out.removeAt(out.size - 1)
                else -> out.add(seg)
            }
            return out.joinToString("/")
        }
    }

    /** The external-storage provider's ids are "volume:relative/path", so a child's id can be built. */
    private fun idOf(path: String): String {
        if (path.isEmpty()) return rootId
        return if (rootId.endsWith(":") || rootId.endsWith("/")) rootId + path else "$rootId/$path"
    }

    fun uri(path: String): Uri = DocumentsContract.buildDocumentUriUsingTree(root, idOf(path))

    private fun stat(path: String): Entry? = try {
        cr.query(uri(path), COLS, null, null, null)?.use { c -> if (c.moveToFirst()) entry(c, parent(path)) else null }
    } catch (e: Exception) {
        null
    }

    private fun entry(c: Cursor, dir: String): Entry {
        val name = c.getString(1) ?: ""
        return Entry(name, join(dir, name), c.getString(2) ?: "", if (c.isNull(3)) 0 else c.getLong(3),
            if (c.isNull(4)) 0 else c.getLong(4))
    }

    fun exists(path: String) = stat(path) != null
    fun isDir(path: String) = stat(path)?.isDir == true
    fun modified(path: String) = stat(path)?.modified ?: 0L
    fun size(path: String) = stat(path)?.size ?: -1L

    /** The children of a folder, folders first, then by name; hidden files left out. */
    fun list(dir: String): List<Entry> {
        val out = ArrayList<Entry>()
        try {
            val u = DocumentsContract.buildChildDocumentsUriUsingTree(root, idOf(dir))
            cr.query(u, COLS, null, null, null)?.use { c -> while (c.moveToNext()) out.add(entry(c, dir)) }
        } catch (e: Exception) {
            return emptyList()
        }
        return out.filter { !it.name.startsWith(".") && !it.name.startsWith("~") }
            .sortedWith(compareBy({ !it.isDir }, { it.name.lowercase() }))
    }

    fun readBytes(path: String): ByteArray? = try {
        cr.openInputStream(uri(path))?.use { it.readBytes() }
    } catch (e: Exception) {
        null
    }

    fun readText(path: String): String? = readBytes(path)?.toString(Charsets.UTF_8)

    fun openFd(path: String): ParcelFileDescriptor? = try {
        cr.openFileDescriptor(uri(path), "r")
    } catch (e: Exception) {
        null
    }

    // ------------------------------------------------------------------ writing
    private fun check(path: String) {
        val p = normalize(path)
        require(writable(p)) { "the Boox writes only next to its PDFs, in _boox and in inbox/phone: $path" }
    }

    /** Make a folder (and its parents) inside a writable area. */
    fun mkdirs(dir: String) {
        if (dir.isEmpty() || isDir(dir)) return
        check(dir)
        val up = parent(dir)
        if (!isDir(up)) {
            if (writable(up)) mkdirs(up)
            else if (!isDir(up)) throw IllegalStateException("missing folder $up")
        }
        DocumentsContract.createDocument(cr, uri(up), Document.MIME_TYPE_DIR, name(dir))
    }

    /**
     * Write a file, replacing it. With [atomic], the bytes go to a hidden name first and
     * are renamed into place, so a watcher on the laptop never sees half a file.
     */
    fun write(path: String, bytes: ByteArray, atomic: Boolean = false) {
        check(path)
        val dir = parent(path)
        mkdirs(dir)
        if (atomic) {
            val tmp = join(dir, ".part-" + name(path))
            if (exists(tmp)) DocumentsContract.deleteDocument(cr, uri(tmp))
            create(dir, name(tmp))
            cr.openOutputStream(uri(tmp), "wt")!!.use { it.write(bytes) }
            if (exists(path)) DocumentsContract.deleteDocument(cr, uri(path))
            DocumentsContract.renameDocument(cr, uri(tmp), name(path))
            return
        }
        if (!exists(path)) create(dir, name(path))
        cr.openOutputStream(uri(path), "wt")!!.use { it.write(bytes) }
    }

    fun writeText(path: String, text: String, atomic: Boolean = false) = write(path, text.toByteArray(), atomic)

    /** Append to a file (created when missing). */
    fun append(path: String, text: String) {
        check(path)
        mkdirs(parent(path))
        if (!exists(path)) create(parent(path), name(path))
        cr.openOutputStream(uri(path), "wa")!!.use { it.write(text.toByteArray()) }
    }

    fun delete(path: String) {
        check(path)
        if (exists(path)) DocumentsContract.deleteDocument(cr, uri(path))
    }

    /** octet-stream keeps the name exactly as given (a text MIME type would add ".txt"). */
    private fun create(dir: String, name: String) {
        DocumentsContract.createDocument(cr, uri(dir), "application/octet-stream", name)
            ?: throw IllegalStateException("could not create $dir/$name")
    }
}
