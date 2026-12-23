package io.usbc.core

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.text.Normalizer
import java.util.Locale

/** Índice de metadatos, no abre archivos ni mantiene permisos Android. */
data class CatalogQuery(val request: ScanRequest, val exactName: Boolean = false, val offset: Int = 0, val limit: Int = 50) {
    init {
        require(offset >= 0 && offset <= 100_000 && limit in 1..200)
        require(!exactName || (request.preset == Preset.CUSTOM && request.term.isNotBlank()))
    }
}
data class CatalogPage(val results: List<Finding>, val total: Int, val offset: Int, val nextOffset: Int?,
                       val indexedFiles: Int, val excluded: Int, val sourceComplete: Boolean,
                       val coverageFlags: Set<String>) {
    val completeCoverage: Boolean get() = sourceComplete && excluded == 0 && "PRE_V2_CHECKPOINT" !in coverageFlags && "METADATA_TRUNCATED" !in coverageFlags
}
class MetadataCatalog internal constructor(private val sourceKey: String, private val rootId: String,
                                           private val maxFiles: Int = 100_000, private val maxChars: Int = 12_000_000) {
    private data class Record(val id: String, val name: String, val location: String, val size: Long?)
    private val records = ArrayList<Record>()
    private val ids = HashSet<String>()
    private val byName = HashMap<String, MutableList<Int>>()
    private val byExtension = HashMap<String, MutableList<Int>>()
    private val persistentFlags = linkedSetOf<String>()
    private var sourceFlags = emptySet<String>()
    private var complete = false
    private var chars = 0
    private var excluded = 0
    init {
        require(sourceKey.length in 1..8192 && rootId.length in 1..1024)
        require(maxFiles in 1..100_000 && maxChars in 1..12_000_000)
    }
    private fun normalize(value: String) = Normalizer.normalize(value.trim(), Normalizer.Form.NFC).lowercase(Locale.ROOT)
    private fun extension(name: String): String = name.substringAfterLast('.', "").takeIf { name.contains('.') }.orEmpty()
    @Synchronized
    internal fun add(id: String, name: String, location: String, size: Long?) {
        if (id in ids) return
        require(id.length in 1..1024 && name.length in 1..512 && location.length <= 1200)
        val cost = id.length + name.length + location.length
        if (records.size >= maxFiles || chars + cost > maxChars) {
            excluded++; persistentFlags += "CATALOG_BUDGET"; return
        }
        val i = records.size
        records += Record(id, name, location, size?.takeIf { it >= 0 })
        ids += id; chars += cost
        val normalized = normalize(name)
        byName.getOrPut(normalized) { ArrayList() }.add(i)
        byExtension.getOrPut(extension(normalized)) { ArrayList() }.add(i)
    }
    @Synchronized
    internal fun updateCoverage(result: ScanResult) {
        complete = result.status == Status.COMPLETE
        sourceFlags = result.flags + if (result.resumed) setOf("RESUMED_NON_SNAPSHOT") else emptySet()
    }
    @Synchronized
    internal fun flag(value: String) { persistentFlags += value }
    @Synchronized
    fun query(query: CatalogQuery): CatalogPage {
        val req = query.request
        val term = normalize(req.term)
        val ext = normalize(req.extension.trim().trimStart('.'))
        // Nombre exacto y extensión simple consultan mapas. Subcadenas o extensiones compuestas
        // inspeccionan exclusivamente el catálogo local, no el proveedor SAF.
        val candidates: Iterable<Int> = when {
            req.preset == Preset.CUSTOM && query.exactName -> byName[term] ?: emptyList()
            req.preset == Preset.CUSTOM && ext.isNotBlank() && '.' !in ext -> byExtension[ext] ?: emptyList()
            else -> records.indices.asIterable()
        }
        val buckets = Array(3) { ArrayList<Int>() }
        fun reason(r: Record): String? = when (req.preset) {
            Preset.CUSTOM -> {
                val name = normalize(r.name)
                val nameOk = if (query.exactName) name == term else term.isBlank() || term in name
                if (nameOk && (ext.isBlank() || name.endsWith(".$ext"))) "Coincidencia del catálogo local" else null
            }
            else -> CandidateClassifier.reason(Entry(r.id, r.name, false, r.size), req)
        }
        fun rank(r: Record): Int = if (req.preset != Preset.GITHUB_BACKUP) 0 else when {
            normalize(r.name) == "github-recovery-codes.txt" -> 0
            normalize(r.name).contains("github") -> 1
            else -> 2
        }
        for (i in candidates) {
            val r = records[i]
            if (reason(r) != null) buckets[rank(r)].add(i)
        }
        val total = buckets.sumOf { it.size }
        val selected = buckets.asSequence().flatMap { it.asSequence() }.drop(query.offset).take(query.limit).map {
            val r = records[it]
            Finding(r.id, r.name, r.location, r.size, requireNotNull(reason(r)), rank(r))
        }.toList()
        val next = (query.offset + selected.size).takeIf { selected.isNotEmpty() && it < total }
        return CatalogPage(selected, total, query.offset, next, records.size, excluded, complete, persistentFlags + sourceFlags)
    }
    @Synchronized
    fun writeTo(output: OutputStream) {
        val out = DataOutputStream(output)
        out.writeInt(0x55534958); out.writeInt(1); out.writeUTF(sourceKey); out.writeUTF(rootId)
        out.writeInt(maxFiles); out.writeInt(maxChars); out.writeBoolean(complete); out.writeInt(excluded)
        out.writeInt(persistentFlags.size); persistentFlags.forEach(out::writeUTF)
        out.writeInt(sourceFlags.size); sourceFlags.forEach(out::writeUTF)
        out.writeInt(records.size)
        for (r in records) {
            out.writeUTF(r.id); out.writeUTF(r.name); out.writeUTF(r.location)
            out.writeBoolean(r.size != null); r.size?.let(out::writeLong)
        }
        out.flush()
    }
    companion object {
        /** La fuente se usa solo para comprobar alcance, nunca se enumera durante esta carga. */
        fun readFrom(source: ReadOnlySource, input: InputStream, requireEof: Boolean = true): MetadataCatalog {
            val d = DataInputStream(input)
            fun string(max: Int) = d.readUTF().also { require(it.length <= max) }
            fun count(max: Int) = d.readInt().also { require(it in 0..max) }
            require(d.readInt() == 0x55534958 && d.readInt() == 1)
            val scope = string(8192); val root = string(1024)
            require(scope == source.sourceKey && root == source.rootId) { "Catalog scope mismatch" }
            val catalog = MetadataCatalog(scope, root, d.readInt(), d.readInt())
            catalog.complete = d.readBoolean()
            val excluded = count(200_000)
            repeat(count(16)) { catalog.persistentFlags += string(64) }
            val flags = linkedSetOf<String>(); repeat(count(32)) { flags += string(64) }
            catalog.sourceFlags = flags
            val n = count(catalog.maxFiles)
            repeat(n) {
                val id = string(1024); val name = string(512); val location = string(1200)
                val size = if (d.readBoolean()) d.readLong().also { require(it >= 0) } else null
                require(id !in catalog.ids)
                catalog.add(id, name, location, size)
            }
            require(catalog.records.size == n && catalog.excluded == 0)
            catalog.excluded = excluded
            if (requireEof) require(d.read() == -1) { "Trailing catalog data" }
            return catalog
        }
    }
}
