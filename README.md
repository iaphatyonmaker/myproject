# Vibe Music 🎵

> **Nuevo módulo:** ⚔️ **Frente de Guerra 1942** — juego de estrategia por turnos WW2 (mecánicas estilo *Glory of Generals*), en el módulo [`ww2game/`](ww2game/). APK precompilada en `apk/FrenteDeGuerra1942-debug.apk`.

Reproductor de música para Android inspirado en Poweramp, con diseño moderno (Material 3 + Jetpack Compose), tema claro/oscuro y acento dinámico basado en la portada del álbum.

## Características

- **Biblioteca completa**: canciones, álbumes (cuadrícula con portadas), artistas, carpetas y playlists propias.
- **Reproductor en segundo plano** con notificación multimedia y controles (Media3 MediaSession), compatible con audífonos bluetooth y botones del headset.
- **Cola de reproducción** visible y editable (saltar a cualquier canción).
- **Letras**: sincronizadas si existe un archivo `.lrc` junto al audio (misma carpeta, mismo nombre), o embebidas en las etiquetas del archivo (USLT en MP3, LYRICS en FLAC/M4A, vía jaudiotagger). Panel con autoscroll resaltando el verso activo.
- **Ecualizador de 5 bandas** + refuerzo de graves + virtualizador (`android.media.audiofx`), disponible en casi todos los dispositivos.
- **Diseño dinámico**: el color de la pantalla "Reproduciendo" se extrae de la portada del álbum (Palette).
- **Temas claro y oscuro**, con opción "sistema" y acento dinámico conmutable.
- **Abrir archivos externos** (cualquier audio recibido por `ACTION_VIEW` / gestor de archivos).

## Formatos soportados (nativos, sin dependencias de Google)

| Formato | Contenedor | Soporte |
|---|---|---|
| MP3 | .mp3 | ✅ |
| AAC / M4A | .m4a, .aac, .mp4 | ✅ |
| FLAC | .flac | ✅ (hasta Hi-Res según dispositivo) |
| WAV | .wav | ✅ |
| OGG Vorbis | .ogg | ✅ |
| Opus | .opus, .ogg, .webm | ✅ |
| AMR / 3GP | .3gp, .amr | ✅ |
| Matroska audio | .mkv, .webm | ✅ |
| APE, WavPack, TAK, DSD, AC3, DTS | — | 🔌 vía extensión FFmpeg (ver abajo) |

### Extensión FFmpeg opcional (formatos exóticos)

Media3 permite compilar el decodificador FFmpeg como extensión para añadir APE, WavPack, TAK, DSD, etc.:

1. Sigue la guía oficial: https://developer.android.com/media/media3/exoplayer/ffmpeg-extension
2. Añade el módulo `media3-exoplayer-ffmpeg` al proyecto y registra `DefaultMediaSourceFactory(this).setDataSourceFactory(DefaultDataSourceFactory(this, DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)))`… más `DefaultRenderersFactory(this).setEnableDecoderFallback(true).extendWith(DefaultAudioSink())` en `PlaybackService.kt`.

No es necesario para el 99% de las bibliotecas de música.

## Compatibilidad

- **Android 5.0 (API 21) → Android 14 (API 34)**. Flujo de permisos cubierto para Android 5–9 (`READ_EXTERNAL_STORAGE`), 10–12 (scoped storage vía MediaStore) y 13+ (`READ_MEDIA_AUDIO` + notificaciones).
- **Huawei / HarmonyOS**: no usa Google Play Services ni Cast; todo es AOSP/AndroidX puro, así que funciona en dispositivos Huawei sin GMS.
- Permisos declarados: `READ_MEDIA_AUDIO`, `READ_EXTERNAL_STORAGE` (≤ Android 12), `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `POST_NOTIFICATIONS`.

## Cómo compilar la APK

1. Instala **Android Studio Hedgehog (2023.1.1) o superior** y JDK 17 (viene incluido).
2. Abre la carpeta del proyecto en Android Studio (sincroniza Gradle 8.4 automáticamente).
3. `Build > Build Bundle(s)/APK(s) > Build APK(s)` → APK en `app/build/outputs/apk/debug/app-debug.apk`.

Por línea de comandos:

```bash
./gradlew assembleDebug     # APK de prueba
./gradlew assembleRelease   # requiere firmar (genera tu keystore con Android Studio)
```

## Estructura del proyecto

```
app/src/main/java/com/iacreationart/vibe/
├── MainActivity.kt              # Navegación, permisos, tema
├── VibeApp.kt                   # Application + estado del tema persistente
├── data/
│   ├── Models.kt                # Song / Album / Artist / Folder
│   ├── MediaRepository.kt       # Lectura de MediaStore
│   ├── Lyrics.kt                # Letras .lrc / embebidas (parser + loader)
│   └── PlaylistStore.kt         # Playlists en JSON local
├── playback/
│   ├── PlaybackService.kt       # Servicio Media3 + foco de audio
│   └── EqualizerManager.kt      # EQ 5 bandas + graves + virtualizador
├── player/
│   ├── PlayerViewModel.kt       # MediaController + estado de reproducción
│   └── LibraryViewModel.kt      # Biblioteca + playlists
└── ui/
    ├── theme/Theme.kt           # Material 3 claro/oscuro
    ├── components/Common.kt     # Filas, mini-player, portadas
    └── screens/                 # Library, SongList, NowPlaying (+ cola y EQ)
```

## Licencia

Uso libre del propietario del repositorio.
