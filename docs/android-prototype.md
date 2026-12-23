# Prototipo local Android — primera validación de hardware

Estado: código de prototipo, **compilación CI exitosa**, sin validación física. No es una APK de producción ni una release estable.

APK de debug y reporte unitario: [GitHub Actions — ejecución exitosa #2](https://github.com/iyarigomez88-byte/Usb/actions/runs/51300564403). En Artifacts, descargar usb-c-bridge-debug (ZIP) y extraer app-debug.apk. El artefacto es temporal; GitHub indica vencimiento el 23 de marzo de 2027. Build del commit 2c2994a1a81f396e3e1222207c464ccc69b742de.

## Uso esperado

1. Conectar USB mediante OTG, confirmar que Android la reconoce. No formatear ni conceder permisos amplios para resolver problemas de compatibilidad.
2. Abrir USB-C Bridge, pulsar **Seleccionar carpeta USB** y seleccionar un árbol accesible en el selector del sistema. Solo se utiliza el permiso de lectura de la sesión; no se guarda el URI ni el índice en disco.
3. Elegir búsqueda de respaldos GitHub, filtros de nombre/extensión o listado. Iniciar el escaneo y mantener la app visible.
4. Consultar coincidencias por ubicación relativa. No se comprueba la validez de credenciales. No se leen los bytes de los archivos. Los resultados se muestran en la UI local con capturas bloqueadas; revisar el original con el explorador propio de Android.
5. El botón de cancelar conserva coincidencias parciales visibles. Si la USB se desconecta, reconectar y volver a seleccionar. Quitar origen borra la vista y la referencia de la app, no revoca un permiso temporal del sistema antes de que finalice la sesión.

## Compilación

Con JDK 17, Gradle 8.13, SDK Android API 36 y Build Tools 35.0.0 instalados:

    cd android
    gradle --no-daemon :core-domain:test :app:assembleDebug

El debug APK se genera en `android/app/build/outputs/apk/debug/app-debug.apk`. Para el primer prototipo no hay Gradle wrapper binario; CI configura una versión exacta de Gradle. El APK de CI, si la ejecución resulta satisfactoria, aparece en los artefactos de GitHub Actions. No descargar ni instalar APK de orígenes desconocidos; comprobar el workflow y commit antes de instalar un build de prueba. La firma debug no es una firma de publicación.

## Decisiones y limitaciones

- API local Kotlin independiente del framework Android. `ReadOnlySource` y `ScanEngine` son el primer contrato de dominio; no hay REST/MCP todavía.
- Views nativas en esta fase G0 en vez de Compose, para reducir dependencias mientras se prueba el acceso SAF. Compose y Room son evolución planificada.
- No se solicitan permisos de red, almacenamiento general ni escritura; se consultan exclusivamente columnas del proveedor SAF.
- Límite inicial: 200 000 entradas vistas, 10 000 carpetas, profundidad 100, 200 coincidencias mostradas. Los resultados pueden ser parciales. El prototipo mantiene cola/IDs en memoria con límites, **no** implementa reanudación persistente, indexación SQLite ni lectura de comprimidos. Rotación o cierre puede cancelar el trabajo.
- El escaneo es de nombres/metadatos; un archivo genérico o comprimido puede no aparecer en el preset GitHub. Usar búsqueda personalizada para extensiones de interés.
- La compatibilidad FAT32/exFAT/NTFS depende del proveedor Android/dispositivo; no se intenta montar o alterar la USB.
- Criterios de validación física: selección real de carpeta OTG, revocación, desconexión, cancelación, cambio de origen, comparación de resultados con fixture y verificación de que no hubo escrituras.

Ver [roadmap](../ROADMAP.md). G0/G1 permanecen pendientes hasta pruebas reales, aunque la compilación y pruebas de dominio de referencia han pasado.
