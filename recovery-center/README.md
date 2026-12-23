# 🐍 BlackMamba USB Recovery Center

Prototipo móvil local-first, sin dependencias externas de frontend.

## Android / Termux

```sh
pkg install git python
cd ~
git clone https://github.com/iyarigomez88-byte/Usb.git recovery-usb
cd recovery-usb/recovery-center
python -m http.server 8765 --bind 127.0.0.1
```

Abrir http://127.0.0.1:8765 en el navegador Android. Detener servidor con Ctrl+C. No servir el directorio de respaldos ni usar una interfaz de red pública.

## Alcance v0.1
- Selección explícita de carpetas mediante el navegador, si Android lo permite.
- Indexación de metadatos, sin lectura de contenidos ni modificación de archivos fuente.
- Expedientes, notas, filtros, puntuación heurística y exportación JSON.
- Persistencia localStorage sin cifrado propio; puede alcanzar su cuota. No introducir secretos. Un nuevo escaneo reemplaza el índice del expediente.
- No probado todavía en Android físico. No implementa acceso SAF nativo, escaneo Termux directo ni integración con Vault.

## Roadmap
- [ ] Adaptador SAF y contrato de integración con Android existente.
- [ ] Motor SQLite paginado, escaneo incremental y cancelación persistente.
- [ ] Doctor de permisos y detección de desconexiones.
- [ ] API local autenticada, protección CSRF y validación de Host.
- [ ] Exportación redactada por defecto, CSV seguro y bóveda age.
- [ ] Pruebas sintéticas, archivos masivos y pruebas físicas Android.

## Seguridad
Repositorio público: solo código y datos sintéticos. Nunca agregar índices, rutas privadas, expedientes, claves ni respaldos reales. Aplicar regla 3-2-1 y verificar restauraciones. La puntuación no es una probabilidad estadística.
