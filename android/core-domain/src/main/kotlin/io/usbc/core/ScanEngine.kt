package io.usbc.core

import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.CancellationException

/** API de dominio: IDs opacos y exclusivamente metadatos. Sin rutas del SO, red o lectura de contenido. */
data class Entry(val id: String, val name: String, val directory: Boolean, val size: Long? = null)
interface ReadOnlySource {
    val rootId: String
    /** Identidad de origen asociada a la autorización de esta sesión, no una ruta física. */
    val sourceKey: String get() = rootId
    /** Devuelve false en el visitante para cerrar el cursor de forma anticipada. */
    fun visitChildren(parentId: String, visit: (Entry) -> Boolean)
}
enum class Preset { GITHUB_BACKUP, CUSTOM, ALL_FILES }
data class ScanRequest(val preset: Preset, val term: String = "", val extension: String = "") {
    init {
        require(term.length <= 120 && extension.length <= 32)
        require(preset != Preset.CUSTOM || term.isNotBlank() || extension.trim().trimStart('.').isNotBlank())
    }
}
data class ScanLimits(val maxEntries: Int = 200_000, val maxDirectories: Int = 10_000,
                      val maxDepth: Int = 100, val maxResults: Int = 200,
                      val maxNewEntriesPerPass: Int = 25_000, val maxRowsPerPass: Int = 400_000,
                      val maxIdentityChars: Int = 8_000_000) {
    init {
        require(maxEntries in 1..200_000 && maxDirectories in 1..10_000 && maxDepth in 0..100 && maxResults in 1..200)
        require(maxNewEntriesPerPass in 1..200_000 && maxRowsPerPass in 1..400_000 && maxIdentityChars in 1..8_000_000)
    }
}
data class Finding(val id: String, val name: String, val relativeLocation: String, val size: Long?, val reason: String, val priority: Int = 0)
data class ScanProgress(val visited: Int, val directories: Int, val matched: Int, val skipped: Int,
                        val examinedRows: Long = 0, val pendingDirectories: Int = 0, val duplicates: Long = 0)
enum class Status { COMPLETE, PARTIAL, CANCELLED, PAUSED }
class SourceStillLoading : java.io.IOException()
data class ScanResult(val status: Status, val progress: ScanProgress, val findings: List<Finding>, val flags: Set<String>,
                      val canResume: Boolean = false, val resumed: Boolean = false) {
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


/** Una sesión de metadatos en RAM. No persiste credenciales, IDs ni nombres en disco. */
class ScanSession internal constructor(private val sourceKey: String, private val rootId: String,
                                       private val request: ScanRequest, private val limits: ScanLimits) {
    private data class Folder(val id: String, val location: String, val depth: Int)
    private data class Identity(val parent: String?, val directory: Boolean)
    private val queue = ArrayDeque<Folder>().apply { add(Folder(rootId, "", 0)) }
    private val known = hashMapOf(rootId to Identity(null, true))
    private val findings = ArrayList<Finding>()
    private val coverageFlags = linkedSetOf<String>()
    private var visited = 0
    private var directories = 0
    private var discoveredDirectories = 1
    private var matched = 0
    private var skipped = 0
    private var examined = 0L
    private var duplicates = 0L
    private var identityChars = rootId.length
    private var passes = 0
    private var terminal = false
    private var lastResult: ScanResult? = null
    var catalog = MetadataCatalog(sourceKey, rootId)
        private set

    init { require(rootId.isNotBlank() && rootId.length <= minOf(1024, limits.maxIdentityChars) && sourceKey.length in 1..8192) }

    private fun progress() = ScanProgress(visited, directories, matched, skipped, examined, queue.size, duplicates)
    private fun join(parent: String, name: String): String = (if (parent.isEmpty()) name else "$parent / $name").takeLast(1200)
    private fun stopped(cancelled: () -> Boolean) = cancelled() || Thread.currentThread().isInterrupted

    /** Vuelve a enumerar únicamente la carpeta incompleta y deduplica por ID.
     * Un origen distinto no puede continuar una sesión. No es un snapshot consistente. */
    @Synchronized
    fun run(source: ReadOnlySource, cancelled: () -> Boolean = { false },
            onProgress: (ScanProgress) -> Unit = {}): ScanResult {
        require(source.sourceKey == sourceKey && source.rootId == rootId) { "Source authorization changed" }
        if (terminal) return requireNotNull(lastResult)
        passes++
        val attemptFlags = linkedSetOf<String>()
        val startVisited = visited
        var rowsThisPass = 0
        var stopPass = false
        var cancelledPass = false
        while (queue.isNotEmpty() && !stopPass && !stopped(cancelled)) {
            val folder = queue.removeFirst()
            var interrupted = false
            try {
                source.visitChildren(folder.id) visitor@{ entry ->
                    if (stopped(cancelled)) {
                        interrupted = true; cancelledPass = true; stopPass = true; return@visitor false
                    }
                    if (rowsThisPass >= limits.maxRowsPerPass) {
                        interrupted = true; stopPass = true; attemptFlags += "ROW_BUDGET"; return@visitor false
                    }
                    rowsThisPass++; examined++
                    if (entry.id.isBlank() || entry.id.length > 1024 || entry.name.isBlank()) {
                        skipped++; coverageFlags += "INVALID_METADATA"; return@visitor true
                    }
                    val old = known[entry.id]
                    if (old != null) {
                        duplicates++
                        if (old.directory != entry.directory) {
                            coverageFlags += "ID_TYPE_CONFLICT"; skipped++
                        } else if (entry.directory && old.parent != folder.id) {
                            coverageFlags += "DIRECTORY_ALIAS"; skipped++
                        }
                        return@visitor true
                    }
                    if (visited >= limits.maxEntries) {
                        interrupted = true; stopPass = true; terminal = true; coverageFlags += "ENTRY_LIMIT"; return@visitor false
                    }
                    if (visited - startVisited >= limits.maxNewEntriesPerPass) {
                        interrupted = true; stopPass = true; attemptFlags += "PASS_BUDGET"; return@visitor false
                    }
                    if (identityChars + entry.id.length > limits.maxIdentityChars) {
                        interrupted = true; stopPass = true; terminal = true; coverageFlags += "IDENTITY_BUDGET"; return@visitor false
                    }
                    known[entry.id] = Identity(folder.id, entry.directory)
                    identityChars += entry.id.length
                    visited++
                    if (entry.name.length > 512) {
                        coverageFlags += "METADATA_TRUNCATED"
                    }
                    val name = entry.name.take(512)
                    if (entry.directory) {
                        if (folder.depth >= limits.maxDepth || discoveredDirectories >= limits.maxDirectories) {
                            skipped++; coverageFlags += "DIRECTORY_LIMIT"
                        } else {
                            discoveredDirectories++
                            queue.add(Folder(entry.id, join(folder.location, name.take(160)), folder.depth + 1))
                        }
                    } else {
                        catalog.add(entry.id, name, join(folder.location, name), entry.size)
                        val reason = CandidateClassifier.reason(entry.copy(name = name), request)
                        if (reason != null) {
                            matched++
                            val rank = if (request.preset != Preset.GITHUB_BACKUP) 0 else when {
                                name.trim().equals("github-recovery-codes.txt", ignoreCase = true) -> 0
                                name.contains("github", ignoreCase = true) -> 1
                                else -> 2
                            }
                            val candidate = Finding(entry.id, name.take(200), join(folder.location, name.take(200)),
                                entry.size?.takeIf { it >= 0 }, reason, rank)
                            if (findings.size < limits.maxResults) findings += candidate
                            else if (request.preset == Preset.GITHUB_BACKUP && rank < 2) {
                                val worst = findings.indices.maxByOrNull { findings[it].priority }
                                if (worst != null && findings[worst].priority > rank) findings[worst] = candidate
                            }
                        }
                    }
                    if (visited % 128 == 0) onProgress(progress())
                    true
                }
            } catch (_: CancellationException) {
                interrupted = true; cancelledPass = true; stopPass = true
            } catch (_: SourceStillLoading) {
                interrupted = true; stopPass = true; attemptFlags += "SOURCE_LOADING"
            } catch (_: SecurityException) {
                interrupted = true; stopPass = true; attemptFlags += "PERMISSION_LOST"
            } catch (_: Exception) {
                interrupted = true; stopPass = true
                if (stopped(cancelled)) cancelledPass = true else attemptFlags += "SOURCE_READ_ERROR"
            }
            if (stopped(cancelled)) { interrupted = true; cancelledPass = true; stopPass = true }
            if (interrupted) {
                if (!terminal) queue.addFirst(folder)
            } else directories++
            onProgress(progress())
        }
        if (stopped(cancelled)) cancelledPass = true
        if (cancelledPass) attemptFlags += "CANCELLED"
        if ("ROW_BUDGET" in attemptFlags && visited == startVisited) {
            // No reintentar indefinidamente si el proveedor repite una lista demasiado extensa.
            coverageFlags += "REPLAY_LIMIT"; terminal = true
        }
        if (queue.isEmpty()) terminal = true
        val flags = coverageFlags + attemptFlags
        val state = when {
            cancelledPass -> Status.CANCELLED
            terminal && flags.isEmpty() -> Status.COMPLETE
            terminal -> Status.PARTIAL
            "SOURCE_READ_ERROR" in attemptFlags || "SOURCE_LOADING" in attemptFlags || "PERMISSION_LOST" in attemptFlags -> Status.PARTIAL
            else -> Status.PAUSED
        }
        val result = ScanResult(state, progress(), findings.sortedBy { it.priority }, flags.toSet(), !terminal, passes > 1)
        lastResult = result
        catalog.updateCoverage(result)
        return result
    }
    /** Formato binario versionado, exclusivamente metadatos. El adaptador debe cifrar la salida.
     * Solo checkpoints reanudables entre pasadas; nunca serialización Java de objetos. */
    @Synchronized
    fun writeCheckpoint(output: java.io.OutputStream) {
        require(!terminal && lastResult?.canResume == true)
        val out = java.io.DataOutputStream(output)
        out.writeInt(0x55534243); out.writeInt(2)
        out.writeUTF(sourceKey); out.writeUTF(rootId)
        out.writeUTF(request.preset.name); out.writeUTF(request.term); out.writeUTF(request.extension)
        listOf(limits.maxEntries, limits.maxDirectories, limits.maxDepth, limits.maxResults,
            limits.maxNewEntriesPerPass, limits.maxRowsPerPass, limits.maxIdentityChars).forEach(out::writeInt)
        listOf(visited, directories, discoveredDirectories, matched, skipped, passes).forEach(out::writeInt)
        out.writeLong(examined); out.writeLong(duplicates)
        out.writeInt(coverageFlags.size); coverageFlags.forEach(out::writeUTF)
        out.writeInt(known.size)
        for ((id, identity) in known) {
            out.writeUTF(id); out.writeBoolean(identity.directory)
            // Para archivos solo se necesita la identidad y tipo, no el padre repetido.
            val parent = if (identity.directory) identity.parent else null
            out.writeBoolean(parent != null); if (parent != null) out.writeUTF(parent)
        }
        out.writeInt(queue.size)
        for (folder in queue) { out.writeUTF(folder.id); out.writeUTF(folder.location); out.writeInt(folder.depth) }
        out.writeInt(findings.size)
        for (f in findings) {
            out.writeUTF(f.id); out.writeUTF(f.name); out.writeUTF(f.relativeLocation)
            out.writeBoolean(f.size != null); f.size?.let(out::writeLong)
            out.writeUTF(f.reason); out.writeInt(f.priority)
        }
        catalog.writeTo(out)
        out.flush()
    }

    companion object {
        /** El lector debe provenir de almacenamiento autenticado; se vuelve a comprobar el alcance. */
        fun restoreCheckpoint(source: ReadOnlySource, input: java.io.InputStream): ScanSession {
            val d = java.io.DataInputStream(input)
            fun count(max: Int): Int = d.readInt().also { require(it in 0..max) { "Invalid checkpoint count" } }
            fun str(max: Int): String = d.readUTF().also { require(it.length <= max) { "Invalid checkpoint string" } }
            require(d.readInt() == 0x55534243) { "Incompatible checkpoint" }
            val version = d.readInt(); require(version in 1..2) { "Incompatible checkpoint" }
            val scope = str(8192); val root = str(1024)
            require(scope == source.sourceKey && root == source.rootId) { "Checkpoint source mismatch" }
            val request = ScanRequest(Preset.valueOf(str(40)), str(120), str(32))
            val limits = ScanLimits(d.readInt(), d.readInt(), d.readInt(), d.readInt(), d.readInt(), d.readInt(), d.readInt())
            val session = ScanSession(scope, root, request, limits)
            session.visited = count(limits.maxEntries)
            session.directories = count(limits.maxDirectories)
            session.discoveredDirectories = count(limits.maxDirectories)
            session.matched = count(session.visited)
            session.skipped = count(Int.MAX_VALUE)
            session.passes = count(Int.MAX_VALUE - 1)
            require(session.passes > 0 && session.discoveredDirectories >= 1 && session.directories <= session.discoveredDirectories)
            session.examined = d.readLong(); session.duplicates = d.readLong()
            require(session.examined >= session.visited && session.duplicates in 0..session.examined)
            repeat(count(16)) { session.coverageFlags += str(64) }
            session.known.clear(); session.identityChars = 0
            val n = count(limits.maxEntries + 1)
            require(n == session.visited + 1)
            repeat(n) {
                val id = str(1024); require(id.isNotBlank() && id !in session.known)
                val directory = d.readBoolean()
                val parent = if (d.readBoolean()) str(1024) else null
                session.identityChars += id.length
                require(session.identityChars <= limits.maxIdentityChars)
                session.known[id] = Identity(parent, directory)
            }
            require(session.known[root] == Identity(null, true))
            session.queue.clear()
            val pending = count(limits.maxDirectories)
            require(pending > 0 && session.directories + pending == session.discoveredDirectories)
            val queued = hashSetOf<String>()
            repeat(pending) {
                val id = str(1024); val location = str(1200); val depth = count(limits.maxDepth)
                require(session.known[id]?.directory == true && queued.add(id))
                session.queue.add(Folder(id, location, depth))
            }
            val found = count(limits.maxResults)
            require(found <= session.matched)
            val ids = hashSetOf<String>()
            repeat(found) {
                val id = str(1024); val name = str(200); val relative = str(1200)
                val size = if (d.readBoolean()) d.readLong().also { require(it >= 0) } else null
                val reason = str(256); val priority = count(2)
                require(session.known[id]?.directory == false && ids.add(id))
                session.findings += Finding(id, name, relative, size, reason, priority)
            }
            if (version == 2) session.catalog = MetadataCatalog.readFrom(source, d, requireEof = false)
            else session.catalog.flag("PRE_V2_CHECKPOINT")
            require(d.read() == -1) { "Trailing checkpoint data" }
            session.lastResult = ScanResult(Status.PAUSED, session.progress(), session.findings.toList(),
                session.coverageFlags.toSet(), canResume = true, resumed = true)
            return session
        }
    }

}

class ScanEngine(private val limits: ScanLimits = ScanLimits()) {
    fun newSession(source: ReadOnlySource, request: ScanRequest) =
        ScanSession(source.sourceKey, source.rootId, request, limits)

    /** Una pasada compatible con los clientes originales. El cliente puede crear una sesión para reanudar. */
    fun scan(source: ReadOnlySource, request: ScanRequest, cancelled: () -> Boolean = { false },
             onProgress: (ScanProgress) -> Unit = {}): ScanResult =
        newSession(source, request).run(source, cancelled, onProgress)
}
