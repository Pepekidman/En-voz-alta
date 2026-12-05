# Imprimir Libre

App Android sin anuncios, sin pagos y sin cuentas. Imprime por red Wi‑Fi (IPP / AirPrint / Mopria).

- Detecta impresoras (mDNS + barrido del puerto 631) o se añaden por IP.
- Archivos: PDF, imágenes (varias a la vez), Word `.docx` (vista aproximada) y texto. Admite «Compartir» desde otras apps.
- Opciones: rango de páginas, orden inverso, copias, papel, orientación, color/B‑N, doble cara, calidad,
  ajustar/rellenar/tamaño real/zoom %, alineación, márgenes, 1–16 páginas por hoja con borde, vista previa.
- «Sistema…» abre el diálogo de impresión de Android como respaldo (USB, Bluetooth, plugins del fabricante).

## APK
GitHub Actions (`.github/workflows/android-apk.yml`) compila el APK en cada cambio: pestaña Actions → ejecución → Artifacts → `imprimir-libre-apk`.
Local: `cd ImprimirApp && ./gradlew assembleRelease` (requiere JDK 17 y Android SDK 35). El APK sale firmado con la clave de depuración.
