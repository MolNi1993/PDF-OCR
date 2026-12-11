package app.pdfocr.io

import android.content.Context
import android.content.Intent
import android.net.Uri
import app.pdfocr.L10n
import app.pdfocr.R
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import app.pdfocr.DebugLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Eine ausgewählte Eingabedatei. treeUri/parentDocId sind gesetzt, wenn sie über eine Ordnerauswahl kam. */
data class InputItem(
    val uri: String,
    val name: String,
    val size: Long,
    val folderLabel: String,
    val treeUri: String? = null,
    val parentDocId: String? = null
) {
    fun toJson() = JSONObject().apply {
        put("uri", uri); put("name", name); put("size", size); put("folder", folderLabel)
        treeUri?.let { put("tree", it) }; parentDocId?.let { put("parent", it) }
    }

    companion object {
        fun fromJson(o: JSONObject) = InputItem(
            o.getString("uri"), o.getString("name"), o.optLong("size", -1), o.optString("folder", ""),
            o.optString("tree").ifEmpty { null }, o.optString("parent").ifEmpty { null }
        )
    }
}

object Inputs {
    const val EXT_AUTH = "com.android.externalstorage.documents"
    const val DL_AUTH = "com.android.providers.downloads.documents"

    private fun file(ctx: Context) = File(ctx.filesDir, "inputs.json")

    fun load(ctx: Context): List<InputItem> = try {
        val arr = JSONArray(file(ctx).readText())
        (0 until arr.length()).map { InputItem.fromJson(arr.getJSONObject(it)) }
    } catch (e: Throwable) {
        emptyList()
    }

    fun save(ctx: Context, items: List<InputItem>) {
        try {
            val arr = JSONArray(); items.forEach { arr.put(it.toJson()) }
            file(ctx).writeText(arr.toString())
        } catch (e: Throwable) {
            DebugLog.e("Eingabeliste speichern", e)
        }
    }

    /** Einzelne Datei (Dateiauswahl, Teilen, Öffnen mit). */
    fun fromDocument(ctx: Context, uri: Uri, persist: Boolean): InputItem? {
        if (persist) {
            try {
                ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Throwable) {
                DebugLog.i("Keine dauerhafte Leseberechtigung für $uri (${e.javaClass.simpleName})")
            }
        }
        var name: String? = null
        var size = -1L
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    name = c.getString(0)
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
        } catch (e: Throwable) {
            DebugLog.e("Dateiinfo nicht lesbar: $uri", e)
        }
        val n = name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "document.pdf"
        return InputItem(uri.toString(), n, size, folderLabelOf(uri))
    }

    /** Alle PDF-Dateien eines Ordners (optional mit Unterordnern). */
    fun fromTree(ctx: Context, tree: Uri, recursive: Boolean): List<InputItem> {
        try {
            ctx.contentResolver.takePersistableUriPermission(
                tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: Throwable) {
            DebugLog.i("Keine dauerhafte Ordnerberechtigung: ${e.message}")
        }
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val out = ArrayList<InputItem>()
        val queue = ArrayDeque<Pair<String, String>>()   // docId, label
        queue.add(rootId to labelForDocId(tree.authority, rootId))
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE
        )
        var guard = 0
        while (queue.isNotEmpty() && guard++ < 5000) {
            val (docId, label) = queue.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            val found = ArrayList<InputItem>()
            try {
                ctx.contentResolver.query(children, cols, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0)
                        val name = c.getString(1) ?: continue
                        val mime = c.getString(2) ?: ""
                        val size = if (c.isNull(3)) -1L else c.getLong(3)
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (recursive) queue.add(id to "$label/$name")
                        } else if (mime == "application/pdf" || name.lowercase().endsWith(".pdf")) {
                            val u = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                            found.add(InputItem(u.toString(), name, size, label, tree.toString(), docId))
                        }
                    }
                }
            } catch (e: Throwable) {
                DebugLog.e("Ordner nicht lesbar: $docId", e)
            }
            out.addAll(found.sortedWith(compareBy(NaturalOrder) { it.name }))
        }
        return out
    }

    fun folderLabelOf(uri: Uri): String {
        return try {
            if (DocumentsContract.isDocumentUri(null, uri) || uri.authority == EXT_AUTH) {
                val id = DocumentsContract.getDocumentId(uri)
                when (uri.authority) {
                    EXT_AUTH -> labelForDocId(EXT_AUTH, parentDocId(id))
                    DL_AUTH -> if (id.startsWith("raw:")) id.removePrefix("raw:").substringBeforeLast('/')
                        .replace("/storage/emulated/0", L10n.str(R.string.storage_internal)) else L10n.str(R.string.storage_downloads)
                    else -> uri.authority ?: ""
                }
            } else uri.authority ?: ""
        } catch (e: Throwable) {
            uri.authority ?: ""
        }
    }

    fun parentDocId(docId: String): String {
        val vol = docId.substringBefore(':')
        val path = docId.substringAfter(':', "")
        return if (path.contains('/')) "$vol:${path.substringBeforeLast('/')}" else "$vol:"
    }

    fun labelForDocId(authority: String?, docId: String): String {
        if (authority != EXT_AUTH) return docId
        val vol = docId.substringBefore(':')
        val path = docId.substringAfter(':', "")
        val root = if (vol == "primary") L10n.str(R.string.storage_internal) else L10n.str(R.string.storage_sd, vol)
        return if (path.isEmpty()) root else "$root/$path"
    }

    /** Natürliche Sortierung (Datei2 vor Datei10). */
    object NaturalOrder : Comparator<String> {
        private val re = Regex("(\\d+)|(\\D+)")
        override fun compare(a: String, b: String): Int {
            val ta = re.findAll(a.lowercase()).map { it.value }.toList()
            val tb = re.findAll(b.lowercase()).map { it.value }.toList()
            for (i in 0 until minOf(ta.size, tb.size)) {
                val x = ta[i]; val y = tb[i]
                val c = if (x[0].isDigit() && y[0].isDigit()) {
                    val bx = x.trimStart('0'); val by = y.trimStart('0')
                    if (bx.length != by.length) bx.length - by.length else bx.compareTo(by)
                } else x.compareTo(y)
                if (c != 0) return c
            }
            return ta.size - tb.size
        }
    }
}
