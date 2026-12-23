package io.usbc.bridge

import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import android.provider.DocumentsContract
import io.usbc.core.Entry
import io.usbc.core.ReadOnlySource
import io.usbc.core.ReadOnlyPolicy
import io.usbc.core.SourceStillLoading
import java.io.IOException

/** Única implementación Android del puerto de almacenamiento. Solo consulta columnas de metadatos. */
internal class SafSource(private val context: Context, private val tree: Uri,
                private val cancellation: CancellationSignal) : ReadOnlySource {
    private val resolver = context.contentResolver
    init { ReadOnlyGate.verify(context, tree) }
    override val rootId: String = DocumentsContract.getTreeDocumentId(tree)
    override val sourceKey: String = tree.toString()
    override fun visitChildren(parentId: String, visit: (Entry) -> Boolean) {
        cancellation.throwIfCanceled()
        ReadOnlyGate.verify(context, tree, parentId)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE)
        val cursor = resolver.query(children, columns, null, null, null, cancellation)
            ?: throw IOException("Provider returned no cursor")
        cursor.use {
            val idCol = it.getColumnIndexOrThrow(columns[0]); val nameCol = it.getColumnIndexOrThrow(columns[1])
            val typeCol = it.getColumnIndexOrThrow(columns[2]); val sizeCol = it.getColumnIndex(columns[3])
            while (!cancellation.isCanceled && it.moveToNext()) {
                val name = it.getString(nameCol).orEmpty()
                val mime = it.getString(typeCol)
                val id = if (mime.isNullOrBlank()) "" else it.getString(idCol).orEmpty()
                if (id.isNotEmpty() && !ReadOnlyPolicy.within(rootId, id)) throw SecurityException("Provider returned out-of-scope document")
                val dir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                val size = if (sizeCol >= 0 && !it.isNull(sizeCol)) it.getLong(sizeCol).takeIf { n -> n >= 0 } else null
                if (!visit(Entry(id, name, dir, size))) return
            }
            cancellation.throwIfCanceled()
            if (it.extras.getBoolean(DocumentsContract.EXTRA_LOADING, false)) throw SourceStillLoading()
        }
    }
}
