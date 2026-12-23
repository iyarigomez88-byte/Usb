package io.usbc.core

import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.CancellationException

/** API de dominio: IDs opacos y exclusivamente metadatos. Sin rutas del SO, red o lectura de contenido. */
data class Entry(val id: String, val name: String, val directory: Boolean, val size: Long? = null)
interface ReadOnlySource {
    val rootId: String
    /** Devuelve false en el visitante para cerrar el cursor de forma anticipada. */
    fun visitChildren(parentId: String, visit: (Entry) -> Boolean)
}
enum class Preset { GITHUB_BACKUP, CUSTOM, ALL_FILES }
data class ScanRequest(val preset: Preset, val term: String = "", val extension: String = "") {
    init {
        require(term.length <= 120 && extension.length <= 32)
        require(preset != Preset.CUSTOM || term.isNotBlank() || extension.isNotBlank())
    }
}
data class ScanLimits(val maxEntries: Int = 200_000, val maxDirectories: Int = 10_000,
                      val maxDepth: Int = 100, val maxResults: Int = 200) {
    init { require(maxEntries > 0 && maxDirectories > 0 && maxDepth >= 0 && maxResults > 0) }
}
data class Finding(val id: String, val name: String, val relativeLocation: String, val size: Long?, val reason: String)
data class ScanProgress(val visited: Int, val directories: Int, val matched: Int, val skipped: Int)
enum class Status { COMPLETE, PARTIAL, CANCELLED }
data class ScanResult(val status: Status, val progress: ScanProgress, val findings: List<Finding>, val flags: Set<String>) {
    val omittedResults: Int get() = progress.matched - findings.size
}

object CandidateClassifier {
    fun reason(entry: Entry, request: ScanRequest): String? {
        if (entry.directory) return null
        val name = entry.name.trim().lowercase(Locale.ROOT)
        return when (request.preset) {
            Preset.ALL_FILES -> "Archivo encontrado"
            Preset.GITHUB_BACKUP -> when {
                name == "github-recovery-codes.txt" -> "Nombre predeterminado documentado por GitHub"
                "github" in name && listOf("recovery", "backup", "2fa", "codes", "recuperacion", "recuperación").any { it in name } -> "GitHub y etiqueta de respaldo"
                listOf("recovery-codes", "recovery_codes", "backup-codes", "backup_codes", "codigos-recuperacion").any { it in name } -> "Nombre genérico de respaldo; verificar localmente"
                else -> null
            }
            Preset.CUSTOM -> {
                val term = request.term.trim().lowercase(Locale.ROOT)
                val ext = request.extension.trim().trimStart('.').lowercase(Locale.ROOT)
                if ((term.isBlank() || term in name) && (ext.isBlank() || name.endsWith(".$ext"))) "Filtro por nombre/extensión" else null
            }
        }
    }
}

class ScanEngine(private val limits: ScanLimits = ScanLimits()) {
    private data class Folder(val id: String, val location: String, val depth: Int)
    fun scan(source: ReadOnlySource, request: ScanRequest, cancelled: () -> Boolean = { false },
             onProgress: (ScanProgress) -> Unit = {}): ScanResult {
        val queue = ArrayDeque<Folder>(); queue.add(Folder(source.rootId, "", 0))
        val seenDirs = hashSetOf(source.rootId)
        // Acotado por maxEntries. No se indexan cuerpos de archivos.
        val seenFiles = HashSet<String>()
        val findings = ArrayList<Finding>()
        val flags = linkedSetOf<String>()
        var visited = 0; var directories = 0; var matched = 0; var skipped = 0
        fun progress() = ScanProgress(visited, directories, matched, skipped)
        fun stopped() = cancelled() || Thread.currentThread().isInterrupted
        var stoppedByLimit = false
        while (queue.isNotEmpty() && !stopped() && !stoppedByLimit) {
            val folder = queue.removeFirst(); directories++
            try {
                source.visitChildren(folder.id) visitor@{ entry ->
                    if (stopped()) return@visitor false
                    if (visited >= limits.maxEntries) { flags += "ENTRY_LIMIT"; stoppedByLimit = true; return@visitor false }
                    visited++
                    if (entry.id.isBlank()) { skipped++; flags += "INVALID_ID" }
                    else if (entry.directory) {
                        if (entry.id !in seenDirs) {
                            if (folder.depth >= limits.maxDepth || seenDirs.size >= limits.maxDirectories) {
                                skipped++; flags += "DIRECTORY_LIMIT"
                            } else {
                                seenDirs += entry.id
                                queue.add(Folder(entry.id, join(folder.location, entry.name.take(160)), folder.depth + 1))
                            }
                        } else { flags += "DIRECTORY_ALIAS"; skipped++ }
                    } else if (seenFiles.add(entry.id)) {
                        val reason = CandidateClassifier.reason(entry, request)
                        if (reason != null) {
                            matched++
                            if (findings.size < limits.maxResults) findings += Finding(entry.id, entry.name.take(200), join(folder.location, entry.name.take(200)), entry.size, reason)
                        }
                    }
                    if (visited % 128 == 0) onProgress(progress())
                    true
                }
            } catch (e: CancellationException) {
                flags += "CANCELLED"; break
            } catch (e: SecurityException) {
                skipped++; flags += "PERMISSION_LOST"; break
            } catch (e: Exception) {
                if (stopped()) break
                skipped++; flags += "SOURCE_READ_ERROR"
                // Una desconexión puede afectar todo el árbol. No se sigue interrogando al proveedor.
                break
            }
            onProgress(progress())
        }
        if (stopped()) flags += "CANCELLED"
        val status = when {
            "CANCELLED" in flags -> Status.CANCELLED
            flags.isNotEmpty() -> Status.PARTIAL
            else -> Status.COMPLETE
        }
        return ScanResult(status, progress(), findings.toList(), flags.toSet())
    }
    private fun join(parent: String, name: String): String = (if (parent.isEmpty()) name else "$parent / $name").takeLast(1200)
}
