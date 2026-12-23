# USB-C Bridge — Comparativa de referencias y decisiones de integración

Objetivo: estudiar enfoques públicos, no copiar código ni interfaces ajenas. El progreso corresponde a una revisión de arquitectura y documentación de los proyectos; no se afirma haberlos instalado o medido en hardware.

| Referencia | Patrón o capacidad documentada | Decisión USB-C Bridge |
|---|---|---|
| [Android storage-samples / ActionOpenDocumentTree](https://github.com/android/storage-samples/tree/main/ActionOpenDocumentTree) | Selector SAF y árbol elegido por la persona | Adoptar SAF, limitar lectura al árbol y no solicitar permiso general |
| [Material Files](https://github.com/zhanghai/MaterialFiles) | Gestor con navegación, archivos comprimidos, NAS y soporte de root | Inspiración conceptual para separar adaptadores y navegación; no integrar root, NAS o su UI |
| [libaums](https://github.com/magnusja/libaums) | Biblioteca USB mass-storage con FAT32 documentado | Alternativa de investigación si SAF no funciona en hardware concreto; no añadir aún acceso USB raw ni escritura |
| [Android SQLite](https://developer.android.com/training/data-storage/sqlite) | Persistencia privada, SQLiteOpenHelper y recomendación de Room | SQLiteOpenHelper para una tabla de generación y bloques del checkpoint; Room/indexación consultable después |
| [Android Keystore](https://developer.android.com/privacy-and-security/keystore) y [KeyGenParameterSpec](https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec.Builder) | Claves gestionadas por dispositivo, IV aleatorio | AES-256-GCM autenticado por bloque, clave Keystore, consentimiento local y borrado explícito |
| [Android WorkManager long-running](https://developer.android.com/develop/background-work/background-tasks/persistent/how-to/long-running) | Trabajos reanudables y restricciones de cuota | Aplazado hasta G0/G1; pases acotados e iniciados por la persona primero |

No se copiaron fuentes de terceros ni se agregaron dependencias externas en esta revisión. Si una incorporación futura usa código externo, verificar licencia, versión y obligaciones antes de publicarla.

## Contrato del checkpoint v1

- Una sesión opt-in, sin persistir autorizaciones SAF. Para restaurar se exige elegir el mismo URI de árbol y root ID.
- Formato binario versionado y acotado; cola, identidades, contadores, reglas de búsqueda y resultados limitados, exclusivamente metadatos.
- SQLite guarda una generación y filas de 128 KiB de ciphertext; máximo 512 bloques. AES-GCM con IV del proveedor y AAD que vincula generación y ordinal. Una transacción reemplaza todos los bloques y su manifest. Nunca escribir el formato en claro a disco.
- Comparación de alcance después de autenticar, antes de consultar el proveedor. Relectura de carpeta incompleta y deduplicación. No hay snapshot físico ni identidad infalible de dispositivo.
- Se guarda al fin de una pasada reanudable. Una interrupción durante una pasada puede perder ese trabajo; el último checkpoint confirmado se conserva si la transacción no se completó.
- Caducidad al intentar restaurar, siete días. Botón de borrado elimina clave/base; no se promete borrado seguro físico. No se persiste contenido de archivos, ni contraseñas/códigos leídos de sus cuerpos.
- La clave se administra en Android Keystore; la app no realiza backup ni solicita Internet. Un sistema comprometido queda fuera de garantía.
- El checkpoint es una infraestructura de reanudación, **no** una tabla FTS ni un índice de metadatos consultable. El índice cifrado y la API de consultas seguirán su propia ADR.

## Verificación

JVM: roundtrip de formato con nueva sesión, corpus de 100 000 nombres sintéticos, alteración ciphertext, ordinal/generación erróneos, truncación y versión incompatible. Pruebas de dominio y compilación Android pasaron en [CI #4](https://github.com/iyarigomez88-byte/Usb/actions/runs/51305653925). Estas pruebas no sustituyen SQLite/Keystore de Android.

Hardware/emulador pendiente:

1. Guardar una pasada parcial de la USB de fixtures. Cerrar el proceso y reabrir la app; sin seleccionar árbol no se puede restaurar.
2. Seleccionar otro árbol: restauración rechazada sin consultas a sus archivos. Volver al árbol original: reanudar sin duplicar candidatos.
3. Desconectar durante pasada y reiniciar durante la escritura; comparar el resultado con el último checkpoint confirmado.
4. Verificar en dispositivo que la tabla y journaling contienen ciphertext, que la clave no es exportable y no se contienen nombres en texto plano. Solo fixtures sintéticos.
5. Probar pérdida de clave, caducidad, espacio insuficiente y eliminación desde UI. Fallar cerrado, sin perder el índice en RAM si no se puede guardar.
6. Medir PSS, tamaño de base, duración de guardado/restauración y batería. No se promete un rendimiento hasta disponer de mediciones.
7. Confirmar que el APK no tiene permisos de red, que las operaciones de la app nunca escriben en el origen y que la UI no informa totalidad en casos parciales.

Gate G2 sigue abierto hasta completar índice, pruebas de proceso/hardware y mediciones.
