# Tripper Plus

App Android propia para el **Tripper Pod** de Royal Enfield (la pantallita redonda de navegación, Bluetooth `RE_DISP`).
Hace lo mismo que la app oficial y suma cosas que la oficial no muestra.

> Proyecto personal e independiente, sin relación con Royal Enfield. No toca el firmware del Tripper:
> solo le manda por Bluetooth los mismos tipos de mensajes que manda la app oficial.

## Qué hace

- **Navegación giro a giro** desde Google Maps, OsmAnd, Organic Maps, CoMaps o Waze. Lee la notificación de navegación
  y manda al Tripper el ícono de la maniobra, la distancia, la rotonda con número de salida y el anillo que se va
  llenando al acercarte.
- **Línea de abajo configurable** durante la navegación: hora de llegada, tiempo restante, distancia restante o
  velocidad GPS (experimento).
- **Sin navegación**, elegís qué muestra el Tripper:
  - Reloj (como la app original).
  - **Velocímetro GPS** en el número grande y km del viaje abajo (experimento: el número se ve con la unidad "m").
  - Brújula.
  - **Explorador de íconos**: recorre los 256 códigos de ícono para descubrir qué tiene grabado el Tripper.
- Día/noche automático o manual.
- Llamada entrante (ícono + últimos 3 dígitos), aviso de batería baja, saludo al conectar y conexión automática.
- Sección de diagnóstico (oculta) con todo lo que se manda y recibe.

## Qué no se puede

El Tripper Pod solo dibuja los íconos que trae grabados y algunos números. No acepta texto libre, imágenes ni mapas.

## Instalar

1. En el teléfono, abrí la sección **Releases** de este repo y bajá `tripper-plus.apk` del build más nuevo.
2. Abrilo; Android va a pedir permitir "instalar apps desconocidas" para el navegador.
3. Abrí Tripper Plus, aceptá Bluetooth, ubicación y notificaciones.
4. Tocá el aviso amarillo y activá el **acceso a notificaciones** para Tripper Plus (lo necesita para leer las
   indicaciones de Google Maps).
5. **Cerrá la app oficial de Royal Enfield** (o desconectala): el Tripper acepta un solo teléfono a la vez.
6. Prendé el contacto de la moto y, dentro de los 30 segundos, tocá **Conectar al Tripper**.
7. La primera vez el Tripper muestra un PIN de 6 dígitos: escribilo en la app.

Si no conecta: apagá y prendé el contacto (el Tripper solo se anuncia unos 30 segundos al encender).

## Cómo está hecho

- `protocol/`: el protocolo del Tripper en Kotlin puro, con tests (paquetes de 20 bytes, CRC-16/CCITT-FALSE, PIN,
  hora, navegación, brújula, parser de indicaciones en español e inglés).
- `app/`: la app Android (Bluetooth LE, servicio en primer plano, lector de notificaciones, GPS).
- `.github/workflows/build.yml`: GitHub Actions corre los tests, compila el APK y lo publica en Releases.

El APK se firma con `app/tripper-sideload.keystore`, una clave descartable que está en el repo a propósito para que
cada build se instale encima de la anterior. Sirve solo para instalar a mano, no para Play Store.

## Créditos del protocolo

Basado en la documentación pública de la comunidad:
[OpenTripper](https://github.com/OSolerHugo/opentripper) (MIT) y
[WazeTripper](https://github.com/DidoDes/wazetripper) (Apache-2.0). El código de este repo es propio.

## Neumáticos (sensores Bluetooth de presión)

Botón **🛞 Neumáticos** en la pantalla principal. Funciona con tapitas de válvula **BLE** (no con kits de 433 MHz con pantalla propia).
La app escucha lo que transmiten, sin emparejar. Se asigna cada sensor a la rueda delantera o trasera y se elige la presión ideal
(Hunter 350: 29 psi adelante, 33 psi atrás). Si una rueda baja más de 15 %, el Tripper muestra el ícono de peligro con la presión,
la flechita chica a la izquierda (delantera) o derecha (trasera) y abajo la presión ideal. Con "Ordenador de viaje" las presiones
también rotan en la línea de abajo.

Formato soportado: el de las tapitas chinas más comunes (app "TPMSII", datos de fabricante 0x0100, dirección 80..83 EA CA).
Para otras marcas, la pantalla de neumáticos muestra un registro crudo de lo que se escucha: con una captura se agrega el formato.

## Motor (OBD)

Botón **🔧 Motor (OBD)**. Usa un lector **ELM327 Bluetooth** (clásico o BLE) enchufado al conector de diagnóstico de la moto
(en la Hunter 350 hace falta el cable adaptador del conector de Royal Enfield a OBD-II de 16 pines).

- Lectores clásicos: emparejar antes en Ajustes de Android > Bluetooth (PIN 1234 o 0000). BLE: botón "Buscar".
- Muestra en vivo lo que el ECU informe: RPM, velocidad del ECU, temperatura de motor/aceite, voltaje, acelerador, carga,
  presión y temperatura de admisión, avance, tiempo desde el arranque. Lee códigos de falla guardados (03) y pendientes (07).
- **Solo lectura**: la app nunca borra códigos ni escribe en el ECU (la consola bloquea esos comandos).
- En el Tripper: RPM (en miles, "4.2"), temperatura y voltaje rotan en el ordenador de viaje; el velocímetro usa la velocidad del
  ECU si está disponible. Avisos: falla de carga (ícono de batería con el voltaje), temperatura alta (peligro con °C, límite
  configurable) y fallas guardadas (peligro con la cantidad).
