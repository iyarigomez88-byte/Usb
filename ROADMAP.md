# 🐍 USB-C BRIDGE — ROADMAP

> **De un selector USB local a una infraestructura verificable de acceso autorizado para agentes.**

Documento de planificación. Ningún hito de implementación se considera completado por existir esta documentación. Las fechas de entrega se estimarán después de la primera prueba física, no a partir de la capacidad nominal de una USB.

[← Arquitectura y visión del proyecto](README.md)

## 1. Orden de ejecución y puertas de calidad

~~~mermaid
flowchart LR
    P0[0. Validar acceso SAF] --> P1[1. MVP local]
    P1 --> P2[2. Índice robusto]
    P2 --> P3[3. Contenedores / seguridad]
    P3 --> P4[4. Gateway y MCP]
    P4 --> P5[5. Release]
    P1 -. primer entregable útil .-> R[Localización de candidatos]
~~~

| Fase | Entregable | Prioridad | Estado |
|---|---|---|---|
| 0 | Prueba física de acceso de lectura | P0 | Prototipo compilado; prueba física pendiente |
| 1 | APK local con búsqueda por metadatos | P0 | Implementación parcial; validación pendiente |
| 2 | Índice persistente y reanudación fiable | P1 | En desarrollo: catálogo local consultable + checkpoint y persistencia cifrada opcional; validación física pendiente |
| 3 | Inspección acotada de contenedores y hardening | P1 | Pendiente |
| 4 | Broker de capacidades y MCP opcional | P2 | Pendiente |
| 5 | Distribución segura y mantenimiento | P2 | Pendiente |

**P0:** necesario para resolver el primer caso de uso. **P1:** fiabilidad y seguridad ampliada. **P2:** interoperabilidad y producto distribuible. Una puerta no se abre solo porque se haya agotado el tiempo estimado.

### Evidencia y estado del hardening v0.2.0-dev

- El primer APK de prototipo compiló y pasó las pruebas de dominio en [CI #2](https://github.com/iyarigomez88-byte/Usb/actions/runs/51300564403).
- La revisión v0.2 añade sesiones por árbol SAF, reanudación de carpeta incompleta en memoria, deduplicación, presupuestos de entradas/filas/identidades y prioridad de coincidencias exactas.
- Pruebas JVM añadidas: desconexión simulada, fallo de proveedor, carga parcial, cancelación, origen distinto, límites, conflictos de ID y corpus sintético de 100 000 entradas. La revisión v0.2.0-dev pasó las pruebas de dominio, verificación del manifiesto offline y compilación de APK en [CI #3](https://github.com/iyarigomez88-byte/Usb/actions/runs/51303262145). El corpus sintético valida lógica y límites, no rendimiento físico.
- v0.3 incorpora checkpoint transaccional SQLite opt-in y cifrado por bloques AES-GCM; se registra progreso entre pasadas y se puede reautorizar el mismo árbol para restaurar tras cierre/reinicio. Se añadieron pruebas JVM de roundtrip del formato, origen incorrecto, truncación, alteración, autenticación de bloques y corpus sintético. La revisión v0.3.0-dev pasó la comprobación de manifiesto offline, las pruebas JVM y la compilación de APK en [CI #4](https://github.com/iyarigomez88-byte/Usb/actions/runs/51305653925). Las pruebas físicas Android SQLite/Keystore quedan por verificar.
- v0.4 implementa catálogo RAM de todos los archivos observados, búsqueda exacta/parcial/extensión, ranking, paginación y persistencia cifrada SQLite opcional (clave independiente del checkpoint). Incluye el catálogo en checkpoint v2, admite v1 con cobertura parcial explícita. Nueve casos unitarios nuevos (38 definidos en total); las etapas de pruebas, APK y manifiesto offline pasaron en [CI #5](https://github.com/iyarigomez88-byte/Usb/actions/runs/51307985738). Siguen pendientes índice SQL/FTS si los benchmarks lo justifican, invalidación incremental, checkpoints durante una pasada, pruebas de proceso terminado, revocación y hardware. Una sesión reanudada no es un snapshot del medio. [Comparativa técnica](docs/reference-comparison.md).
- Ninguna puerta de calidad se da por cerrada. El estado del roadmap diferencia código, CI y hardware.

### Revisión v0.4.1: fail-closed

- Política de proveedor/volumen, revocación de escritura, comprobación de grants por consulta, revocación al quitar origen y confirmación de borrado local. Ocho casos unitarios de política nuevos (46 definidos en total); [CI #6](https://github.com/iyarigomez88-byte/Usb/actions/runs/51311552104) pasó las etapas de pruebas, auditoría y APK. Validación Android física pendiente; empezar con una unidad prescindible. Ver [protección estricta](docs/read-only-safety.md).

## 2. Fase 0 — Discovery & Hardware Proof

**Objetivo:** demostrar acceso real desde Android, sin root y con permiso concedido por la persona.

### Backlog

- [ ] USBC-001 — Inicializar el proyecto Android, Gradle Wrapper y catálogo de versiones; registrar minSdk, targetSdk, JDK y AGP compatibles.
- [ ] USBC-002 — Construir una pantalla de selección con ACTION_OPEN_DOCUMENT_TREE y solicitar exclusivamente lectura.
- [ ] USBC-003 — Consultar documentos hijos con ContentResolver; mostrar nombre y tipo sin leer contenido.
- [ ] USBC-004 — Detectar permisos denegados, revocados, proveedores no compatibles y expulsión de la unidad.
- [ ] USBC-005 — Comparar acceso mediante DocumentsContract frente a DocumentFile con un conjunto de entradas sintético.
- [ ] USBC-006 — Documentar modelo de teléfono, versión Android, formato, adaptador y observaciones de alimentación OTG.
- [ ] USBC-007 — Registrar una ADR sobre SAF como acceso principal y ausencia de permisos amplios/root.

### Criterio de aceptación

1. Una carpeta seleccionada en una USB de prueba se enumera correctamente en hardware físico.
2. La app no accede a una carpeta fuera de la autorización.
3. Cancelar el selector no crea una tarea ni solicita permisos adicionales.
4. Retirar la USB no provoca ANR ni cierre inesperado; aparece un estado comprensible.
5. No se escribe en el medio de prueba; se verifica el inventario y hash de fixtures antes/después.
6. Si el hardware no ofrece el proveedor, el equipo documenta una alternativa autorizada (otra carpeta, explorador local o PC) sin alterar el formato de la unidad.

**Gate G0:** APK de prueba ejecutado en dispositivo real con evidencia reproducible. Si falla SAF, primero se diagnostica proveedor/compatibilidad, no se desarrolla una API remota sobre una base no probada.

## 3. Fase 1 — Recovery Search MVP

**Objetivo:** localizar candidatos propios por nombre, extensión y metadatos, completamente offline.

- [ ] USBC-101 — Definir interfaces SourceAdapter, ScanUseCase, CandidateClassifier, API de dominio Kotlin, autorización, resultados tipados y eventos. Sin dependencia HTTP ni MCP.
- [ ] USBC-102 — Enumeración iterativa, bounded concurrency, estados de job y cancelación cooperativa.
- [ ] USBC-103 — Implementar consulta por nombre exacto, texto parcial case-insensitive y extensión. Código de catálogo v0.4 disponible; falta validación en dispositivo.
- [ ] USBC-104 — Presets locales y explicables de archivos candidatos de respaldo.
- [ ] USBC-105 — UI de progreso por contadores, lista paginada y motivo de coincidencia.
- [ ] USBC-106 — Revisión local del original por gesto explícito; no extraer, copiar ni mostrar códigos en notificaciones.
- [ ] USBC-107 — Informe local con advertencias y resumen de cobertura; vista compartible redactada.
- [ ] USBC-108 — Variante offline sin dependencia de red ni token de IA; inspeccionar el manifest final.
- [ ] USBC-109 — Validar redacción de nombres y rutas, exclusión de logs y muestras sintéticas en CI.
- [ ] USBC-110 — Prueba de recuperación de ubicación usando un archivo de fixture ficticio, nunca una cuenta real.

### Criterio de aceptación

- Encuentra todos los candidatos esperados por nombre/extensión en un corpus controlado; las omisiones y falsos positivos se reportan.
- La consulta no recorre almacenamiento fuera del árbol autorizado.
- Funciona en modo avión, sin una API externa, y el análisis de red no detecta salidas de datos desde la variante offline.
- El usuario puede cancelar incluso durante una carpeta extensa.
- Una búsqueda incompleta aparece como parcial; jamás se confunde con ausencia de archivos.
- No se filtra contenido de un fixture canario (secreto sintético) en logs, exportaciones ni notificaciones.

**Gate G1:** primer producto útil entregable. No depende de fases MCP ni de modelos de IA.

## 4. Fase 2 — Index Engine & Reliability

**Objetivo:** soportar almacenamiento grande con uso de memoria acotado y reanudación.

- [ ] USBC-201 — Evaluar Room/FTS tras medidas; catálogo RAM con persistencia SQLite cifrada implementado en v0.4; verificar migraciones, memoria, cifrado y backups.
- [ ] USBC-202 — Paginación del catálogo y checkpoint transaccional entre pasadas implementados; validar carga, fallos y límites en dispositivo.
- [ ] USBC-203 — Persistir estados e identificación de origen; validar tras reinicio y reconexión.
- [ ] USBC-204 — Detectar duplicados, ciclos, IDs inválidos y metadatos nulos.
- [ ] USBC-205 — Manejar cambio de archivos durante el análisis sin prometer snapshot consistente.
- [ ] USBC-206 — Reanudación idempotente tras crash, proceso terminado, permiso revocado y expulsión.
- [ ] USBC-207 — Probar política de tareas en Android 15/16; trabajos por lotes, pausa y notificación; no usar servicios indefinidos.
- [ ] USBC-208 — Implementar invalidación/reescaneo de subárboles, limpieza de índices y revocación de orígenes.
- [ ] USBC-209 — Benchmark con corpus sintéticos de 1 000, 10 000 y 100 000 entradas; ampliar a 1 000 000 si el hardware lo permite.
- [ ] USBC-210 — Medir tamaño del índice, tiempo p50/p95 de búsqueda, entradas/s, RSS/PSS, temperatura y batería.

### Objetivos cuantitativos provisionales

| Indicador | Objetivo inicial | Definición / verificación |
|---|---|---|
| Precisión de reglas deterministas | 100% sobre los resultados esperados del fixture | Comparar IDs/categorías con manifiesto conocido; no equivale a precisión en el mundo real |
| Frescura de índice | Cambios detectados en reescaneo explícito | No asumir notificaciones fiables del proveedor en todos los dispositivos |
| Latencia p95 de consulta indexada | ≤ 500 ms en 100 000 entradas | Medir al menos 30 consultas representativas, documentar modelo, caché y filtros |
| Memoria incremental del motor | ≤ 128 MiB sobre baseline en el corpus de 100 000 entradas | Objetivo de ingeniería; separar memoria UI/VM y medir PSS en condiciones comparables |
| Pérdida de progreso | Como máximo un lote no confirmado | Inyectar fallos durante transacciones y comparar tras reanudación |
| Showstopper | 0 escrituras en medios originales y 0 fugas de canarios | Hash/inventario de fixtures + revisión de canales de salida |

El throughput absoluto no se fija hasta medir teléfono, USB y proveedor. Horas estimadas = número de entradas / tasa medida / 3600; la inspección de archivos añade costos independientes. La capacidad en GB por sí sola no predice la duración de una búsqueda de metadatos.

**Gate G2:** índice estable y reproducible con benchmark publicado, sin pérdida silenciosa de resultados ni bloqueo de interfaz.

## 5. Fase 3 — Archive Inspection, Privacy & Hardening

**Objetivo:** localizar candidatos dentro de respaldos de forma segura, sin extracción masiva.

- [ ] USBC-301 — Implementar listado de ZIP con parser mantenido, validación de metadatos y presupuestos de recursos.
- [ ] USBC-302 — Implementar TAR/TAR.GZ por streaming donde sea viable; documentar que un stream comprimido puede requerir recorrer datos anteriores.
- [ ] USBC-303 — Distinguir formato no soportado, cifrado, corrupto, contenido truncado y límites superados.
- [ ] USBC-304 — Evitar extraer entradas al sistema de archivos; tratar rutas internas como etiquetas no confiables.
- [ ] USBC-305 — Limitar anidamiento, entradas, bytes procesados, razón de compresión, tiempo y concurrencia.
- [ ] USBC-306 — Pruebas con archivos sintéticos malformados, ciclos lógicos y presupuestos reducidos.
- [ ] USBC-307 — Implementar filtro de reportes remoto/compartible: solo campos allowlisted, sin texto de archivos, rutas locales, nombres sensibles ni URIs.
- [ ] USBC-308 — Revisar Android Keystore, cifrado del índice si procede, backups, logs, portapapeles y capturas.
- [ ] USBC-309 — Elaborar threat model STRIDE/LINDDUN, revisar controles OWASP MASVS aplicables y registrar riesgos residuales.
- [ ] USBC-310 — Revisar dependencias, SBOM, análisis de secretos y prueba de filtración con canarios sintéticos.

### Presupuestos de seguridad (punto de partida ajustable)

| Recurso | Límite de diseño inicial por inspección |
|---|---:|
| Profundidad de archivo anidado | 0 (sin recursión en MVP), 1 en piloto posterior |
| Entradas examinadas por contenedor | 10 000 |
| Bytes de contenido descomprimido procesados | 32 MiB |
| Duración de inspección por contenedor | 15 s |
| Inspecciones simultáneas | 1 |

Los límites se aplican al consumo real, no solo a valores anunciados por un encabezado. Cuando se necesite más presupuesto, se solicita explícitamente desde la UI local y se registra el cambio. Las cifras se ajustan después de mediciones sin eliminar las barreras de seguridad. Un TAR grande podrá quedar incompleto incluso con archivos válidos; se debe indicar cobertura.

**Gate G3:** muestras maliciosas o corruptas no provocan fuga, escritura externa, cuelgue ni consumo no acotado. Se documentan formatos y límites reales.

## 6. Fase 4 — Agent Gateway & MCP Bridge

**Depende de G1, G2 y G3.** No exponer el motor de almacenamiento hasta que las políticas y salidas limitadas estén verificadas.

- [ ] USBC-401 — Especificar contratos JSON Schema versionados para capacidades y errores; diseñar OpenAPI para el adaptador HTTP opcional. MCP y HTTP reutilizan los mismos casos de uso.
- [ ] USBC-402 — Introducir policy engine local con deny by default; comprobar origen, tarea, sesión, alcance y propósito.
- [ ] USBC-403 — Implementar broker de solicitudes de trabajo, IDs opacos, idempotencia por identidad/scope y autorización visible del propietario. Una solicitud pendiente nunca inicia trabajo sin aprobación.
- [ ] USBC-404 — Implementar pairing temporal, embalado de mensajes autenticados, validación de sesión y revocación.
- [ ] USBC-405 — Propuesta de relay/túnel seguro: salida desde Android, sin abrir puertos del teléfono y sin persistir datos de USB.
- [ ] USBC-406 — Adaptador MCP en una superficie de prueba aislada y fixtures no sensibles.
- [ ] USBC-407 — Verificar capacidad de configuración del cliente elegido desde web, incluyendo plan/permisos y método de conexión.
- [ ] USBC-408 — Contract tests: conformidad API HTTP/MCP cuando existan, esquemas, estados, filtros, paginación, idempotencia y límites de respuesta.
- [ ] USBC-409 — Prueba de aislamiento entre orígenes y sesiones, expiración, revocación, replay e intentos de acceso fuera de scope.
- [ ] USBC-410 — Probar que una solicitud remota no puede leer contenido arbitrario, obtener códigos, otorgar permisos, ejecutar shell ni escribir archivos.
- [ ] USBC-411 — End-to-end con un agente compatible y una USB de fixtures: solicitar búsqueda, confirmar localmente, recibir resumen acotado.
- [ ] USBC-412 — Interruptor de desconexión de emergencia; la app offline sigue operativa.

### Criterios de aceptación

- Todas las operaciones remotas se rechazan si falta autorización o sesión válida.
- Revocar una sesión impide nuevas peticiones y bloquea resultados remotos pendientes.
- Nunca se publica un path, URI, nombre sensible o contenido por defecto, ni siquiera en errores.
- Las solicitudes de trabajo se confirman en el dispositivo; ningún MCP puede ampliar la autorización del selector SAF.
- Una prueba de contrato y un test end-to-end demuestran que el agente puede consultar un resumen sin acceder a secretos.
- Si la cuenta/plataforma no admite el conector, se conserva el funcionamiento local y se etiqueta MCP como no validado. No se declara compatible basándose solo en una demo simulada.

**Gate G4:** integración probada en entorno autorizado, revisión independiente del modelo de amenaza y sin hallazgos críticos/altos abiertos.

## 7. Fase 5 — Release & Ecosistema

- [ ] USBC-501 — Elegir licencia de código y política de contribución; documentar dependencias y atribuciones.
- [ ] USBC-502 — Añadir CI, lint, tests, revisión de dependencias y escaneo de secretos.
- [ ] USBC-503 — Build en entorno limpio, manifiesto auditado y APK firmado; mantener claves de firma fuera del repositorio.
- [ ] USBC-504 — Documentar instalación, verificación de procedencia, permisos y desinstalación.
- [ ] USBC-505 — Guía de pruebas OTG, compatibilidad conocida, diagnóstico y límites por versión.
- [ ] USBC-506 — Pruebas de actualización, migraciones, rollback de base según política y revocación de permisos.
- [ ] USBC-507 — Publicar release notes, SBOM y checksums; canal responsable de reporte de vulnerabilidades.
- [ ] USBC-508 — Evaluar distribución y políticas de tienda antes de anunciar publicación.
- [ ] USBC-509 — Mantener roadmap, vulnerabilidades de dependencias y política de soporte.

### Versiones orientativas

| Tag candidato | Alcance | Criterio |
|---|---|---|
| v0.1.0-alpha | Acceso SAF en hardware | G0 |
| v0.2.0-alpha | Búsqueda local sin red | G1 |
| v0.3.0-beta | Índice y reanudación | G2 |
| v0.4.0-beta | Archivos comprimidos y hardening | G3 |
| v0.5.0-experimental | Agent Bridge opcional | G4 |
| v1.0.0 | Release estable con alcance documentado | G5 |

Los tags son propuestas, no releases existentes. Si el producto local madura antes que MCP, puede liberarse sin el módulo opcional; no se bloquea la utilidad offline.

## 8. Plan de verificación transversal

| Prueba | Nivel | Resultado esperado |
|---|---|---|
| Cadenas Unicode, mayúsculas y nombres duplicados | Unidad | Normalización sin pérdida de identidad |
| Metadatos ausentes o fechas falsas | Unidad | Búsqueda segura, sin crash ni afirmación incorrecta |
| Permiso revocado y reconexión a otro origen | Instrumentación/hardware | Fallar cerrado, sin confundir unidades |
| Medio de prueba en solo lectura | Hardware | Enumeración y coincidencias sin escritura |
| Directorios grandes y RAM limitada | Instrumentación/hardware | Presupuesto de memoria, UI utilizable |
| Cancelación durante I/O | Instrumentación | Estado coherente, cierre de recursos |
| Interrupción durante persistencia | Integración | Lote confirmado válido y reanudación idempotente |
| Archivos comprimidos válidos / truncados / malformados | Parser | Estado preciso y límites efectivos |
| Canario sintético secreto | Seguridad | No aparece en red, logs ni informes compartidos |
| Sesión MCP vencida o revocada | Contrato | Denegación verificable |
| Datos no confiables con apariencia de instrucciones | Seguridad | Se interpretan como datos, no como órdenes |
| Petición que excede el scope | Seguridad | Denegación, sin error que divulgue rutas |
| Android 8/11/15/16, según matriz y dispositivos | Compatibilidad | Registrar soportado, limitado o no probado |

La matriz de dispositivos es objetivo de prueba. No afirmar soporte de un sistema Android no probado.

## 9. Definition of Done

Una historia se considera terminada solo si:

- [ ] Implementación conforme al contrato y sin nuevos permisos injustificados.
- [ ] Pruebas unitarias e instrumentadas aplicables pasan y se conserva evidencia.
- [ ] Errores, cancelación y estados parciales tienen tratamiento explícito.
- [ ] No se agregan credenciales reales, PII ni informes privados al repositorio.
- [ ] Las métricas se identifican como mediciones o como objetivos pendientes.
- [ ] Existe revisión de seguridad proporcional al riesgo.
- [ ] La documentación de uso, limitaciones y cambios está actualizada.
- [ ] Los criterios de aceptación de la historia son reproducibles.

## 10. Registro inicial de decisiones y riesgos

| ADR propuesto | Decisión |
|---|---|
| ADR-001 | SAF de solo lectura antes de cualquier acceso alternativo |
| ADR-002 | API-first: dominio independiente de Android, HTTP, MCP y proveedor de IA |
| ADR-003 | Índice local, por metadatos y con presupuesto |
| ADR-004 | No exportación de contenido sensible mediante Bridge |
| ADR-005 | Checkpoints y trazabilidad de cobertura |
| ADR-006 | MCP opcional, autenticado, opt-in y condicionado a compatibilidad |
| ADR-007 | Distribución offline separada de permisos de red |
| ADR-008 | Formatos comprimidos habilitados solo tras pruebas de recursos |

| Riesgo abierto | Impacto | Mitigación / decisión previa |
|---|---|---|
| El teléfono no ofrece la USB en SAF | Alto | G0 físico antes de invertir en capas superiores |
| El proveedor SAF ralentiza la enumeración | Medio/alto | Medición por proveedor y consulta por proyección |
| Android interrumpe tareas extensas | Alto | Checkpoints, lotes y pruebas de versiones modernas |
| Unidad o adaptador con alimentación insuficiente | Alto | Diagnóstico físico; no forzar reintentos infinitos |
| Índice local revela nombres privados | Alto | Almacenamiento protegido, backups acotados, redacción y limpieza |
| El tamaño o formato de contenedor impide inspección | Medio | Límites y resultado parcial explícito |
| MCP/plan/cliente no ofrece integración | Medio | App offline autónoma y prueba de cliente separada |
| Vulnerabilidad del parser o transporte | Alto | Dependencias mantenidas, pruebas adversariales y revisión |
| Confusión entre coincidencia y validez de un código | Alto | Etiquetado de candidato; verificación solamente por el propietario en servicio oficial |

## 11. Primer sprint: orden exacto

1. Inicializar app Android mínima, CI y un fixture sintético.
2. Abrir selector SAF y conceder acceso de lectura a una carpeta de prueba.
3. Enumerar hijos y mostrar estado del permiso.
4. Probar expulsión, negativa de permiso y lectura fuera de alcance.
5. Añadir búsqueda por nombre exacto y extensión.
6. Interfaz paginada con cancelación y reporte local.
7. Preparar build instalable de prueba y documentar la evidencia física.

**Estimación:** plantear un primer sprint técnico de 1 a 2 semanas de trabajo efectivo como hipótesis de planificación, condicionado a disponibilidad de SDK, firma y dispositivos de prueba. Reestimar tras G0; no es un compromiso de fecha.

**Resultado buscado:** encontrar un archivo de respaldo propio desde el celular sin necesidad de PC, acceso remoto ni subida de secretos. Todo lo demás es evolución posterior.

---

**USB-C BRIDGE — La capacidad de buscar no debe convertirse en la capacidad de apropiarse de los datos.**
