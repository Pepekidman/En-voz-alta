# Aurora EQ

Ecualizador para Android (9+ recomendado, mínimo Android 8) con perfiles por app y por salida de audio (Bluetooth incluido).

- EQ de 10 o 31 bandas (20 Hz–20 kHz), rango ±12/18/24 dB, preamp, graves, espacial, loudness y limitador.
- Perfil distinto por app (Spotify, etc.): las apps anuncian su sesión de audio con `OPEN_AUDIO_EFFECT_CONTROL_SESSION`.
- Perfil por dispositivo de salida (altavoz BT, auriculares, cable); el procesado ocurre antes de enviar al Bluetooth.
- Consola de faders verticales (doble toque = 0 dB) y perillas: preamp, graves, espacial, loudness, balance.
- Deshacer, comparación A/B (mantener pulsado), restaurar valores de fábrica/originales, cargar presets, restablecer todo.
- Exportar/importar perfiles; compensación automática de volumen.
- Aparece como "ecualizador del sistema" (`DISPLAY_AUDIO_EFFECT_CONTROL_PANEL`) para reproductores que lo abren.

Instalar: `dist/AuroraEQ-1.3.0.apk` (permitir "instalar apps desconocidas").
Compilar: `ANDROID_HOME=<sdk> ./gradlew assembleRelease` (JDK 17+). Firmado con clave de depuración; usar clave propia para Play Store.

Límite: solo procesa apps que publican su sesión de audio (Spotify, YouTube Music, la mayoría de reproductores). Apps que no lo hacen no pueden ecualizarse por separado sin root/Shizuku.

Pruebas: `./gradlew testDebugUnitTest` (lógica + interfaz con Robolectric; capturas en `app/build/shots`).
