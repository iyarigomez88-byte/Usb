package io.usbc.bridge

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.os.Process
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import io.usbc.core.ReadOnlyPolicy

/** Fail closed: no lectura de metadatos hasta comprobar el alcance y ausencia de grant de escritura. */
internal object ReadOnlyGate {
    private fun grant(context: Context, uri: Uri): ReadOnlyPolicy.Grant {
        fun allowed(flag: Int) = context.checkUriPermission(uri, Process.myPid(), Process.myUid(), flag) == PackageManager.PERMISSION_GRANTED
        return ReadOnlyPolicy.Grant(allowed(Intent.FLAG_GRANT_READ_URI_PERMISSION), allowed(Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
    }

    fun prepare(context: Context, tree: Uri) {
        // El selector del sistema puede devolver ambos grants aunque pidiéramos solo lectura.
        // No persistir permisos; revocar escritura y comprobar, sin hacer ninguna escritura de prueba.
        require(tree.scheme == "content" && DocumentsContract.isTreeUri(tree))
        context.revokeUriPermission(tree, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        verify(context, tree)
    }

    fun verify(context: Context, tree: Uri, parentId: String? = null) {
        require(tree.scheme == "content" && DocumentsContract.isTreeUri(tree) && tree.authority == ReadOnlyPolicy.STORAGE_AUTHORITY)
        require(tree.query == null && tree.fragment == null && tree.pathSegments.size == 2 && tree.pathSegments[0] == "tree")
        val root = DocumentsContract.getTreeDocumentId(tree)
        val parent = parentId ?: root
        require(ReadOnlyPolicy.within(root, parent)) { "Outside selected tree" }
        val provider = context.packageManager.resolveContentProvider(ReadOnlyPolicy.STORAGE_AUTHORITY, 0)
        val flags = provider?.applicationInfo?.flags ?: 0
        val systemProvider = (flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
        val manager = context.getSystemService(StorageManager::class.java) ?: throw SecurityException("Storage service unavailable")
        val volumes = manager.storageVolumes.map { v ->
            ReadOnlyPolicy.Volume(v.uuid, v.isRemovable, v.isPrimary, v.isEmulated,
                v.state == Environment.MEDIA_MOUNTED || v.state == Environment.MEDIA_MOUNTED_READ_ONLY)
        }
        val document = DocumentsContract.buildDocumentUriUsingTree(tree, parent)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
        if (!ReadOnlyPolicy.permits(tree.authority, systemProvider, root, volumes,
                listOf(grant(context, tree), grant(context, document), grant(context, children)))) {
            throw SecurityException("Read-only removable scope not verified")
        }
    }

    fun release(context: Context, tree: Uri): Boolean = runCatching {
        context.revokeUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val remaining = grant(context, tree)
        !remaining.read && !remaining.write
    }.getOrDefault(false)
}
