package app.kino.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kino.BuildConfig
import app.kino.data.local.AppDarkMode
import app.kino.data.local.KinoSettings
import app.kino.data.local.KinoSettingsManager
import app.kino.data.providers.StreamResolver
import app.kino.data.tmdb.TmdbClient
import app.kino.ui.state.HomeCache
import app.kino.ui.theme.KinoTopAppBar
import app.kino.ui.theme.LocalBottomChromePadding
import app.kino.ui.theme.isPlatformSupportDynamicTheme
import app.kino.ui.theme.kinoHazeSource
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settingsManager: KinoSettingsManager,
    streamResolver: StreamResolver,
    tmdbClient: TmdbClient,
) {
    val settings by settingsManager.settings.collectAsState()
    val supportsDynamicTheme = isPlatformSupportDynamicTheme()
    val bottomChromePadding = LocalBottomChromePadding.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var showResetDialog by remember { mutableStateOf(false) }
    var showTmdbDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            KinoTopAppBar(
                title = {
                    Text(
                        text = "Ajustes",
                        fontWeight = FontWeight.Black,
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
            )
        },
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(bottom = bottomChromePadding + 12.dp),
            ) { data ->
                Snackbar(snackbarData = data, shape = RoundedCornerShape(12.dp))
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .kinoHazeSource(MaterialTheme.colorScheme.background)
                .padding(top = padding.calculateTopPadding()),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 12.dp,
                bottom = bottomChromePadding + 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // --- APARIENCIA (idéntico a Yokan) ---
            item("appearance") {
                SettingsSection(
                    title = "Apariencia",
                    icon = {
                        Icon(
                            imageVector = Icons.Rounded.Palette,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                ) {
                    SettingsChoiceBlock(
                        title = "Tema de la aplicación",
                        subtitle = "Elige entre modo oscuro, claro o seguir el sistema",
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                AppDarkMode.AUTO to "Sistema",
                                AppDarkMode.DARK to "Oscuro",
                                AppDarkMode.LIGHT to "Claro",
                            ).forEach { (mode, label) ->
                                SettingsOptionPill(
                                    label = label,
                                    selected = settings.darkMode == mode,
                                    onClick = { settingsManager.setDarkMode(mode) },
                                )
                            }
                        }
                    }

                    SettingsDivider()

                    val amoledEnabled = settings.darkMode != AppDarkMode.LIGHT
                    SettingsSwitchRow(
                        title = "Negro puro AMOLED",
                        subtitle = "Usa fondo negro absoluto en modo oscuro",
                        checked = settings.useBlackBackground,
                        enabled = amoledEnabled,
                        onCheckedChange = { settingsManager.setUseBlackBackground(it) },
                    )

                    if (supportsDynamicTheme) {
                        SettingsDivider()
                        SettingsSwitchRow(
                            title = "Color dinámico (Material You)",
                            subtitle = "Adapta los acentos al fondo de pantalla (Android 12+)",
                            checked = settings.useDynamicTheme,
                            onCheckedChange = { settingsManager.setUseDynamicTheme(it) },
                        )
                    }

                    if (!settings.useDynamicTheme || !supportsDynamicTheme) {
                        SettingsDivider()
                        SettingsChoiceBlock(
                            title = "Color de acento",
                            subtitle = "Personaliza el tono principal de botones e indicadores",
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                KinoSettings.SEED_COLOR_PRESETS.forEach { preset ->
                                    val selected = settings.seedColorLong == preset.colorLong
                                    val checkTint = if (preset.color.luminance() > 0.5f) Color.Black else Color.White
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(preset.color)
                                            .then(
                                                if (selected) {
                                                    Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                                } else Modifier,
                                            )
                                            .clickable { settingsManager.setSeedColor(preset.colorLong) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (selected) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = preset.name,
                                                tint = checkTint,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SettingsDivider()

                    SettingsSwitchRow(
                        title = "Efecto cristal esmerilado",
                        subtitle = "Difumina el contenido detrás de las barras de navegación",
                        checked = settings.enableFrostedGlass,
                        onCheckedChange = { settingsManager.setEnableFrostedGlass(it) },
                    )
                }
            }

            // --- REPRODUCTOR ---
            item("player") {
                SettingsSection(
                    title = "Reproductor",
                    icon = {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                ) {
                    SettingsChoiceBlock(
                        title = "Botón de salto rápido",
                        subtitle = "Segundos que adelanta el botón rápido (ideal para intros)",
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(15, 30, 85, 90).forEach { sec ->
                                SettingsOptionPill(
                                    label = "+${sec}s",
                                    selected = settings.skipSeconds == sec,
                                    onClick = { settingsManager.setSkipSeconds(sec) },
                                )
                            }
                        }
                    }

                    SettingsDivider()

                    SettingsSwitchRow(
                        title = "Siguiente episodio automático",
                        subtitle = "Avanza al siguiente episodio de la temporada al finalizar",
                        checked = settings.autoPlayNextEpisode,
                        onCheckedChange = { settingsManager.setAutoPlayNextEpisode(it) },
                    )

                    SettingsDivider()

                    SettingsSwitchRow(
                        title = "Ventana flotante (PiP)",
                        subtitle = "Continúa reproduciendo en miniatura al salir de la app",
                        checked = settings.enablePip,
                        onCheckedChange = { settingsManager.setEnablePip(it) },
                    )
                }
            }

            // --- PROVEEDORES LATINO ---
            item("providers") {
                SettingsSection(
                    title = "Proveedores (Solo Español Latino)",
                    icon = {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                ) {
                    SettingsSwitchRow(
                        title = "LaMovie",
                        subtitle = "lamovie.org y espejo lamovie.la (películas y series)",
                        checked = settings.enableLaMovie,
                        onCheckedChange = {
                            settingsManager.setEnableLaMovie(it)
                            streamResolver.clearAllCaches()
                        },
                    )
                    SettingsDivider()
                    SettingsSwitchRow(
                        title = "CineCalidad",
                        subtitle = "cinecalidad.org (catálogo HD en Latino)",
                        checked = settings.enableCineCalidad,
                        onCheckedChange = {
                            settingsManager.setEnableCineCalidad(it)
                            streamResolver.clearAllCaches()
                        },
                    )
                    SettingsDivider()
                    SettingsSwitchRow(
                        title = "Hackstore",
                        subtitle = "hackstore.is (servidores directos Latino)",
                        checked = settings.enableHackstore,
                        onCheckedChange = {
                            settingsManager.setEnableHackstore(it)
                            streamResolver.clearAllCaches()
                        },
                    )
                    SettingsDivider()
                    SettingsSwitchRow(
                        title = "Ruta rápida por TMDB ID",
                        subtitle = "Resolución directa en paralelo para máxima velocidad",
                        checked = settings.enableVideoAppFastPath,
                        onCheckedChange = {
                            settingsManager.setEnableVideoAppFastPath(it)
                            streamResolver.clearAllCaches()
                        },
                    )
                    SettingsDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                streamResolver.clearAllCaches()
                                tmdbClient.clearCache()
                                scope.launch { snackbarHostState.showSnackbar("Caché de enlaces limpiada") }
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteSweep,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Column {
                            Text(
                                text = "Limpiar caché de enlaces",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = "Fuerza a re-extraer servidores nuevos en la próxima reproducción",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // --- CATÁLOGO TMDB ---
            item("tmdb") {
                SettingsSection(
                    title = "Catálogo TMDB",
                    icon = {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                ) {
                    val hasKey = settings.effectiveTmdbApiKey.isNotBlank()
                    val keySource = when {
                        settings.customTmdbApiKey.isNotBlank() -> "Clave personalizada configurada"
                        BuildConfig.TMDB_API_KEY.isNotBlank() -> "Clave integrada en la compilación"
                        else -> "Sin configurar (requerida para el catálogo)"
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showTmdbDialog = true }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "API Key de TMDB",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = keySource,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (hasKey) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            )
                        }
                        TextButton(onClick = { showTmdbDialog = true }) {
                            Text("Editar")
                        }
                    }
                }
            }

            // --- ACERCA DE ---
            item("about") {
                SettingsSection(
                    title = "Acerca de Kino",
                    icon = {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(
                                text = "Kino",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "Películas y series en Español Latino",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                text = "v${BuildConfig.VERSION_NAME}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }

                    SettingsDivider()

                    Box(modifier = Modifier.padding(16.dp)) {
                        OutlinedButton(
                            onClick = { showResetDialog = true },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Restablecer ajustes predeterminados")
                        }
                    }
                }
            }
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("Restablecer ajustes") },
            text = { Text("Se restaurarán el tema AMOLED, los colores y las opciones del reproductor a sus valores iniciales.") },
            confirmButton = {
                Button(
                    onClick = {
                        settingsManager.resetToDefaults()
                        showResetDialog = false
                    },
                ) {
                    Text("Restablecer")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) { Text("Cancelar") }
            },
        )
    }

    if (showTmdbDialog) {
        var input by remember { mutableStateOf(settings.customTmdbApiKey) }
        AlertDialog(
            onDismissRequest = { showTmdbDialog = false },
            title = { Text("API Key de TMDB") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Pega tu clave v3 o Read Access Token de TMDB. Déjalo vacío para usar la clave incluida en la compilación.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        singleLine = true,
                        placeholder = { Text("API Key o Token") },
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        settingsManager.setCustomTmdbApiKey(input)
                        tmdbClient.clearCache()
                        HomeCache.invalidateCatalog()
                        showTmdbDialog = false
                        scope.launch { snackbarHostState.showSnackbar("Clave TMDB actualizada") }
                    },
                ) {
                    Text("Guardar")
                }
            },
            dismissButton = {
                TextButton(onClick = { showTmdbDialog = false }) { Text("Cancelar") }
            },
        )
    }
}

@Composable
private fun SettingsSection(
    title: String,
    icon: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 4.dp),
        ) {
            icon()
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(content = content)
        }
    }
}

@Composable
private fun SettingsChoiceBlock(
    title: String,
    subtitle: String,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        content()
    }
}

@Composable
private fun SettingsOptionPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = if (!selected) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)) else null,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
    )
}
