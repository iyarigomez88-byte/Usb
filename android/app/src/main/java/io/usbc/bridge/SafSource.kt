package io.usbc.bridge

import android.content.ContentResolver
import android.net.Uri
import android.os.CancellationSignal
import android.provider.DocumentsContract
import io.usbc.core.Entry
import io.usbc.core.ReadOnlySource
import java.io.IOException

/** Única implementación Android del puerto de almacenamiento. Solo consulta columnas de metadatos. */
class SafSource(private val resolver: ContentResolver, private val tree: Uri,
                private val cancellation: CancellationSignal) : ReadOnlySource {
    init { require(tree.scheme == ContentResolver.SCHEME_CONTENT && DocumentsContract.isTreeUri(tree)) }
    override val rootId: String = DocumentsContract.getTreeDocumentId(tree)
    override fun visitChildren(parentId: String, visit: (Entry) -> Boolean) {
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
                val id = it.getString(idCol) ?: ""
                val name = it.getString(nameCol) ?: "(sin nombre)"
                val dir = it.getString(typeCol) == DocumentsContract.Document.MIME_TYPE_DIR
                val size = if (sizeCol >= 0 && !it.isNull(sizeCol)) it.getLong(sizeCol).takeIf { n -> n >= 0 } else null
                if (!visit(Entry(id, name, dir, size))) break
            }
        }
    }
}
