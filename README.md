<div align="center">

<img src=".github/assets/logo.png" alt="Kino Logo" width="120" height="120" />

# Kino

**Cliente nativo de películas y series para Android en Español Latino con diseño Material 3 AMOLED estilo Yokan y reproducción web directa.**

</div>

## Características

- **Interfaz idéntica a Yokan**: Fondo negro puro AMOLED (`#000000`), acento lavanda Material 3 (`#6750A4`) personalizable con 7 presets y Material You, efecto cristal esmerilado (**Haze**), carrusel hero centrado, fila *"Continuar viendo"*, grilla adaptativa 3 columnas y ficha técnica con backdrop difuminado.
- **Catálogo completo TMDB en Español Latino (`es-MX`)**: Películas, series, tendencias semanales, populares, sagas/colecciones, reparto, búsqueda en tiempo real, filtros por tipo/género/nota/estrenos, temporadas y episodios.
- **Solo Español Latino (Streaming Web Directo)**:
  - **LaMovie** (`lamovie.org` + espejo `lamovie.la`)
  - **CineCalidad** (`cinecalidad.org`)
  - **Hackstore** (`hackstore.is`)
  - **Ruta directa por TMDB ID** (`videoapp.zip`)
  - Extractores directos integrados sin WebView ni anuncios: **Vimeos** (HLS multi-calidad con cabecera `X-XVS-Playback`), **VideoApp**, **Voe**, **VidHide/Filemoon/StreamWish** y **StreamTape**.
  - Resolución paralela con sonda HTTP, caché TTL en memoria y *failover* automático.
- **Reproductor Nativo Media3 (ExoPlayer)**:
  - Selección estricta de pista de audio **Español Latino** (`es-419` / `es-MX` / `es` / `spa`) sin subtítulos por defecto.
  - Gestos táctiles (brillo, volumen, búsqueda deslizando, doble toque `±10s`), candado, selector de calidad HLS, velocidad (`0.75x–2.0x`), salto rápido (`+85s`), cambio de fuente en caliente, ventana flotante (**PiP**) y auto-siguiente episodio.

## Compilación en GitHub Actions

El proyecto está listo para compilar APKs firmados en **GitHub Actions** (`.github/workflows/android-release.yml`).

### Secrets recomendados en tu repositorio de GitHub (`Settings → Secrets and variables → Actions`)

1. **`TMDB_API_KEY`**: Tu API Key gratuita de TMDB (v3 o Read Access Token). *(También se puede ingresar o cambiar dentro de la app en **Ajustes → Catálogo TMDB**).*
2. *(Opcional, para actualizaciones sin desinstalar)*:
   - `ANDROID_KEYSTORE_BASE64`
   - `ANDROID_KEYSTORE_PASSWORD`
   - `ANDROID_KEY_ALIAS`
   - `ANDROID_KEY_PASSWORD`

### Generar release automático

```bash
git tag v1.0.0
git push origin main --tags
```
