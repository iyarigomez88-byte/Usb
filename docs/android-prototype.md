# Prototipo local Android — primera validación de hardware

Estado: prototipo v0.4.1-dev (protección estricta); con catálogo consultable y persistencia cifrada opcional; las etapas de pruebas JVM, manifiesto offline, compilación y publicación del APK de debug pasaron en [GitHub Actions #5](https://github.com/iyarigomez88-byte/Usb/actions/runs/51307985738). Validación física pendiente. No es una APK de producción ni una release estable.

APK actual v0.4.1-dev: [GitHub Actions #6](https://github.com/iyarigomez88-byte/Usb/actions/runs/51311552104), artefacto usb-c-bridge-debug. Etapas de pruebas, auditoría y compilación exitosas; commit 914fa683c2fcc8be84d86983f74399c3fd35db0d. No es una versión de producción.

APK anterior v0.4.0-dev: [GitHub Actions #5](https://github.com/iyarigomez88-byte/Usb/actions/runs/51307985738). Descargar usb-c-bridge-debug, extraer app-debug.apk. Artefacto del commit aade389a0074889436a59737e6f65fe40b35cce9, disponible hasta el 23 de marzo de 2027 según GitHub.

APK de referencia anterior v0.3.0-dev y reporte unitario: [GitHub Actions #4](https://github.com/iyarigomez88-byte/Usb/actions/runs/51305653925). Descargar usb-c-bridge-debug y extraer app-debug.apk. Build del commit 589ea9d104fd12849fded851c34f864e3b49bd29, artefacto temporal hasta el 23 de marzo de 2027 según GitHub.

APK de debug anterior v0.2.0-dev y reporte unitario: [GitHub Actions #3](https://github.com/iyarigomez88-byte/Usb/actions/runs/51303262145). Descargar usb-c-bridge-debug y extraer app-debug.apk. Artefacto temporal (vencimiento indicado por GitHub: 23 de marzo de 2027). Build ea520142ff015a3a2d86ee9ed23a373de2599775.

APK de debug de la revisión anterior v0.1 y reporte unitario: [GitHub Actions — ejecución exitosa #2](https://github.com/iyarigomez88-byte/Usb/actions/runs/51300564403). En Artifacts, descargar usb-c-bridge-debug (ZIP) y extraer app-debug.apk. El artefacto es temporal; GitHub indica vencimiento el 23 de marzo de 2027. Build del commit 2c2994a1a81f396e3e1222207c464ccc69b742de.

## Protección estricta v0.4.1

Antes de usar la unidad original, prueba una unidad prescindible. El origen queda bloqueado si no se confirma volumen extraíble del proveedor del sistema y grants sin escritura. Los avisos de formateo/reparación del sistema se deben cancelar; no son funciones de la app. Eliminar copias locales requiere escribir BORRAR. Al completar una sesión, no se elimina automáticamente un checkpoint anterior. [Detalles y limitaciones](read-only-safety.md).

## Uso esperado

1. Conectar USB mediante OTG, confirmar que Android la reconoce. No formatear ni conceder permisos amplios para resolver problemas de compatibilidad.
2. Abrir USB-C Bridge, pulsar **Seleccionar carpeta USB** y seleccionar un árbol accesible en el selector del sistema. Solo se utiliza el permiso de lectura de la sesión. Por defecto no se guarda el URI ni el índice en disco.
3. Elegir búsqueda de respaldos GitHub, filtros de nombre/extensión o listado. Iniciar el escaneo y mantener la app visible.
4. Consultar coincidencias por ubicación relativa. No se comprueba la validez de credenciales. No se leen los bytes de los archivos. Los resultados se muestran en la UI local con capturas bloqueadas; revisar el original con el explorador propio de Android.
5. **Pausar y conservar progreso** y **Reanudar búsqueda anterior** mantienen la sesión en RAM mientras vive la pantalla. Ante desconexión, reconecta la misma USB, selecciona exactamente el mismo árbol y reanuda. Cambiar de origen o iniciar otra búsqueda elimina la sesión anterior. Quitar origen borra la vista y referencia de la app; no revoca el permiso temporal antes de finalizar la sesión. No se puede garantizar que el medio no haya cambiado entre pasadas.
6. Si eliges **Guardar último checkpoint cifrado**, se guarda el progreso de una pasada parcial en SQLite privado del teléfono. Tras cerrar la aplicación, selecciona exactamente el mismo árbol USB y pulsa **Restaurar checkpoint y continuar**. Activa el guardado para actualizar las siguientes pasadas. El checkpoint anterior se reemplaza al confirmar una nueva transacción; al finalizar una búsqueda con el guardado activo se conserva el checkpoint anterior, que puede borrarse explícitamente con confirmación.

7. Después de una pasada, cambia los filtros y pulsa **Buscar en catálogo local**. Activa nombre exacto en modo personalizado si necesitas igualdad. Usa Anterior / Siguiente para navegar por páginas de 50. No se repite el recorrido de la USB; el total se refiere a archivos ya catalogados, no a toda la unidad.
8. Para conservar el catálogo entre sesiones, marca **Guardar catálogo cifrado después de cada pasada** antes del escaneo. Tras reiniciar, selecciona el mismo árbol y pulsa **Cargar catálogo cifrado**. El checkpoint y catálogo se borran por separado; limpiar resultados elimina sus referencias RAM, no sus copias guardadas. La carga solo verifica identidad del árbol, no la frescura de los archivos.

## Compilación

Con JDK 17, Gradle 8.13, SDK Android API 36 y Build Tools 35.0.0 instalados:

    cd android
    gradle --no-daemon :core-domain:test :app:assembleDebug

El debug APK se genera en `android/app/build/outputs/apk/debug/app-debug.apk`. Para el primer prototipo no hay Gradle wrapper binario; CI configura una versión exacta de Gradle. El APK de CI, si la ejecución resulta satisfactoria, aparece en los artefactos de GitHub Actions. No descargar ni instalar APK de orígenes desconocidos; comprobar el workflow y commit antes de instalar un build de prueba. La firma debug no es una firma de publicación.

## Decisiones y limitaciones

- API local Kotlin independiente del framework Android. `ReadOnlySource` y `ScanEngine` son el primer contrato de dominio; no hay REST/MCP todavía.
- Views nativas en esta fase G0 en vez de Compose, para reducir dependencias mientras se prueba el acceso SAF. Compose y Room son evolución planificada.
- No se solicitan permisos de red, almacenamiento general ni escritura; se consultan exclusivamente columnas del proveedor SAF.
- Límites: 200 000 IDs nuevos, 10 000 carpetas, profundidad 100, 200 resultados visibles; una pasada admite 25 000 IDs nuevos y 400 000 filas del proveedor. El presupuesto de identidades es 8 millones de caracteres, con IDs individuales de hasta 1 024 caracteres; no equivale a un límite exacto de memoria. Las coincidencias de nombre exacto GitHub tienen prioridad. El motor etiqueta cobertura parcial, carga pendiente y límites superados.
- El prototipo mantiene cola/IDs en RAM y reanuda una carpeta incompleta, deduplicando. Con el guardado opcional añade checkpoints SQLite cifrados por bloques de 128 KiB, con presupuesto de formato de 64 MiB y clave generada en Android Keystore; se guardan solo tras pasar/pausar. Sin esa opción, rotación/cierre del proceso pierde la sesión. El borrado elimina clave y base, no promete sobrescritura de flash. La caducidad de siete días se evalúa al restaurar, sin servicio en segundo plano. v0.4 añade el catálogo de metadatos consultable; límite 100 000 archivos / 12 millones de caracteres; los archivos excluidos se cuentan y se avisa cobertura parcial. Persistencia en bloques cifrados con clave independiente y caducidad de siete días al restaurar. Checkpoint v2 incluye el catálogo y lee v1 con advertencia de cobertura. No usa Room/FTS ni promete latencia medida. La lectura de comprimidos sigue pendiente. La app no tiene acceso directo a Internet; elegir únicamente un proveedor local USB para búsquedas offline.
- Los avisos de datos nulos, IDs inconsistentes, alias, carga incompleta y límites se tratan como cobertura parcial, nunca como prueba de ausencia del archivo.
- El escaneo es de nombres/metadatos; un archivo genérico o comprimido puede no aparecer en el preset GitHub. Usar búsqueda personalizada para extensiones de interés.
- La compatibilidad FAT32/exFAT/NTFS depende del proveedor Android/dispositivo; no se intenta montar o alterar la USB.
- Criterios de validación física: selección real de carpeta OTG, revocación, desconexión, cancelación, cambio de origen, comparación de resultados con fixture y verificación de que no hubo escrituras.

Ver [roadmap](../ROADMAP.md). G0/G1/G2 permanecen pendientes hasta pruebas reales. La v0.3 compiló y ejecutó las pruebas de dominio en CI #4; realizar pruebas físicas de persistencia y cifrado.
