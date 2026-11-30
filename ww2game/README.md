# Frente de Guerra 1942 ⚔️

Juego de **estrategia por turnos** ambientado en la Segunda Guerra Mundial, con mecánicas
clásicas del género (estilo *Glory of Generals*): mapa por casillas, movimiento según
terreno, asalto y contraataque, captura de ciudades, economía, despliegue de refuerzos
y comandantes con bonificaciones. Implementado como juego HTML5 (canvas) dentro de una
WebView Android — sin dependencias externas ni servicios de Google.

Este módulo convive con `:app` (Vibe Music) en el mismo repositorio.

## Mecánicas

- **Unidades**: Infantería, Antitanque, Reconocimiento, Tanque, Artillería (fuego indirecto
  a 2-3 casillas) y Cuartel General.
- **Terreno**: llanura, bosque, montaña (imposible para vehículos), ciudad y agua. Cada
  terreno tiene coste de movimiento y bono defensivo.
- **Combate**: daño según potencia, vida restante, veteranía y terreno; contraataque cuerpo
  a cuerpo; veteranía ★ por bajas (+15% ataque, máx. 3).
- **Economía**: cada ciudad propia aporta fondos por turno; despliega unidades en tu C.G. o
  ciudades propias.
- **Comandantes**: tus tres generales están desbloqueados al **rango máximo** y se pueden
  asignar libremente a cada unidad desplegada (+60% ataque, -40% daño recibido o +3
  movimiento).
- **Fondos ilimitados** para el jugador: despliega todas las unidades que quieras en tus
  ciudades propias.
- **Dificultad alta** (por defecto, conmutable en el menú): la IA gana el doble de fondos,
  despliega tanques y artillería desde el primer turno y sus generales combaten a rango 2.
- **Campaña de 5 misiones** con objetivos variados (exterminio, resistencia, captura de
  ciudades y de Cuartel General), IA enemiga que despliega refuerzos, autoguardado por
  turno y progresión desbloqueable.

## Cómo compilar la APK

```bash
./gradlew :ww2game:assembleDebug
# -> ww2game/build/outputs/apk/debug/ww2game-debug.apk
```

También hay una APK precompilada para descarga directa en `apk/FrenteDeGuerra1942-debug.apk`.

## Pruebas

La lógica del juego (mapas, movimiento, combate, economía, IA, guardado, despliegue) está
cubierta por un banco de pruebas en Node que ejecuta el JS con stubs de DOM:

```bash
node ww2game/test/game.test.js
```

## Estructura

```
ww2game/
├── build.gradle.kts                 # módulo Android (solo android.jar, cero dependencias)
└── src/main/
    ├── AndroidManifest.xml
    ├── java/com/iaphatyonmaker/warfront1942/MainActivity.java   # WebView a pantalla completa
    ├── assets/index.html            # interfaz (HUD, menús, paneles)
    ├── assets/game.js               # motor del juego (mapa, combate, IA, campañas)
    └── res/                         # iconos y tema
```

## Licencia

Uso libre del propietario del repositorio. Arte y nombres originales; inspirado en las
mecánicas del género de estrategia por turnos.
