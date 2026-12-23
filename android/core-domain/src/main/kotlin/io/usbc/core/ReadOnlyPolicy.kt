package io.usbc.core

/** Política pura; Android aporta las pruebas de volumen, identidad y permisos. */
object ReadOnlyPolicy {
    const val STORAGE_AUTHORITY = "com.android.externalstorage.documents"
    data class Volume(val uuid: String?, val removable: Boolean, val primary: Boolean,
                      val emulated: Boolean, val mounted: Boolean)
    data class Grant(val read: Boolean, val write: Boolean)
    private val safeVolumeId = Regex("[A-Za-z0-9-]{1,64}")

    /** IDs del proveedor ExternalStorageDocuments: volumen:ruta relativa.
     * No se convierten en rutas físicas ni se usan fuera de ese proveedor. */
    data class DocumentId(val volume: String, val path: String)
    fun parse(id: String): DocumentId? {
        val sep = id.indexOf(':')
        if (sep <= 0 || id.length > 1024) return null
        val volume = id.substring(0, sep)
        val path = id.substring(sep + 1)
        if (!safeVolumeId.matches(volume) || volume.equals("primary", true) || volume.equals("home", true)) return null
        if (path.any { it.isISOControl() } || '\\' in path ||
            (path.isNotEmpty() && path.split('/').any { it.isEmpty() || it == "." || it == ".." })) return null
        return DocumentId(volume, path)
    }
    fun within(rootId: String, candidateId: String): Boolean {
        val root = parse(rootId) ?: return false
        val candidate = parse(candidateId) ?: return false
        return root.volume.equals(candidate.volume, true) &&
            (root.path.isEmpty() || candidate.path == root.path || candidate.path.startsWith(root.path + "/"))
    }
    fun permits(authority: String?, systemProvider: Boolean, rootId: String, volumes: List<Volume>, grants: List<Grant>): Boolean {
        if (authority != STORAGE_AUTHORITY || !systemProvider || grants.size != 3 || grants.any { !it.read || it.write }) return false
        val root = parse(rootId) ?: return false
        val matching = volumes.filter { it.uuid?.equals(root.volume, ignoreCase = true) == true }
        return matching.size == 1 && matching.single().let { it.removable && !it.primary && !it.emulated && it.mounted }
    }
}
