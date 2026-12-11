package app.pdfocr.io

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import app.pdfocr.L10n
import app.pdfocr.R
import android.provider.DocumentsContract
import android.provider.MediaStore
import app.pdfocr.DebugLog
import app.pdfocr.Prefs
import java.io.File

/** Wohin eine Ausgabedatei geschrieben wird. */
sealed class OutTarget {
    abstract val label: String

    /** SAF-Ordner mit Schreibrecht (Ordnerfreigabe oder Ordnerauswahl). */
    data class Tree(val treeUri: String, val parentDocId: String, override val label: String) : OutTarget()

    /** Download/… bzw. Documents/… über MediaStore (ohne Zusatzberechtigung). */
    data class Media(val relativePath: String, override val label: String) : OutTarget()
}

class Resolution(val target: OutTarget?, val needsGrantDocId: String?, val fallback: OutTarget)

class WrittenFile(val uri: Uri, val label: String)

object Outputs {
    /** Ausweichziel: Download-Ordner (Beschriftung in der Oberflächensprache). */
    fun downloadTarget() = OutTarget.Media("Download/", L10n.str(R.string.storage_internal) + "/Download")

    fun outputName(ctx: Context, inputName: String): String {
        val base = if (inputName.lowercase().endsWith(".pdf")) inputName.dropLast(4) else inputName
        return base + Prefs.suffix(ctx) + ".pdf"
    }

    fun defaultTreeLabel(ctx: Context): String? {
        val t = Prefs.outputTree(ctx) ?: return null
        return try {
            Inputs.labelForDocId(t.authority, DocumentsContract.getTreeDocumentId(t))
        } catch (e: Throwable) {
            t.toString()
        }
    }

    private fun hasWrite(ctx: Context, tree: Uri): Boolean =
        ctx.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isWritePermission }

    /** Bestimmt das Ziel für eine Eingabedatei (Standard-Ausgabeordner, sonst Ordner der Eingabedatei). */
    fun resolve(ctx: Context, item: InputItem, overrides: Map<String, OutTarget> = emptyMap()): Resolution {
        // 1. fest eingestellter Ausgabeordner
        Prefs.outputTree(ctx)?.let { t ->
            if (hasWrite(ctx, t)) {
                val id = DocumentsContract.getTreeDocumentId(t)
                return Resolution(OutTarget.Tree(t.toString(), id, Inputs.labelForDocId(t.authority, id)), null, downloadTarget())
            } else DebugLog.i("Standard-Ausgabeordner ohne Schreibrecht – verwende Eingabeordner")
        }
        // 2. Datei kam über Ordnerauswahl → derselbe Ordner
        if (item.treeUri != null && item.parentDocId != null) {
            val t = Uri.parse(item.treeUri)
            return Resolution(OutTarget.Tree(item.treeUri, item.parentDocId, Inputs.labelForDocId(t.authority, item.parentDocId)), null, downloadTarget())
        }
        val uri = Uri.parse(item.uri)
        val docId = try { DocumentsContract.getDocumentId(uri) } catch (e: Throwable) { null }
        when (uri.authority) {
            Inputs.EXT_AUTH -> if (docId != null) {
                val parent = Inputs.parentDocId(docId)
                overrides[parent]?.let { return Resolution(it, null, downloadTarget()) }
                // a) vorhandene Ordnerfreigabe, die den Ordner umfasst
                for (perm in ctx.contentResolver.persistedUriPermissions) {
                    if (!perm.isWritePermission || perm.uri.authority != Inputs.EXT_AUTH) continue
                    val tid = try { DocumentsContract.getTreeDocumentId(perm.uri) } catch (e: Throwable) { continue }
                    if (parent == tid || parent.startsWith(if (tid.endsWith(":")) tid else "$tid/")) {
                        return Resolution(OutTarget.Tree(perm.uri.toString(), parent, Inputs.labelForDocId(Inputs.EXT_AUTH, parent)), null, downloadTarget())
                    }
                }
                // b) Download/… und Documents/… direkt über MediaStore
                val vol = parent.substringBefore(':')
                val rel = parent.substringAfter(':', "")
                if (vol == "primary" && (rel == "Download" || rel.startsWith("Download/") || rel == "Documents" || rel.startsWith("Documents/"))) {
                    return Resolution(OutTarget.Media("$rel/", Inputs.labelForDocId(Inputs.EXT_AUTH, parent)), null, downloadTarget())
                }
                // c) einmalige Ordnerfreigabe nötig
                return Resolution(null, parent, downloadTarget())
            }
            Inputs.DL_AUTH -> {
                if (docId != null && docId.startsWith("raw:")) {
                    val path = docId.removePrefix("raw:")
                    val rel = path.removePrefix("/storage/emulated/0/").substringBeforeLast('/', "")
                    if (path.startsWith("/storage/emulated/0/") && (rel.startsWith("Download") || rel.startsWith("Documents"))) {
                        return Resolution(OutTarget.Media("$rel/", L10n.str(R.string.storage_internal) + "/$rel"), null, downloadTarget())
                    }
                }
                return Resolution(downloadTarget(), null, downloadTarget())
            }
        }
        DebugLog.i("Ordner der Eingabedatei nicht bestimmbar (${uri.authority}) – Ausgabe nach Download")
        return Resolution(downloadTarget(), null, downloadTarget())
    }

    /** Schreibt die fertige Datei an das Ziel. Vorhandene gleichnamige Ausgabe wird ersetzt (Einstellung). */
    fun write(ctx: Context, target: OutTarget, name: String, src: File, inputUri: String): WrittenFile =
        when (target) {
            is OutTarget.Tree -> writeTree(ctx, target, name, src, inputUri)
            is OutTarget.Media -> writeMedia(ctx, target, name, src)
        }

    private fun writeTree(ctx: Context, t: OutTarget.Tree, name: String, src: File, inputUri: String): WrittenFile {
        val tree = Uri.parse(t.treeUri)
        val cr = ctx.contentResolver
        val inputDocId = try { DocumentsContract.getDocumentId(Uri.parse(inputUri)) } catch (e: Throwable) { null }
        val existing = HashMap<String, String>()   // Name → docId
        try {
            cr.query(
                DocumentsContract.buildChildDocumentsUriUsingTree(tree, t.parentDocId),
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null
            )?.use { c -> while (c.moveToNext()) existing[c.getString(1) ?: ""] = c.getString(0) }
        } catch (e: Throwable) {
            DebugLog.e("Zielordner nicht lesbar", e)
        }
        var finalName = name
        val sameId = existing[finalName]
        val overwrite = Prefs.overwrite(ctx)
        if (sameId != null && (!overwrite || sameId == inputDocId)) {
            finalName = uniqueName(name) { it in existing }
        }
        val targetUri = existing[finalName]?.let { DocumentsContract.buildDocumentUriUsingTree(tree, it) }
            ?: DocumentsContract.createDocument(cr, DocumentsContract.buildDocumentUriUsingTree(tree, t.parentDocId), "application/pdf", finalName)
            ?: throw IllegalStateException("Datei konnte im Zielordner nicht angelegt werden")
        cr.openOutputStream(targetUri, "wt").use { out ->
            requireNotNull(out) { "Zieldatei nicht beschreibbar" }
            src.inputStream().use { it.copyTo(out, 1 shl 20) }
        }
        val realName = try {
            cr.query(targetUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (e: Throwable) { null } ?: finalName
        return WrittenFile(targetUri, "${t.label}/$realName")
    }

    private fun writeMedia(ctx: Context, t: OutTarget.Media, name: String, src: File): WrittenFile {
        val cr = ctx.contentResolver
        val collection = if (t.relativePath.startsWith("Download")) MediaStore.Downloads.EXTERNAL_CONTENT_URI
        else MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        var target: Uri? = null
        var finalName = name
        // eigene, gleichnamige Datei im selben Ordner suchen
        try {
            cr.query(
                collection, arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?",
                arrayOf(name, t.relativePath), null
            )?.use { c -> if (c.moveToFirst()) target = Uri.withAppendedPath(collection, c.getLong(0).toString()) }
        } catch (e: Throwable) {
            DebugLog.i("MediaStore-Abfrage: ${e.message}")
        }
        if (target != null && !Prefs.overwrite(ctx)) {
            target = null
            finalName = uniqueName(name) { false }
        }
        val uri = target ?: cr.insert(collection, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, finalName)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
            put(MediaStore.MediaColumns.RELATIVE_PATH, t.relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }) ?: throw IllegalStateException("Datei konnte in ${t.label} nicht angelegt werden")
        cr.openOutputStream(uri, "wt").use { out ->
            requireNotNull(out) { "Zieldatei nicht beschreibbar" }
            src.inputStream().use { it.copyTo(out, 1 shl 20) }
        }
        try {
            cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (_: Throwable) {
        }
        val realName = try {
            cr.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (e: Throwable) { null } ?: finalName
        return WrittenFile(uri, "${t.label}/$realName")
    }

    private fun uniqueName(name: String, exists: (String) -> Boolean): String {
        val base = name.removeSuffix(".pdf")
        for (i in 2..999) {
            val n = "$base ($i).pdf"
            if (!exists(n)) return n
        }
        return "$base (${System.currentTimeMillis()}).pdf"
    }
}
