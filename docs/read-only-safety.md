# Protección estricta de almacenamiento — v0.4.1

**Objetivo:** un toque accidental en USB-C Bridge no puede activar ninguna función de escritura, reparación o formateo. La app no posee tales operaciones. Si no consigue comprobar el alcance de lectura, no escanea.

## Capas

1. Solo ACTION_OPEN_DOCUMENT_TREE por gesto visible, sin permisos generales ni persistentes.
2. El sistema puede entregar grants de lectura/escritura. Se revoca explícitamente el de escritura antes de consultar; se comprueban grants individuales en el árbol, documento y URI de hijos. No se prueba mediante una escritura real.
3. Solo se admite com.android.externalstorage.documents del sistema, con UUID asociado de forma inequívoca a un volumen extraíble montado, no primario ni emulado. Proveedores terceros/nube, almacenamiento interno, permisos dudosos y formatos no identificables se bloquean.
4. Se vuelve a comprobar volumen, alcance y grants antes de cada consulta SAF; los IDs retornados deben pertenecer al árbol elegido. No se abren streams: solo consulta de columnas de metadatos. No se usa API USB raw, root, shell, recuperación/borrado de archivos ni reparación de particiones.
5. Al quitar el origen, cambiarlo o destruir la actividad se intenta revocar su autorización; un fallo de revocación al cambiar bloquea la selección. No se reautoriza automáticamente.
6. Catálogo/checkpoint son copias cifradas privadas del teléfono, opt-in. Al finalizar no se elimina un checkpoint anterior automáticamente. Borrarlos requiere escribir BORRAR y pulsar confirmación, y nunca modifica la unidad.
7. CI verifica manifiesto fuente y APK compilado, operaciones prohibidas conocidas y tests de política. La auditoría estática es un guardarraíl, no una demostración formal de seguridad ni una auditoría de Android.

## Prueba física obligatoria (USB de prueba, NO original único)

- Primero usar una USB prescindible con archivos de prueba; conservar inventario y hashes desde otro equipo antes/después.
- Probar selección de interna, nube, medio extraíble, cambio de origen, permiso perdido y expulsión. Debe denegar si no puede demostrar solo lectura. No forzar compatibilidad ni permisos.
- Android puede mostrar sus propios avisos de administración del disco. Cancelar **Formatear, Reparar, Borrar o Configurar como almacenamiento interno**. La aplicación no controla ventanas del sistema ni otras apps.
- Probar con desconexión antes/durante la enumeración y verificar que no hay escrituras de la app. Comparar inventario y hashes.
- Si el original es irremplazable, usar un bloqueador físico de escritura compatible con el medio/OTG o trabajar sobre una copia verificada. No se garantiza que el SO o un proveedor defectuoso no escriban al montar. La detección de volumen extraíble no distingue por sí misma USB de SD; confirma visualmente el medio seleccionado. Algunos fabricantes/proveedores no podrán satisfacer esta política y quedarán bloqueados.

## Referencias oficiales

- [Android Intent: ACTION_OPEN_DOCUMENT_TREE](https://developer.android.com/reference/android/content/Intent#ACTION_OPEN_DOCUMENT_TREE)
- [Context: revokeUriPermission y checkUriPermission](https://developer.android.com/reference/android/content/Context)
- [StorageManager: getStorageVolumes](https://developer.android.com/reference/android/os/storage/StorageManager#getStorageVolumes())
- [StorageVolume](https://developer.android.com/reference/android/os/storage/StorageVolume)
