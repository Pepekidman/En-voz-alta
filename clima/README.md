# Cielo

App Android del clima con widget. Sin publicidad, cuentas ni rastreo. Android 8 o superior.

- **Ahora:** temperatura, sensación, lluvia próxima, viento, humedad, UV, presión y sol.
- **Pronóstico:** 24 horas y 10 días.
- **Widget** redimensionable con cuatro diseños: una fila, pequeño, mediano (horas) y grande (horas y días). Se actualiza cada 30 minutos aproximadamente; Android puede espaciarlo para ahorrar batería.
- **Ubicación** aproximada, o una ciudad elegida. Sin conexión muestra el último pronóstico guardado.

## Datos

[Open-Meteo](https://open-meteo.com) (CC BY 4.0, gratis para uso no comercial), que combina modelos de servicios meteorológicos nacionales y del ECMWF. Sólo recibe la coordenada redondeada a dos decimales (~1 km). El nombre de la ciudad lo da el servicio de geocodificación del teléfono.

## Compilar

Requiere JDK 17+ y el SDK de Android 36 (`ANDROID_HOME`).

```
./gradlew testDebugUnitTest   # pruebas; capturas en app/build/capturas
./gradlew assembleRelease     # app/build/outputs/apk/release
```

Para firmar con una clave propia (alias `cielo`): `CIELO_KEYSTORE` y `CIELO_KEYSTORE_PASS`. Android sólo actualiza la app si la firma es la misma.

Los iconos, fondos y diseños del widget los genera `python3 tools/recursos.py`.
