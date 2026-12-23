# 🐍 USB-C BRIDGE

> **El puente de confianza entre el almacenamiento físico y los agentes de inteligencia artificial.**

![Estado](https://img.shields.io/badge/estado-prototipo%20Android-orange)
![Android](https://img.shields.io/badge/plataforma-Android-3DDC84)
![Modo](https://img.shields.io/badge/arquitectura-offline--first-blue)
![Seguridad](https://img.shields.io/badge/acceso-solo%20lectura%20por%20defecto-purple)

**USB-C Bridge** es una propuesta de infraestructura modular para explorar, indexar y buscar archivos en almacenamiento autorizado de Android, incluyendo dispositivos USB OTG y otros proveedores de documentos compatibles. Su objetivo es transformar operaciones de exploración manual en tareas reproducibles que una persona —y, posteriormente, un agente autorizado— pueda solicitar con una interfaz de alto nivel.

El primer caso de uso es recuperar **la ubicación de respaldos propios** sin copiar unidades completas, sin enviar credenciales a la nube y sin exigir una computadora de escritorio.

> [!IMPORTANT]
> Estado real: prototipo Android local v0.4.0-dev con API Kotlin, fuente SAF, reanudación por lotes, catálogo de metadatos consultable y checkpoint/catálogo cifrados opcionales en SQLite. Las etapas de manifiesto offline, pruebas JVM, compilación de debug APK y publicación de artefactos v0.4 resultaron exitosas en [CI #5](https://github.com/iyarigomez88-byte/Usb/actions/runs/51307985738). No hay todavía validación física, servidor MCP operativo ni resultados de escaneo reales. Las funciones y métricas no implementadas siguen siendo objetivos de diseño. [Guía del prototipo](docs/android-prototype.md).

[Roadmap técnico y criterios de aceptación →](ROADMAP.md)

---

## Protección estricta v0.4.1

[CI #6](https://github.com/iyarigomez88-byte/Usb/actions/runs/51311552104): auditoría de código/manifiesto, pruebas JVM, compilación, inspección de permisos del APK y publicación del artefacto exitosas. Validación física pendiente.

La app revoca el grant de escritura antes de consultar, verifica solo lectura y restringe el origen a un volumen extraíble comprobado del proveedor de almacenamiento del sistema. Ante incertidumbre bloquea la operación. No hay función de formateo, reparación, escritura de archivos ni shell. Android controla sus propios avisos de montaje; no aceptarlos si son destructivos. [Política, riesgos residuales y pruebas físicas](docs/read-only-safety.md).

## 1. La visión

Una unidad de almacenamiento puede contener cientos de gigabytes y millones de entradas. Revisarlas manualmente desde una pantalla pequeña es lento, propenso a omisiones y difícil de reproducir. USB-C Bridge plantea separar **la ubicación física del dato** de **la interfaz lógica para encontrarlo**.

El agente solicita una intención: «localiza candidatos de respaldo de GitHub». El dispositivo interpreta una consulta acotada, comprueba permisos, ejecuta la búsqueda localmente y devuelve un resultado limitado. La persona inspecciona el archivo original en una interfaz local.

**No es un acceso universal a Android ni un administrador remoto del teléfono.** Es un broker de capacidades autorizadas, revocables, auditables y específicas.

### Principios

- **Local-first:** el producto esencial funciona sin Internet ni cuenta de IA.
- **Permission-first:** la persona selecciona el origen y el alcance antes de leerlo.
- **Read-only by design:** el motor no ofrece escritura, borrado, formateo, montaje privilegiado ni comandos arbitrarios.
- **Zero secret egress:** el objetivo de diseño es que los secretos no se incluyan en respuestas, telemetría, registros, informes compartibles ni llamadas remotas.
- **Modularidad:** Android, dominio, índice y transporte no dependen del mismo proveedor.
- **Evidence over promises:** la compatibilidad, el rendimiento y la seguridad se demuestran con pruebas antes de declarar soporte.
- **Recoverable by design:** desconexiones, cancelaciones y cambios de permisos no destruyen el progreso útil.

## 2. Alcance y límites

| Capacidad | MVP local | Evolución |
|---|---|---|
| Seleccionar directorio mediante SAF | Sí | Múltiples orígenes autorizados |
| Enumerar archivos y carpetas | Sí | Índice incremental |
| Buscar por nombre, extensión y metadatos | Sí | Consultas compuestas |
| Localizar archivos candidatos de recuperación | Sí, sin leer valores secretos | Clasificación local refinada |
| Inspeccionar índices de ZIP/TAR | No, fase de robustez | Formatos adicionales con límites |
| Consultar mediante agentes/MCP | No | Integración opcional con consentimiento |
| Copiar o modificar archivos originales | Fuera de alcance | Requiere diseño independiente |
| Recuperar archivos borrados, particiones o discos dañados | Fuera de alcance | No prometido |
| Iniciar sesión o recuperar una cuenta automáticamente | Fuera de alcance | El propietario usa los flujos oficiales |
| Escaneo invisible, acceso a otras apps o almacenamiento no autorizado | Prohibido | Prohibido |

Una coincidencia de nombre **no demuestra que el archivo contenga una credencial válida**. Una búsqueda incompleta tampoco demuestra que un respaldo no existe.

## 3. Arquitectura del sistema

~~~mermaid
flowchart TD
    U[Propietario del dispositivo] --> UI[Android UI / consentimiento]
    UI --> P[Policy Engine]
    P --> OR[Orquestador local]
    OR --> A[Adaptador SAF]
    A --> S[USB OTG / origen autorizado]
    OR --> I[Catálogo RAM / SQLite cifrado opcional]
    OR --> R[Clasificación / informes]
    R --> UI
    M[Agente autorizado] -. integración opcional .-> B[Bridge MCP autenticado]
    B --> G[Gateway de capacidades / filtrado]
    G --> P
    R --> G
~~~

**Frontera de confianza:** el gateway no posee acceso directo a la unidad ni expone el sistema de archivos completo. El motor local conserva el control de permisos y el filtrado de respuestas, incluso si la integración externa intenta pedir algo fuera de alcance.

### Componentes

| Módulo | Responsabilidad |
|---|---|
| Android UI | Selección de origen, progreso, filtros, estado de permisos y consentimiento |
| Source Adapter | Abstracción de documentos, identificadores opacos y streams |
| Policy Engine | Autoriza por origen, capacidad, sesión y finalidad |
| Scan Engine | Enumeración paginada o por lotes, cancellation tokens y checkpoints |
| Metadata Index | Persistencia, búsquedas y deduplicación por identidad del proveedor |
| Candidate Classifier | Clasificación determinista y explicable de nombres y extensiones |
| Archive Inspector | Listado acotado de entradas en contenedores, sin extracción masiva |
| Local Review | Revisión explícita de los originales, sin visor remoto de secretos |
| Report Sanitizer | Resúmenes con datos mínimos; ocultación de rutas sensibles |
| Audit Journal | Eventos de autorización y resultado, no contenido de documentos |
| Domain API | Casos de uso tipados, resultados, estados y autorización coherente |
| Agent Gateway | Adaptación HTTP opcional y traducción de solicitudes de alto nivel a capacidades permitidas |
| MCP Adapter | Transporte y contratos para clientes de agentes compatibles |

### Estructura propuesta del repositorio

~~~text
Usb/
├── README.md
├── ROADMAP.md
├── android/
│   ├── app/
│   ├── core-domain/       # API local y casos de uso
│   ├── storage-saf/
│   ├── scan-engine/
│   ├── data-index/
│   └── feature-search/
├── bridge/
│   ├── contracts/         # Schemas versionados y OpenAPI opcional
│   ├── policy/
│   └── mcp-server/
├── docs/
│   ├── adr/
│   ├── threat-model.md
│   └── compatibility.md
└── tests/
    ├── fixtures-synthetic/
    ├── contract/
    └── security/
~~~

La estructura es objetivo de implementación. No implica que esos directorios o componentes existan todavía.

## 4. Android: USB OTG sin privilegios especiales

Usaremos **Storage Access Framework (SAF)**, no rutas de montaje supuestas ni interfaces USB raw por defecto.

1. Android reconoce el dispositivo y lo presenta mediante un proveedor de documentos compatible.
2. La persona abre el selector del sistema con ACTION_OPEN_DOCUMENT_TREE.
3. Selecciona una carpeta que contenga sus archivos.
4. La aplicación solicita acceso de lectura y, donde se admita, conserva explícitamente el permiso de lectura persistente.
5. El motor usa ContentResolver y DocumentsContract para recorrer el árbol de documentos y consultar metadatos.
6. Se vuelven a validar permisos y disponibilidad al reanudar o reconectar.

**La USB puede no aparecer, el proveedor puede bloquear la raíz y el sistema de archivos puede no estar soportado por el teléfono.** Android moderno restringe ciertas ubicaciones. Si hay una carpeta accesible, se permite seleccionar esa carpeta; si no, se muestra un diagnóstico y se detiene la tarea. No se intenta eludir el selector, pedir root ni formatear la unidad.

### Compatibilidad inicial propuesta

- Android 8.0 (API 26) como minSdk provisional; Android 16 (API 36) como dispositivo objetivo prioritario de prueba.
- targetSdk, compileSdk, AGP, JDK y versiones de dependencias se fijarán en el primer build reproducible.
- FAT32/exFAT como candidatos de prueba, NTFS y otros formatos sujetos a soporte del fabricante/proveedor.
- Modelos con y sin soporte OTG, adaptadores y unidades que requieren alimentación adicional.
- Pruebas físicas separadas del emulador: un emulador no valida negociación USB, estabilidad eléctrica ni el proveedor de archivos de un teléfono.

No se promete que una memoria extraíble de capacidad comercial específica funcione en todos los modelos.

## 5. Motor de indexación: rendimiento sin copiar toda la unidad

El cuello de botella puede ser la enumeración de metadatos y las transacciones Binder del proveedor, no el ancho de banda USB.

### Implementación actual v0.4

- Cada archivo observado aporta metadatos al catálogo, sea o no coincidencia de la búsqueda inicial. La API Kotlin `MetadataCatalog.query(CatalogQuery)` permite consultas independientes de SAF: nombre exacto normalizado NFC/case-insensitive, extensión simple indexada, nombre parcial y extensión compuesta mediante iteración local; el preset GitHub prioriza la coincidencia exacta.
- Páginas de 50 resultados en UI (API 1–200), total de coincidencias, archivos catalogados, exclusiones y cobertura. Límites: 100 000 archivos y 12 millones de caracteres de metadatos; no es un límite exacto de RAM. Si se supera el presupuesto, la cobertura se marca parcial. El catálogo no abre documentos ni lee bytes de archivos.
- Guardado local voluntario independiente del checkpoint, en bloques AES-GCM almacenados en SQLite, con una clave Android Keystore separada. No se usa un índice SQL/FTS sobre los nombres en claro. Carga del catálogo reconstruye mapas en RAM; requiere elegir de nuevo el mismo árbol. Caducidad de siete días comprobada al restaurar, borrado explícito, sin sincronización ni red.
- Checkpoint v2 incluye catálogo parcial; el lector admite v1 y avisa que archivos ya vistos en una sesión antigua no forman parte del catálogo hasta un nuevo escaneo. No garantiza frescura ni una instantánea consistente. Room/FTS, actualización incremental de subárboles y mediciones de RAM/latencia aún son trabajo futuro.

### Pipeline objetivo

~~~mermaid
flowchart LR
    A[Origen autorizado] --> B[Enumerar metadatos]
    B --> C[Normalizar]
    C --> D[Filtrar]
    D --> E[Clasificar]
    E --> F[Persistir lotes]
    F --> G[Resultados / estado]
    F --> H[Checkpoint]
~~~

- Iteración mediante cola persistente o cursor; evitar recursión no acotada y guardar millones de objetos en RAM.
- Usar consultas de columnas mínimas a DocumentsContract cuando el proveedor las soporte; DocumentFile como opción de implementación inicial, con benchmark comparativo.
- Lotes de escritura transaccional, índices SQL y paginación. Sin leer los bytes de todos los archivos.
- Identificadores de documento opacos: nunca transformar un content URI en una ruta física asumida.
- Identidad por origen/permiso y documento; no confiar en un nombre, ruta, tamaño o fecha como identificador universal.
- Deduplicar visitas, manejar ciclos o respuestas repetidas del proveedor y aplicar un presupuesto de directorios y entradas.
- Checkpoints transaccionales y reanudación idempotente. Cambios del dispositivo durante un escaneo se reportan como posible inconsistencia, no como snapshot garantizado.
- Notificación visible, cancelación y pausa; trabajos fragmentados en lugar de asumir ejecución infinita. Android 15/16 limitan ciertos servicios y cuotas de trabajos; validar estrategias en hardware.
- Cierre de streams/cursors y liberación de recursos al detectar expulsión, falta de permiso o error de I/O.

### Modelo de datos mínimo (conceptual)

| Entidad | Campos principales |
|---|---|
| Source | id opaco, URI autorizada local, estado y última validación |
| Entry | source_id, document_id local, parent_id, nombre local, tipo, tamaño y modificación cuando existan |
| ScanJob | job_id, source_id, alcance, versión del índice, estado, contadores, tiempos y error categorizado |
| ScanCheckpoint | job_id, cursor/cola, lote confirmado y generación |
| Finding | finding_id opaco, entry_id, categoría, motivo y nivel de confianza heurístico |
| AuditEvent | evento, identificador de sesión, decisión, momento y resultado sin datos sensibles |

Los nombres y metadatos pueden revelar información personal. La base vive en almacenamiento privado; el diseño deshabilita su inclusión en respaldos automáticos no deseados y define cifrado local con claves protegidas según el modelo de amenaza. Room por sí solo no cifra una base de datos.

### Búsqueda de respaldos propios

El MVP empieza por nombres documentados y etiquetas configurables: por ejemplo, el nombre de archivo por defecto de los códigos de recuperación de GitHub, extensiones de respaldos y palabras clave elegidas localmente. Las reglas muestran por qué hubo una coincidencia y admiten falsos positivos.

Formatos candidatos:

| Tipo | Tratamiento propuesto |
|---|---|
| TXT/MD/JSON/CSV | Metadatos y nombre; revisión del original únicamente en el dispositivo |
| KEY/PEM/TDS u otras extensiones definidas por el usuario | Candidatos por nombre/extensión; no se presupone contenido ni formato |
| ZIP/TAR/TAR.GZ | En fase posterior, enumerar nombres internos con límites de tiempo, bytes y profundidad |
| 7z/RAR | Compatibilidad futura condicionada a parser mantenido, licencias y pruebas |
| Archivos cifrados o protegidos | Señalar como no inspeccionables; sin fuerza bruta ni extracción de claves |

No se indexan cuerpos de documentos sensibles en el MVP. No se solicita ni valida un código de recuperación enviándolo a terceros. La recuperación de cuentas se realiza con el servicio oficial desde un dispositivo confiable.

## 6. API-first — un contrato, múltiples clientes

**La API es una frontera arquitectónica, no sinónimo de un servidor HTTP.** El motor local tendrá primero una API de dominio Kotlin, independiente del transporte y de la UI. Los casos de uso aceptan solicitudes estructuradas y devuelven resultados tipados; Compose invoca esa API directamente sin abrir conexiones de red.

~~~mermaid
flowchart LR
    C[App Android] --> D[API de dominio local]
    M[Cliente MCP autorizado] --> G[Gateway remoto opcional]
    H[Cliente HTTP autorizado] -. futuro .-> G
    G --> D
    D --> P[Policy Engine]
    P --> E[Scan Engine / Index]
~~~

En una fase posterior se puede ofrecer una **API HTTP versionada** en el gateway autenticado; MCP será otro adaptador del mismo contrato, no un segundo motor. Ambos pasan por la misma política local y el mismo filtro de resultados. Nunca se comparte la base de datos ni se abre un servidor de archivos público en Android.

| Operación HTTP propuesta | Semántica | Respuesta mínima |
|---|---|---|
| GET /v1/capabilities | Descubrir capacidades de la sesión | Versión, flags de disponibilidad |
| GET /v1/sources | Listar orígenes autorizados | IDs opacos acotados a sesión |
| POST /v1/scan-requests | Solicitar escaneo visible y autorizado localmente | 202 + request_id, estado pending_approval |
| GET /v1/jobs/{job_id} | Consultar ejecución | Estado, contadores y advertencias categorizadas |
| POST /v1/search | Consultar índice con filtros y cursor | IDs de hallazgos y categorías, sin contenido |
| POST /v1/jobs/{job_id}/cancel | Solicitar cancelación | Estado de cancelación |

El escaneo no comienza por devolver 202: requiere aprobación en el dispositivo. Los jobs tienen estados explícitos; las solicitudes de creación admiten claves de idempotencia vinculadas a la identidad y el scope, y los cursores son opacos y caducables. Contratos JSON Schema y, si se implementa HTTP, OpenAPI versionado. Errores normalizados sin stack traces ni rutas privadas, respuestas limitadas, rechazo de acceso cruzado y límites de frecuencia. El MVP no requiere endpoints HTTP activos.

### Agent Bridge y MCP: contrato propuesto

El conector es una **segunda fase del producto**, no requisito para usarlo. Las herramientas se describen por su finalidad, parámetros estructurados y efectos; el cliente no recibe shell, comandos de sistema, acceso arbitrario por ruta ni exportación libre de archivos.

| Herramienta propuesta | Entrada | Salida reducida |
|---|---|---|
| bridge_status | sesión autorizada | conectado, versión, capacidades |
| list_authorized_sources | sesión | IDs opacos, disponibilidad |
| request_scan | source_id, preset, límites | solicitud pendiente de autorización local |
| get_scan_status | job_id | estado, contadores, cobertura |
| search_index | source_id, filtro acotado, página | IDs de hallazgos, categorías, conteo |
| get_scan_summary | job_id | resumen sin nombres, contenido ni rutas por defecto |
| cancel_scan | job_id | resultado de cancelación |

Las operaciones que disparan trabajo local o comparten información requieren una política explícita. La aprobación local es independiente de las confirmaciones que muestre el cliente de IA. El sistema no concede permisos nuevos a través de un agente.

**Ejemplo sintético y no ejecutable:**

~~~json
{
  "operation": "get_scan_summary",
  "result": {
    "status": "completed_with_warnings",
    "entries_seen": 12000,
    "candidate_count": 3,
    "skipped_count": 2,
    "categories": ["account_recovery_backup"],
    "sensitive_content_included": false
  }
}
~~~

No habrá un método remoto para obtener texto de un archivo de recuperación, tokens, claves privadas ni códigos 2FA. Los IDs se resuelven en la UI local: la persona abre el hallazgo en su dispositivo.

### Transporte

- Variante local sin permiso de Internet para la primera entrega cuando sea viable con la arquitectura elegida.
- Variante Bridge separada y apagada por defecto; sesión autenticada de duración limitada, mínimo privilegio, TLS y revocación.
- Prototipo de transporte saliente hacia un relay o túnel compatible, si se valida el producto cliente. No abrir el teléfono a Internet mediante un puerto sin autenticación.
- OAuth y autorización por capacidades para la integración remota; pairing explícito; claves locales protegidas por Android Keystore.
- Verificación de expiración, audiencia, identidad de sesión y origen lógico en cada solicitud; límites de tamaño, concurrencia y frecuencia.
- Cancelación de sesión desde la app, cierre inmediato de operaciones remotas y auditoría de decisiones.
- El relay no debe almacenar documentos ni secretos. Los metadatos exportados también se minimizan; registrar solo códigos de eventos.

ChatGPT requiere una conexión MCP remota o un túnel compatible y su disponibilidad depende del cliente y de la cuenta. La creación de conectores personalizados puede requerir la web y permisos específicos. Se validará en una prueba separada antes de anunciar integración funcional. La app local no depende de esa integración.

## 7. Seguridad y privacidad: modelo de amenaza

| Riesgo | Control de diseño |
|---|---|
| Agencia externa excede alcance | Autorización local por origen/capacidad; deny by default |
| Robo de sesión | Tokens de duración limitada, revocación y validación en cada llamada |
| Exposición de credenciales | No devolver contenidos; minimización de metadatos; sin telemetría sensible |
| Documento intenta instruir al agente | Tratar nombres y datos externos como datos no confiables; respuestas estructuradas y escapadas |
| Traversal, alias, acceso cruzado | Resolver identificadores dentro del origen autorizado; nunca aceptar rutas físicas arbitrarias |
| ZIP bomb o contenedor malicioso | Límites de entradas, bytes descomprimidos, profundidad y tiempo; no extracción masiva |
| Archivos comprimidos con rutas peligrosas | No materializar entradas; rechazar referencias fuera del contenedor lógico |
| USB retirada o fuente cambia | Fallar cerrado, marcar resultados parciales y preservar checkpoint consistente |
| Dispositivo/OS comprometido | Fuera de la garantía del producto; advertir que el dispositivo debe ser confiable |
| Logs, capturas, copias de seguridad o portapapeles | Evitar secretos en logs; políticas de backup y revisión local; advertencias y borrado de sesión |
| Dependencias o builds comprometidos | Dependencias pinneadas, revisión, SBOM y APK firmado reproducible en lo posible |
| Repo público | Solo código, documentación y muestras sintéticas; nunca subir inventarios reales ni credenciales |

Adoptaremos controles de OWASP MASVS como referencia de verificación, no como declaración de certificación. No se promete borrado seguro de medios flash ni inmunidad frente a malware del sistema.

## 8. Tecnología y decisiones de diseño

| Capa | Propuesta |
|---|---|
| Lenguaje Android | Kotlin |
| UI | Jetpack Compose + ViewModel |
| Acceso a almacenamiento | SAF, ContentResolver, DocumentsContract |
| Dominio y concurrencia | Kotlin coroutines, Flow y casos de uso comprobables |
| Persistencia | Room/SQLite, migraciones, cifrado según amenaza |
| Tareas | WorkManager para lotes reanudables donde convenga; evaluar foreground service permitido para tarea iniciada por la persona |
| Contratos | JSON Schema versionado y validación estricta |
| Gateway/MCP | Implementación separada, SDK mantenido y transporte compatible por validar |
| Pruebas | JUnit, pruebas JVM, instrumentación Android, fixtures sintéticos y hardware físico |
| CI | Gradle Wrapper versionado, lint, tests, detección de secretos y verificación de dependencias |

No se lanzará una API pagada como dependencia del MVP. GitHub alojará código y documentación, no los archivos de almacenamiento del usuario. La licencia de código queda pendiente de elección expresa; la visibilidad pública no equivale a una licencia open source.

### Hardening v0.3 — estado del prototipo

La sesión conserva en RAM la cola y las identidades vistas. Cuando un lote se pausa o el proveedor devuelve una carpeta incompleta, se vuelve a enumerar esa carpeta y se deduplican resultados. La continuidad exige el mismo árbol SAF; si el usuario cambia la unidad, debe comenzar una sesión nueva. Por defecto no se guardan rutas, nombres ni IDs en disco. Desde v0.3 el propietario puede activar un único checkpoint local cifrado que sí contiene metadatos necesarios para reanudar, nunca cuerpos de archivos. Se distinguen resultados completos, parciales, pausados y cancelados. Los límites protegen el crecimiento de la sesión, sin prometer una cantidad fija de memoria en un proveedor real.

La cancelación del proveedor se solicita fuera del hilo de UI y los nombres candidatos exactos tienen prioridad frente a resultados genéricos. La app no abre cuerpos de archivos. Un proveedor remoto elegido en el selector puede tener comportamiento de red propio: para trabajar offline debe elegirse almacenamiento USB local.

El checkpoint opcional usa SQLite transaccional, bloques AES-256-GCM con clave Android Keystore y formato binario versionado. Solo se guarda entre pasadas; una interrupción abrupta puede perder la pasada actual, no debería perder la última transacción confirmada. Se vuelve a seleccionar el mismo árbol SAF para restaurar. El checkpoint caduca a los 7 días al intentar restaurarlo y puede borrarse desde la UI. No se promete borrado físico de flash ni resistencia ante un sistema comprometido.

La API de consulta del catálogo de metadatos está implementada desde v0.4 con índices RAM; el checkpoint transaccional y el catálogo cifrado son objetos independientes. Un índice SQL/FTS y su evaluación de rendimiento siguen pendientes. El cifrado por bloques se valida en JVM con claves sintéticas; SQLite/Keystore, apagado y restauración requieren pruebas Android reales. Ver [comparativa técnica y decisiones](docs/reference-comparison.md).

## 9. Experiencia MVP

- Pantalla de inicio: seleccionar origen con el selector nativo y mostrar permiso de solo lectura.
- Búsqueda dirigida: nombre o extensión; perfiles locales predefinidos.
- Progreso: elementos vistos, candidatos, errores, estado y botón de cancelar.
- Resultados: categoría, motivo, tamaño/fecha si están disponibles y opción local para revisar el original.
- Cobertura: directorios no accesibles, permiso revocado, archivos no inspeccionados y estado parcial/completo.
- Privacidad: limpiar índice, revocar acceso de la app, desactivar cualquier bridge.

Sin porcentajes falsos: si no conocemos el total de entradas, mostramos contadores y progreso indeterminado. Sin diagnósticos de validez de credenciales: se localizan candidatos, no se autentican.

## 10. Cómo comenzar

El prototipo Android está disponible en código fuente en android/. Consulta [su guía de compilación y validación](docs/android-prototype.md); la compilación de referencia fue exitosa y la prueba física sigue pendiente.

~~~bash
git clone https://github.com/iyarigomez88-byte/Usb.git
cd Usb
~~~

Lee [ROADMAP.md](ROADMAP.md). El primer prototipo incluye selector SAF y búsqueda por metadatos; falta superar las pruebas reales de G0/G1.

### Contribuciones

- Abrir cambios pequeños y revisables.
- Documentar decisiones arquitectónicas (ADR), riesgos y limitaciones.
- Probar con fixtures sintéticos; no incluir datos de cuentas reales.
- No incluir APK keys, tokens, certificados privados, .env ni informes de escaneo en commits, PRs o issues.
- Reportar vulnerabilidades de manera privada por un canal acordado antes de publicar detalles explotables.

## 11. Referencias técnicas oficiales

- [Android — Acceso a documentos y otros archivos mediante SAF](https://developer.android.com/training/data-storage/shared/documents-files)
- [Android — Restricciones de almacenamiento en Android 11](https://developer.android.com/about/versions/11/privacy/storage)
- [Android — Permisos persistentes e intents](https://developer.android.com/reference/android/content/Intent)
- [Android — Trabajos de larga duración](https://developer.android.com/develop/background-work/background-tasks/persistent/how-to/long-running)
- [Android — Cambios en foreground services](https://developer.android.com/develop/background-work/services/fgs/changes)
- [Android — Android Keystore](https://developer.android.com/privacy-and-security/keystore)
- [OpenAI — Conectar servidores MCP personalizados](https://help.openai.com/en/articles/12584461-connecting-custom-mcp-servers-in-chatgpt)
- [OpenAI — Autenticación de plugins](https://developers.openai.com/plugins/build/auth)
- [OWASP MASVS — Storage](https://mas.owasp.org/MASVS/05-MASVS-STORAGE/)
- [GitHub — Recuperación de cuentas protegidas por 2FA](https://docs.github.com/en/authentication/securing-your-account-with-two-factor-authentication-2fa/recovering-your-account-if-you-lose-your-2fa-credentials)

---

**USB-C BRIDGE** — construir una interfaz de confianza para el mundo físico, sin convertir el acceso a datos en una pérdida de control.

*Proyecto en diseño. Las capacidades futuras se habilitan únicamente al superar las puertas de calidad y seguridad del roadmap.*
