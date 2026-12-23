package io.usbc.bridge

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import android.provider.DocumentsContract
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import io.usbc.core.*
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : Activity() {
    private var source: Uri? = null
    private var running = false
    private var cancel: AtomicBoolean? = null
    private var signal: CancellationSignal? = null
    private val executor = Executors.newSingleThreadExecutor()
    private val cancellationExecutor = Executors.newSingleThreadExecutor()
    private var session: ScanSession? = null
    private var resumable = false
    private val checkpointStore by lazy { EncryptedCheckpointStore(applicationContext) }
    private var catalog: MetadataCatalog? = null
    private var lastCatalogQuery: CatalogQuery? = null
    private var lastCatalogPage: CatalogPage? = null
    private val catalogStore by lazy { EncryptedCatalogStore(applicationContext) }
    private lateinit var rememberCatalog: CheckBox
    private lateinit var exactCatalogName: CheckBox
    private lateinit var queryCatalogButton: Button
    private lateinit var restoreCatalogButton: Button
    private lateinit var eraseCatalogButton: Button
    private lateinit var nextPageButton: Button
    private lateinit var previousPageButton: Button
    private lateinit var rememberCheckpoint: CheckBox
    private lateinit var restoreCheckpointButton: Button
    private lateinit var eraseCheckpointButton: Button
    private lateinit var selectButton: Button
    private lateinit var scanButton: Button
    private lateinit var cancelButton: Button
    private lateinit var resumeButton: Button
    private lateinit var clearButton: Button
    private lateinit var sourceLabel: TextView
    private lateinit var mode: Spinner
    private lateinit var term: EditText
    private lateinit var extent: EditText
    private lateinit var status: TextView
    private lateinit var results: LinearLayout
    private val requestCode = 81

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Los nombres de archivo pueden ser privados; no permitir capturas de esta pantalla.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val scroll = ScrollView(this).apply { isFillViewport = true; setBackgroundColor(Color.rgb(12, 21, 25)) }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(24), dp(20), dp(24)) }
        scroll.addView(body)
        if (Build.VERSION.SDK_INT >= 30) {
            scroll.setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom); insets
            }
        }
        setContentView(scroll)
        body.addView(label("USB-C BRIDGE", 27, true, Color.rgb(99, 234, 168)))
        body.addView(label("Exploración local · Solo lectura", 15))
        body.addView(label("1. Selecciona una carpeta de tu USB con el selector de Android. No formatees la unidad.", 15))
        selectButton = button("Seleccionar carpeta USB") { selectSource() }; body.addView(selectButton)
        sourceLabel = label("Sin carpeta seleccionada", 14); body.addView(sourceLabel)
        body.addView(label("2. Elige el tipo de búsqueda", 18, true))
        mode = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_item,
                listOf("Respaldos de GitHub", "Nombre / extensión", "Listar archivos")).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            setBackgroundColor(Color.rgb(220, 234, 224))
        }; body.addView(mode)
        term = field("Nombre (opcional)", 120); body.addView(term)
        extent = field("Extensión (por ejemplo txt)", 32); body.addView(extent)
        body.addView(label("Los campos se usan solo en Nombre / extensión. El motor no abre contenido ni copia archivos.", 13))
        scanButton = button("Iniciar nueva búsqueda") { startScan(false) }; body.addView(scanButton)
        resumeButton = button("Reanudar búsqueda anterior") { startScan(true) }; body.addView(resumeButton)
        cancelButton = button("Pausar y conservar progreso") { requestCancel() }; body.addView(cancelButton)
        body.addView(label("Sin guardado opcional, el progreso solo vive en memoria. Una nueva búsqueda sustituye la sesión en pantalla.", 13))
        rememberCheckpoint = CheckBox(this).apply {
            text = "Guardar último checkpoint cifrado en este teléfono (opcional)"; setTextColor(Color.rgb(226, 237, 232)); isChecked = false
        }; body.addView(rememberCheckpoint)
        body.addView(label("Guarda metadatos, no cuerpos de archivos. Un checkpoint reemplaza al anterior; caduca a los 7 días al intentar restaurarlo. Vuelve a elegir la misma USB al restaurar.", 13))
        restoreCheckpointButton = button("Restaurar checkpoint y continuar") { startScan(false, restore = true) }; body.addView(restoreCheckpointButton)
        eraseCheckpointButton = button("Borrar checkpoint guardado") { eraseCheckpoint() }; body.addView(eraseCheckpointButton)
        body.addView(label("3. Catálogo de metadatos", 18, true))
        body.addView(label("Busca de nuevo entre los archivos ya vistos sin recorrer la USB. El catálogo puede estar incompleto.", 13))
        exactCatalogName = CheckBox(this).apply { text = "Nombre exacto (solo modo personalizado)"; setTextColor(Color.rgb(226, 237, 232)) }; body.addView(exactCatalogName)
        queryCatalogButton = button("Buscar en catálogo local") { queryCatalog() }; body.addView(queryCatalogButton)
        val pages = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        previousPageButton = button("Anterior") { lastCatalogQuery?.let { queryCatalog(it.copy(offset = maxOf(0, it.offset - it.limit))) } }
        nextPageButton = button("Siguiente") { lastCatalogPage?.nextOffset?.let { offset -> lastCatalogQuery?.let { queryCatalog(it.copy(offset = offset)) } } }
        pages.addView(previousPageButton, LinearLayout.LayoutParams(0, -2, 1f)); pages.addView(nextPageButton, LinearLayout.LayoutParams(0, -2, 1f)); body.addView(pages)
        rememberCatalog = CheckBox(this).apply {
            text = "Guardar catálogo cifrado después de cada pasada (opcional)"; setTextColor(Color.rgb(226, 237, 232)); isChecked = false
        }; body.addView(rememberCatalog)
        body.addView(label("Catálogo guardado independiente del checkpoint. Una copia, caducidad de 7 días al restaurar. Solo nombres, IDs, ubicaciones relativas y tamaños; sin cuerpos de archivos.", 13))
        restoreCatalogButton = button("Cargar catálogo cifrado") { restoreCatalog() }; body.addView(restoreCatalogButton)
        eraseCatalogButton = button("Borrar catálogo guardado") { eraseCatalog() }; body.addView(eraseCatalogButton)
        clearButton = button("Limpiar resultados y quitar origen") { reset() }; body.addView(clearButton)
        status = label("Esperando autorización local.", 16, true); body.addView(status)
        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; body.addView(results)
        syncButtons()
    }
    private fun dp(n: Int): Int = (n * resources.displayMetrics.density).toInt()
    private fun label(text: String, size: Int, bold: Boolean = false, color: Int = Color.rgb(226, 237, 232)) = TextView(this).apply {
        this.text = text; textSize = size.toFloat(); setTextColor(color); setPadding(0, dp(7), 0, dp(7))
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    private fun button(text: String, click: () -> Unit) = Button(this).apply { this.text = text; setOnClickListener { click() } }
    private fun field(hint: String, len: Int) = EditText(this).apply {
        this.hint = hint; setSingleLine(); filters = arrayOf(android.text.InputFilter.LengthFilter(len))
        setTextColor(Color.WHITE); setHintTextColor(Color.rgb(170, 195, 185)); setBackgroundColor(Color.rgb(28, 45, 49)); setPadding(dp(10), dp(12), dp(10), dp(12))
    }
    private fun syncButtons() {
        selectButton.isEnabled = !running; scanButton.isEnabled = !running && source != null
        resumeButton.isEnabled = !running && source != null && resumable && session != null
        restoreCheckpointButton.isEnabled = !running && source != null; eraseCheckpointButton.isEnabled = !running
        rememberCheckpoint.isEnabled = !running
        rememberCatalog.isEnabled = !running; exactCatalogName.isEnabled = !running
        queryCatalogButton.isEnabled = !running && catalog != null && source != null
        restoreCatalogButton.isEnabled = !running && source != null; eraseCatalogButton.isEnabled = !running
        previousPageButton.isEnabled = !running && (lastCatalogQuery?.offset ?: 0) > 0
        nextPageButton.isEnabled = !running && lastCatalogPage?.nextOffset != null
        cancelButton.isEnabled = running && cancel != null; clearButton.isEnabled = !running; mode.isEnabled = !running; term.isEnabled = !running; extent.isEnabled = !running
    }
    private fun selectSource() {
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                // No permiso persistente: esta primera versión requiere seleccionar por sesión.
            }, requestCode)
        } catch (_: Exception) { status.text = "Selector no disponible. Comprueba el soporte de archivos de Android." }
    }
    @Deprecated("Activity result API nativa: sin dependencia adicional en esta prueba de hardware")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != this.requestCode || resultCode != RESULT_OK) return
        val returned = data ?: return
        val uri = returned.data ?: return
        if (uri.scheme != "content" || !DocumentsContract.isTreeUri(uri) || (returned.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0) {
            status.text = "No se recibió autorización de lectura válida."; return
        }
        val sameScope = source == uri
        if (!sameScope) { session = null; resumable = false; clearCatalogMemory(); results.removeAllViews() }
        source = uri; sourceLabel.text = "Carpeta autorizada para esta sesión"
        status.text = if (sameScope && resumable) "Origen seleccionado de nuevo. Confirma que corresponde a la misma USB antes de reanudar." else "Lista para buscar."
        syncButtons()
    }
    private fun startScan(resume: Boolean, restore: Boolean = false) {
        val uri = source ?: return
        if (running) return
        val previous = if (resume && resumable) session else null
        if (resume && previous == null) return
        val preset = when (mode.selectedItemPosition) { 0 -> Preset.GITHUB_BACKUP; 1 -> Preset.CUSTOM; else -> Preset.ALL_FILES }
        val request = if (previous != null || restore) null else try { ScanRequest(preset, term.text.toString(), extent.text.toString()) } catch (_: IllegalArgumentException) {
            status.text = "Introduce un nombre o una extensión válida para la búsqueda personalizada."; return
        }
        // Restaurar es una acción explícita, pero guardar nuevas pasadas sigue siendo opt-in.
        val saveRequested = rememberCheckpoint.isChecked
        val saveCatalogRequested = rememberCatalog.isChecked
        val flag = AtomicBoolean(false); val token = CancellationSignal(); cancel = flag; signal = token
        if (previous == null && !restore) { session = null; resumable = false; results.removeAllViews() }
        running = true; syncButtons(); status.text = "Escaneando metadatos… Mantén la app abierta."
        executor.execute {
            val (activeSession, result, checkpointNotice) = try {
                val adapter = SafSource(contentResolver, uri, token)
                var lastUpdate = 0L
                val active = if (restore) {
                    checkpointStore.restore(adapter) ?: throw IllegalStateException("No checkpoint")
                } else previous ?: ScanEngine().newSession(adapter, requireNotNull(request))
                val scanResult = active.run(adapter, { flag.get() }) { p ->
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastUpdate >= 250) {
                        lastUpdate = now
                        runOnUiThread { if (!isDestroyed && running && !flag.get()) status.text = describe(p) }
                    }
                }
                val notice = if (saveRequested) {
                    try {
                        if (scanResult.canResume) { checkpointStore.save(active); "Checkpoint cifrado confirmado en el teléfono." }
                        else { checkpointStore.clear(); "Sesión finalizada; checkpoint anterior eliminado." }
                    } catch (_: Exception) { "No fue posible actualizar el checkpoint. La sesión actual sigue en memoria." }
                } else if (restore) "No se guardó el nuevo progreso: activa el guardado opcional si lo deseas." else ""
                val catalogNotice = if (saveCatalogRequested) {
                    if (runCatching { catalogStore.save(active.catalog) }.isSuccess) "Catálogo cifrado guardado."
                    else "No se pudo guardar el catálogo; sigue disponible en memoria."
                } else ""
                Triple(active, scanResult, listOf(notice, catalogNotice).filter { it.isNotEmpty() }.joinToString("\n"))
            } catch (_: Exception) {
                runOnUiThread { if (!isDestroyed) { running = false; signal = null; cancel = null; status.text = if (restore) "No se pudo restaurar: verifica la misma carpeta USB, caducidad y clave del dispositivo. Puedes iniciar una nueva búsqueda o borrar el checkpoint." else "No se pudo acceder al origen. Reconecta la USB y selecciona otra vez la carpeta."; syncButtons() } }; return@execute
            }
            runOnUiThread { if (!isDestroyed) { session = activeSession; resumable = result.canResume; catalog = activeSession.catalog; lastCatalogQuery = null; lastCatalogPage = null; render(result); if (checkpointNotice.isNotEmpty()) status.append("\n$checkpointNotice") } }
        }
    }
    private fun describe(p: ScanProgress) = "Vistos: ${p.visited} · Carpetas: ${p.directories}\nCoincidencias: ${p.matched} · Omitidos: ${p.skipped}\nCarpetas pendientes: ${p.pendingDirectories} · Filas consultadas: ${p.examinedRows}"
    private fun render(result: ScanResult) {
        running = false; signal = null; cancel = null; syncButtons()
        val title = when (result.status) { Status.COMPLETE -> "Escaneo terminado"; Status.PARTIAL -> "Escaneo parcial — revisar advertencias"; Status.CANCELLED -> "Escaneo pausado por ti — resultados parciales"; Status.PAUSED -> "Lote terminado — puedes reanudar" }
        status.text = title + "\n" + describe(result.progress) +
            (if (result.flags.isEmpty()) "" else "\nAvisos: ${result.flags.joinToString()}") +
            (if (result.canResume) "\nReanuda después de verificar que la USB sigue siendo la misma." else "") +
            (if (result.resumed) "\nLa unidad pudo cambiar entre pasadas; no es una instantánea." else "") +
            (if (result.omittedResults > 0) "\nSe muestran ${result.findings.size} resultados; ${result.omittedResults} no mostrados." else "")
        results.removeAllViews()
        if (result.findings.isEmpty()) results.addView(label("No hay coincidencias visibles. Una búsqueda incompleta no descarta archivos.", 15))
        for (finding in result.findings) {
            val name = readable(finding.name); val location = readable(finding.relativeLocation)
            results.addView(label(name, 17, true, Color.rgb(99, 234, 168)))
            results.addView(label("Ubicación relativa: $location\n${finding.reason}" + (finding.size?.let { "\n$it bytes" } ?: ""), 14))
        }
    }
    private fun clearCatalogMemory() { catalog = null; lastCatalogQuery = null; lastCatalogPage = null }
    private fun queryCatalog(pageQuery: CatalogQuery? = null) {
        val index = catalog ?: return
        if (running) return
        val query = pageQuery ?: try {
            val preset = when (mode.selectedItemPosition) { 0 -> Preset.GITHUB_BACKUP; 1 -> Preset.CUSTOM; else -> Preset.ALL_FILES }
            CatalogQuery(ScanRequest(preset, term.text.toString(), extent.text.toString()),
                exactName = preset == Preset.CUSTOM && exactCatalogName.isChecked)
        } catch (_: IllegalArgumentException) {
            status.text = "Revisa el filtro: el modo personalizado necesita nombre o extensión; nombre exacto necesita un nombre."; return
        }
        running = true; syncButtons(); status.text = "Consultando el catálogo en memoria…"
        executor.execute {
            val page = runCatching { index.query(query) }.getOrNull()
            runOnUiThread { if (!isDestroyed) {
                running = false
                if (page == null) { status.text = "No fue posible consultar el catálogo."; syncButtons() }
                else {
                    lastCatalogQuery = query; lastCatalogPage = page
                    renderCatalogPage(page); syncButtons()
                }
            } }
        }
    }
    private fun renderCatalogPage(page: CatalogPage) {
        val range = if (page.results.isEmpty()) "0" else "${page.offset + 1}–${page.offset + page.results.size}"
        status.text = "Catálogo local · ${page.indexedFiles} archivos indexados\n" +
            "Coincidencias: ${page.total} · Mostrando $range\n" +
            (if (page.completeCoverage) "Recorrido completo según los metadatos observados." else "Cobertura parcial: no descarta archivos fuera del catálogo.") +
            "\nNo es una instantánea; el origen pudo cambiar." +
            (if (page.excluded > 0) "\nExcluidos por presupuesto: ${page.excluded}" else "") +
            (if (page.coverageFlags.isEmpty()) "" else "\nAvisos: ${page.coverageFlags.joinToString()}")
        results.removeAllViews()
        if (page.results.isEmpty()) results.addView(label("Sin coincidencias en el catálogo.", 15))
        for (finding in page.results) {
            results.addView(label(readable(finding.name), 17, true, Color.rgb(99, 234, 168)))
            results.addView(label("Ubicación relativa: ${readable(finding.relativeLocation)}\n${finding.reason}" + (finding.size?.let { "\n$it bytes" } ?: ""), 14))
        }
    }
    private fun restoreCatalog() {
        val uri = source ?: return
        if (running) return
        running = true; syncButtons(); status.text = "Cargando catálogo local cifrado…"
        executor.execute {
            val loaded = runCatching { catalogStore.restore(SafSource(contentResolver, uri, CancellationSignal())) }.getOrNull()
            runOnUiThread { if (!isDestroyed) {
                running = false
                if (loaded == null) status.text = "No se pudo cargar: verifica el mismo árbol autorizado, la caducidad y la clave del teléfono."
                else { catalog = loaded; lastCatalogQuery = null; lastCatalogPage = null; results.removeAllViews(); status.text = "Catálogo cargado. Elige un filtro y pulsa Buscar en catálogo local." }
                syncButtons()
            } }
        }
    }
    private fun eraseCatalog() {
        if (running) return
        running = true; syncButtons(); status.text = "Borrando catálogo guardado…"
        executor.execute {
            val ok = runCatching { catalogStore.clear() }.isSuccess
            runOnUiThread { if (!isDestroyed) {
                running = false; rememberCatalog.isChecked = false; syncButtons()
                status.text = if (ok) "Catálogo guardado y clave eliminados; la copia en RAM se mantiene hasta limpiar resultados." else "No se pudo confirmar el borrado."
            } }
        }
    }
    private fun readable(s: String) = s.map { if (it.isISOControl() || Character.getType(it).toInt() == Character.FORMAT.toInt()) '�' else it }.joinToString("")
    private fun requestCancel() {
        cancel?.set(true); cancelButton.isEnabled = false; status.text = "Cancelando…"
        cancelProviderAsync()
    }
    private fun cancelProviderAsync() {
        val token = signal ?: return
        // No ejecutar Binder/cancelación del proveedor en el hilo de interfaz.
        cancellationExecutor.execute { runCatching { token.cancel() } }
    }
    private fun eraseCheckpoint() {
        if (running) return
        running = true; syncButtons(); cancelButton.isEnabled = false; status.text = "Borrando checkpoint local…"
        executor.execute {
            val ok = runCatching { checkpointStore.clear() }.isSuccess
            runOnUiThread { if (!isDestroyed) {
                running = false; rememberCheckpoint.isChecked = false; syncButtons()
                status.text = if (ok) "Checkpoint guardado y clave eliminados. El progreso en memoria, si existe, no se altera." else "No se pudo confirmar el borrado. Inténtalo nuevamente."
            } }
        }
    }
    private fun reset() {
        source = null; session = null; resumable = false; clearCatalogMemory(); results.removeAllViews(); sourceLabel.text = "Sin carpeta seleccionada"; status.text = "Resultados locales eliminados de la pantalla."; syncButtons()
    }
    override fun onDestroy() {
        cancel?.set(true); cancelProviderAsync(); executor.shutdownNow(); cancellationExecutor.shutdown(); session = null; clearCatalogMemory(); super.onDestroy()
    }
}
