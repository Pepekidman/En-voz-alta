# PDF Libre

App Android nativa (Kotlin + Jetpack Compose) para **ver, anotar, firmar y crear PDFs**.
Sin publicidad, sin rastreadores y **sin permiso de internet**.

## Funciones
- **Ver**: desplazamiento continuo, zoom con pellizco / doble toque, ir a página, buscar texto, PDFs con contraseña.
- **Anotar**: lápiz, resaltador, texto, firma (la dibujas una vez y se guarda), insertar imágenes, mover/redimensionar/borrar, deshacer.
- **Páginas**: girar, mover, duplicar, eliminar, añadir en blanco, extraer a un PDF nuevo.
- **Crear**: desde imágenes o cámara, documento de texto, página en blanco, unir PDFs.
- **Guardar**: sobre el archivo original, «Guardar como…» o compartir.
- Se registra como lector de PDF: al abrir un PDF desde cualquier app elige «PDF Libre» → «Siempre».
  (Ajustes → Apps → Apps predeterminadas → Abrir enlaces / Aplicación de PDF.)

Las anotaciones se estampan en el contenido de la página al guardar (quedan visibles en cualquier lector).
Editar el texto original del PDF no está incluido todavía.

## Compilar
Requiere JDK 17+ y Android SDK (plataforma 35).

```bash
cd pdf-libre
ANDROID_HOME=/ruta/al/sdk ./gradlew assembleRelease     # APK en app/build/outputs/apk/release/
ANDROID_HOME=/ruta/al/sdk ./gradlew testDebugUnitTest   # pruebas del motor PDF (Robolectric)
```

El workflow `.github/workflows/pdf-libre-apk.yml` compila y publica el APK como artefacto.

> El APK se firma con la clave de depuración de la máquina que compila. Para actualizar sobre una
> instalación existente hay que compilar siempre con la misma clave (o desinstalar antes).

## Tecnología
Visualización con `android.graphics.pdf.PdfRenderer`; edición con [PDFBox-Android](https://github.com/TomRoush/PdfBox-Android) (Apache 2.0).


## Office (Word, Excel, PowerPoint)

Abre y edita `.docx`, `.xlsx` y `.pptx` (edición a nivel de texto/celdas; lo que no se toca —imágenes, tablas, estilos, fórmulas— se conserva).
Word/PowerPoint: editar, añadir y borrar párrafos. Excel: editar celdas (texto, números, fórmulas), añadir filas/columnas.
Límites: sin formatos antiguos (.doc/.xls/.ppt), ODF ni CSV; PowerPoint solo muestra texto; celdas con fórmulas compartidas/matriciales son de solo lectura.
