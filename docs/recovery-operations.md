# Recovery Operations — integración con USB-C Bridge (v1)

**Estado:** contrato de diseño y fixture sintético. No implica que exista exportación, almacenamiento persistente o conexión remota en la APK actual.

Alineado con [README](../README.md), [ROADMAP](../ROADMAP.md) y [prototipo Android](android-prototype.md). USB-C Bridge localiza archivos candidatos; el gestor de casos externos conserva los requisitos y el progreso. La recuperación se realiza por el propietario mediante canales oficiales, no mediante el agente.

## Fronteras y flujo

```mermaid
flowchart LR
  C[Gestor de casos privado] -->|intención acotada| U[USB-C Bridge local]
  U -->|consentimiento + SAF lectura| M[Medio autorizado]
  M --> I[Inventario de metadatos]
  I --> V[Revisión local por el propietario]
  I --> R[Resumen mínimo opt-in]
  R --> C
  V --> O[Proveedor oficial]
  O --> C
```

- El expediente real, sus identificadores de cuentas, fechas, correos, comprobantes y archivos se conservan en un almacenamiento privado independiente. Nunca se guardan en este repositorio público.
- Un plan local selecciona sólo perfiles de búsqueda, no acciones de autenticación. Cada escaneo requiere seleccionar el origen y autorizarlo en el dispositivo. No envía acciones arbitrarias, scripts ni rutas remotas.
- Un resultado local es un candidato por coincidencia de nombre/extensión; no certifica existencia, contenido, validez o titularidad de una credencial.
- El propietario revisa el original localmente; no se transferirán secretos, nombres, rutas, URIs, fragmentos, hashes de secretos ni datos de pago/identidad.
- Una copia del resumen sólo sale por consentimiento explícito. No hay envío automático, telemetría, subida a GitHub ni acceso remoto en el prototipo.

## Presets locales y prioridades

| Preset de dominio propuesto | Entrada de clasificación | Finalidad | Salida |
|---|---|---|---|
| ACCOUNT_RECOVERY | Nombres documentados de respaldos; extensiones configurables | Localizar candidatos de acceso propios | Cuenta de candidatos |
| SUBSCRIPTION_EVIDENCE | Nombres de recibos, facturas y exportaciones | Reunir pruebas documentales de suscripción | Cuenta de candidatos |
| CATALOG_METADATA | Nombres de catálogos, metadatos y exportaciones | Identificar respaldos de obras/identificadores | Cuenta de candidatos |
| SOURCE_CODE_BACKUP | Nombres y extensiones de backups de proyectos | Inventariar software recuperable | Cuenta de candidatos |
| ARCHIVE_CANDIDATE | ZIP/TAR/TAR.GZ u otros formatos reconocidos | Localizar contenedores | Cuenta de candidatos; no abrir ni extraer en MVP |

Usar reglas deterministas locales. Coincidencias ambiguas pueden pertenecer a varias categorías; no sumar categorías como si fueran archivos únicos. El nombre predeterminado de los códigos de recuperación de GitHub es `github-recovery-codes.txt`; es un patrón de nombre, nunca un valor de autenticación. Consultar [documentación oficial de GitHub](https://docs.github.com/es/authentication/securing-your-account-with-two-factor-authentication-2fa/recovering-your-account-if-you-lose-your-2fa-credentials).

## Contrato de salida compartible

- [JSON Schema v1](../bridge/contracts/recovery-summary.v1.schema.json)
- [Fixture sintético](../tests/fixtures-synthetic/recovery-summary-v1.example.json)

Campos cerrados (allowlist); no permitir campos arbitrarios, mensajes, rutas, nombres de archivos ni datos de cuenta. `case_ref` se genera aleatoriamente por caso en el dispositivo y no contiene ninguna identidad o credencial; no es un permiso ni autenticador. Puede correlacionarse con un expediente **sólo** dentro del gestor privado. No reutilizarlo entre finalidades.

El resumen es una fotografía, no el expediente. Los contadores indican alcance observado; `completed` requiere que no se agotara el presupuesto ni hubiera entradas inaccesibles. Si faltó acceso, se canceló o agotó un límite, registrar estado parcial. `not_started` no equivale a cero candidatos reales. El schema no puede demostrar que un valor ha sido generado de forma válida ni que las cifras son ciertas; el exportador y sus pruebas deben garantizarlo.

## Estados del caso (gestor privado)

1. IDENTIFIED — perfil/cuenta identificada.
2. EVIDENCE_PENDING — requisitos oficiales documentados; falta búsqueda local.
3. LOCAL_SCAN_PARTIAL / LOCAL_SCAN_COMPLETE — cobertura según reporte; no prueba de ausencia.
4. OWNER_REVIEW — el propietario inspecciona y decide qué aportar oficialmente.
5. SUPPORT_PENDING — solicitud autorizada por propietario; estado independiente por proveedor.
6. ACCESS_RESTORED — sólo tras confirmación del propietario; no inferir del número de archivos encontrados.
7. HARDENED — respaldos, medios independientes y controles de acceso revisados.

Cada registro mantiene fecha, procedencia y grado (declarado, observado, verificado por proveedor). Discrepancias se preservan como observaciones, sin fusionar conteos de distintas fuentes/fechas.

## Backlog integrado con los gates existentes

| Historia | Gate | Entregable y prueba de aceptación |
|---|---|---|
| REC-001 | G0/G1 | Usuario elige carpeta OTG (sólo lectura); búsqueda local por nombre/extensión en hardware; documentar cobertura. |
| REC-002 | G1 | Perfiles locales adicionales para comprobantes y catálogos; fixtures sintéticos con falsos positivos. |
| REC-003 | G1/G3 | Exportador local de resumen; validación de JSON Schema y rechazo de campos extra o secretos canario. |
| REC-004 | G2 | Checkpoints y reanudación; no duplicar recuentos tras reconexión. |
| REC-005 | G3 | Contenedores con límites; no extracción ni envío del contenido; registrar inspección parcial. |
| REC-006 | G4 | Gateway opt-in con datos mínimos; permisos, revocación y prueba end-to-end sin secretos. |
| REC-007 | G5 | Modelo de caso reutilizable, documentación operativa y matriz de proveedores; no recuperación automática. |

El prototipo actual permite ejecutar una búsqueda por nombre o extensión y ver coincidencias localmente. Los presets adicionales, el exportador y el gateway son próximos incrementos, no funciones ya implementadas.

## Pruebas obligatorias

- Fixture positivo y rechazo de propiedades desconocidas en todos los niveles.
- `content_included` sólo admite false; no hay campos de texto libre.
- `completed` se rechaza con entradas inaccesibles o presupuesto agotado.
- `not_started` no admite conteos distintos de cero.
- Pruebas de origen, consentimiento, cancelación y expulsión de USB.
- Candidato falso positivo nunca se convierte en credencial válida ni en recuperación concluida.
- No transmitir secretos en salidas, errores, logs ni archivos; evaluar canarios sintéticos.
- Resumen compartible únicamente después de revisión/confirmación local.

**No introducir expedientes reales en fixtures, issues, commits, logs o PRs.**
