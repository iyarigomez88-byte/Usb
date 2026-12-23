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
    private lateinit var selectButton: Button
    private lateinit var scanButton: Button
    private lateinit var cancelButton: Button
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
        scanButton = button("Iniciar escaneo") { startScan() }; body.addView(scanButton)
        cancelButton = button("Cancelar búsqueda") { requestCancel() }; body.addView(cancelButton)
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
        cancelButton.isEnabled = running; clearButton.isEnabled = !running; mode.isEnabled = !running; term.isEnabled = !running; extent.isEnabled = !running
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
        source = uri; results.removeAllViews(); sourceLabel.text = "Carpeta autorizada para esta sesión"; status.text = "Lista para buscar."
        syncButtons()
    }
    private fun startScan() {
        val uri = source ?: return
        if (running) return
        val preset = when (mode.selectedItemPosition) { 0 -> Preset.GITHUB_BACKUP; 1 -> Preset.CUSTOM; else -> Preset.ALL_FILES }
        val request = try { ScanRequest(preset, term.text.toString(), extent.text.toString()) } catch (_: IllegalArgumentException) {
            status.text = "Introduce un nombre o una extensión para la búsqueda personalizada."; return
        }
        val flag = AtomicBoolean(false); val token = CancellationSignal(); cancel = flag; signal = token
        running = true; syncButtons(); results.removeAllViews(); status.text = "Escaneando metadatos… Mantén la app abierta."
        executor.execute {
            val result = try {
                val adapter = SafSource(contentResolver, uri, token)
                var lastUpdate = 0L
                ScanEngine().scan(adapter, request, { flag.get() }) { p ->
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastUpdate >= 250) {
                        lastUpdate = now
                        runOnUiThread { if (!isDestroyed && running) status.text = describe(p) }
                    }
                }
            } catch (_: Exception) {
                runOnUiThread { if (!isDestroyed) { running = false; status.text = "No se pudo acceder al origen. Reconecta la USB y selecciona otra vez la carpeta."; syncButtons() } }; return@execute
            }
            runOnUiThread { if (!isDestroyed) render(result) }
        }
    }
    private fun describe(p: ScanProgress) = "Vistos: ${p.visited} · Carpetas: ${p.directories}\nCoincidencias: ${p.matched} · Omitidos: ${p.skipped}"
    private fun render(result: ScanResult) {
        running = false; signal = null; cancel = null; syncButtons()
        val title = when (result.status) { Status.COMPLETE -> "Escaneo terminado"; Status.PARTIAL -> "Escaneo parcial — revisar advertencias"; Status.CANCELLED -> "Escaneo cancelado — resultados parciales" }
        status.text = title + "\n" + describe(result.progress) +
            (if (result.flags.isEmpty()) "" else "\nAvisos: ${result.flags.joinToString()}") +
            (if (result.omittedResults > 0) "\nSe muestran ${result.findings.size} resultados; ${result.omittedResults} no mostrados." else "")
        results.removeAllViews()
        if (result.findings.isEmpty()) results.addView(label("No hay coincidencias visibles. Una búsqueda incompleta no descarta archivos.", 15))
        for (finding in result.findings) {
            val name = readable(finding.name); val location = readable(finding.relativeLocation)
            results.addView(label(name, 17, true, Color.rgb(99, 234, 168)))
            results.addView(label("Ubicación relativa: $location\n${finding.reason}" + (finding.size?.let { "\n$it bytes" } ?: ""), 14))
        }
    }
    private fun readable(s: String) = s.map { if (it.isISOControl() || Character.getType(it).toInt() == Character.FORMAT.toInt()) '�' else it }.joinToString("")
    private fun requestCancel() {
        cancel?.set(true); cancelButton.isEnabled = false; status.text = "Cancelando…"
        signal?.cancel()
    }
    private fun reset() {
        source = null; results.removeAllViews(); sourceLabel.text = "Sin carpeta seleccionada"; status.text = "Resultados locales eliminados de la pantalla."; syncButtons()
    }
    override fun onDestroy() {
        cancel?.set(true); signal?.cancel(); executor.shutdownNow(); super.onDestroy()
    }
}
