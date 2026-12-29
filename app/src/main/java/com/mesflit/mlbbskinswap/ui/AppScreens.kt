package com.mesflit.mlbbskinswap.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SettingsEthernet
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mesflit.mlbbskinswap.BuildConfig
import com.mesflit.mlbbskinswap.engine.ActiveSwapRecord
import com.mesflit.mlbbskinswap.engine.HeroInfo
import com.mesflit.mlbbskinswap.engine.SkinInfo
import com.mesflit.mlbbskinswap.engine.SwapOptions
import com.mesflit.mlbbskinswap.transport.ShizukuStatus
import com.mesflit.mlbbskinswap.ui.theme.LocalSemanticColors

private enum class PickerSheetType {
    HERO,
    FROM_SKIN,
    TO_SKIN,
}

private const val GITHUB_REPO_URL = "https://github.com/mesflit/mlbb-skin-swap"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MlbbSkinSwapApp(viewModel: MainViewModel) {
    val state by viewModel.uiState.collectAsState()
    val s = state.strings
    val snackbarHostState = remember { SnackbarHostState() }
    val semantic = LocalSemanticColors.current

    var activePicker by remember { mutableStateOf<PickerSheetType?>(null) }
    var restoreConfirmTarget by remember { mutableStateOf<Pair<String?, Boolean>?>(null) }

    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
                title = {
                    Column {
                        Text(
                            text = s.appTitle,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = if (state.isConnected) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                                contentDescription = null,
                                tint = if (state.isConnected) semantic.success else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = state.connectionMessage.ifBlank { s.notConnected },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.isConnected) semantic.success else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.toggleTheme() },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = if (state.darkTheme) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                            contentDescription = if (state.darkTheme) s.switchToLight else s.switchToDark,
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp,
            ) {
                val navColors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primary,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                NavigationBarItem(
                    selected = state.selectedTab == AppTab.SWAP,
                    onClick = { viewModel.selectTab(AppTab.SWAP) },
                    icon = { Icon(Icons.Outlined.AutoFixHigh, contentDescription = null) },
                    label = { Text(s.tabSwap, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    colors = navColors,
                )
                NavigationBarItem(
                    selected = state.selectedTab == AppTab.ACTIVE,
                    onClick = { viewModel.selectTab(AppTab.ACTIVE) },
                    icon = { Icon(Icons.Outlined.Inventory2, contentDescription = null) },
                    label = {
                        val count = state.activeSwaps.size
                        Text(
                            if (count > 0) "${s.tabActive} ($count)" else s.tabActive,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    colors = navColors,
                )
                NavigationBarItem(
                    selected = state.selectedTab == AppTab.CONNECTION,
                    onClick = { viewModel.selectTab(AppTab.CONNECTION) },
                    icon = { Icon(Icons.Outlined.SettingsEthernet, contentDescription = null) },
                    label = { Text(s.tabConnect, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    colors = navColors,
                )
                NavigationBarItem(
                    selected = state.selectedTab == AppTab.ABOUT,
                    onClick = { viewModel.selectTab(AppTab.ABOUT) },
                    icon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                    label = { Text(s.tabAbout, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    colors = navColors,
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
        ) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            if (state.isBusy) {
                ProgressBanner(
                    step = state.progressStep,
                    progress = state.progressValue,
                    detail = state.progressDetail,
                )
            }

            if (state.errorMessage != null) {
                ErrorBanner(
                    message = state.errorMessage!!,
                    dismissLabel = s.close,
                    onDismiss = { viewModel.dismissError() },
                )
            }

            when (state.selectedTab) {
                AppTab.SWAP -> SwapTabContent(
                    state = state,
                    s = s,
                    onOpenHeroPicker = { activePicker = PickerSheetType.HERO },
                    onOpenFromSkinPicker = { activePicker = PickerSheetType.FROM_SKIN },
                    onOpenToSkinPicker = { activePicker = PickerSheetType.TO_SKIN },
                    onUpdateOptions = { viewModel.updateOptions(it) },
                    onApplySwap = { viewModel.applySelectedSwap() },
                    onGoToConnection = { viewModel.selectTab(AppTab.CONNECTION) },
                    onSyncNow = { viewModel.syncTables(force = false) },
                )

                AppTab.ACTIVE -> ActiveSwapsTabContent(
                    swaps = state.activeSwaps,
                    s = s,
                    isBusy = state.isBusy,
                    onRestoreOne = { id -> restoreConfirmTarget = id to false },
                    onRestoreAll = { restoreConfirmTarget = null to true },
                )

                AppTab.CONNECTION -> ConnectionTabContent(
                    state = state,
                    s = s,
                    onModeChange = { viewModel.setTransportMode(it) },
                    onRefreshShizuku = { viewModel.refreshShizukuStatus() },
                    onRequestShizukuPermission = { viewModel.requestShizukuPermission() },
                    onAdbHostChange = { viewModel.updateAdbHost(it) },
                    onAdbPortChange = { viewModel.updateAdbPort(it) },
                    onTestConnection = { viewModel.testConnection() },
                    onSyncTables = { viewModel.syncTables(force = true) },
                )

                AppTab.ABOUT -> AboutTabContent(
                    state = state,
                    s = s,
                    onLanguageSelect = { viewModel.setLanguage(it) },
                )
            }
        }
    }

    if (activePicker != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { activePicker = null },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            when (activePicker) {
                PickerSheetType.HERO -> HeroPickerSheet(
                    heroes = state.heroes,
                    s = s,
                    selectedId = state.selectedHero?.heroId,
                    onSelect = { hero ->
                        viewModel.selectHero(hero)
                        activePicker = null
                    },
                )

                PickerSheetType.FROM_SKIN -> SkinPickerSheet(
                    titleFmt = s.pickerFromTitleFmt,
                    skins = state.selectedHero?.skins.orEmpty(),
                    s = s,
                    selectedRid = state.fromSkin?.rid,
                    disabledRid = null,
                    onSelect = { skin ->
                        viewModel.selectFromSkin(skin)
                        activePicker = null
                    },
                )

                PickerSheetType.TO_SKIN -> SkinPickerSheet(
                    titleFmt = s.pickerToTitleFmt,
                    skins = state.selectedHero?.skins.orEmpty(),
                    s = s,
                    selectedRid = state.toSkin?.rid,
                    disabledRid = state.fromSkin?.rid,
                    onSelect = { skin ->
                        viewModel.selectToSkin(skin)
                        activePicker = null
                    },
                )

                null -> Unit
            }
        }
    }

    val pendingRestore = restoreConfirmTarget
    if (pendingRestore != null) {
        val (targetId, isAll) = pendingRestore
        AlertDialog(
            onDismissRequest = { restoreConfirmTarget = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text(if (isAll) s.dialogRestoreAllTitle else s.dialogRestoreOneTitle) },
            text = { Text(if (isAll) s.dialogRestoreAllBody else s.dialogRestoreOneBody) },
            confirmButton = {
                Button(
                    onClick = {
                        restoreConfirmTarget = null
                        viewModel.restoreSwap(targetId, isAll)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) {
                    Text(s.dialogRestoreConfirm)
                }
            },
            dismissButton = {
                TextButton(onClick = { restoreConfirmTarget = null }) {
                    Text(s.cancel)
                }
            },
        )
    }
}

private fun formatSkinMeta(skin: SkinInfo, s: AppStrings): String {
    val prefix = if (skin.isDefault) s.defaultTag else ""
    val iconPart = if (skin.skillIconCount > 0) ", ${skin.skillIconCount} ${s.skillIconsShort}" else ""
    return "${prefix}ID ${skin.rid}, ${skin.vfxCount} ${s.vfxShort}$iconPart"
}

@Composable
private fun ProgressBanner(step: String, progress: Float, detail: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = step,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${(progress * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            LinearProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.outlineVariant,
            )
            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ErrorBanner(message: String, dismissLabel: String, onDismiss: () -> Unit) {
    val semantic = LocalSemanticColors.current
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, semantic.error),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = semantic.error,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(dismissLabel, color = semantic.error)
            }
        }
    }
}

@Composable
private fun SwapTabContent(
    state: MainUiState,
    s: AppStrings,
    onOpenHeroPicker: () -> Unit,
    onOpenFromSkinPicker: () -> Unit,
    onOpenToSkinPicker: () -> Unit,
    onUpdateOptions: ((SwapOptions) -> SwapOptions) -> Unit,
    onApplySwap: () -> Unit,
    onGoToConnection: () -> Unit,
    onSyncNow: () -> Unit,
) {
    if (state.isLoadingCatalog && state.heroes.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                Text(
                    text = s.loadingCatalog,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        return
    }

    if (state.heroes.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = s.catalogEmptyTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = s.catalogEmptyBody,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    if (state.isConnected) {
                        Button(
                            onClick = onSyncNow,
                            enabled = !state.isBusy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 50.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                        ) {
                            Icon(Icons.Outlined.Sync, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(s.fetchTablesNow)
                        }
                    } else {
                        Button(
                            onClick = onGoToConnection,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 50.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                        ) {
                            Icon(Icons.Outlined.SettingsEthernet, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(s.goToConnect)
                        }
                    }
                }
            }
        }
        return
    }

    val scroll = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = s.sectionSkinSelection,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )

        SelectorCard(
            label = s.labelHero,
            value = state.selectedHero?.displayName(s.isTurkish) ?: s.selectPlaceholder,
            subtitle = state.selectedHero?.let { s.skinsAvailableFmt(it.skins.size, it.heroId) } ?: "",
            enabled = !state.isBusy,
            onClick = onOpenHeroPicker,
        )

        SelectorCard(
            label = s.labelFromSkin,
            value = state.fromSkin?.displayName(s.isTurkish) ?: s.selectPlaceholder,
            subtitle = state.fromSkin?.let { formatSkinMeta(it, s) } ?: "",
            enabled = !state.isBusy && state.selectedHero != null,
            onClick = onOpenFromSkinPicker,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.SwapVert,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = s.swapDirectionHint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SelectorCard(
            label = s.labelToSkin,
            value = state.toSkin?.displayName(s.isTurkish) ?: s.selectPlaceholder,
            subtitle = state.toSkin?.let { formatSkinMeta(it, s) } ?: "",
            enabled = !state.isBusy && state.selectedHero != null,
            onClick = onOpenToSkinPicker,
        )

        Text(
            text = s.sectionOptions,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                OptionSwitchRow(
                    title = s.optVfxTitle,
                    subtitle = s.optVfxDesc,
                    checked = state.options.includeVfx,
                    enabled = !state.isBusy,
                    onCheckedChange = { v -> onUpdateOptions { it.copy(includeVfx = v) } },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                OptionSwitchRow(
                    title = s.optSkillIconsTitle,
                    subtitle = s.optSkillIconsDesc,
                    checked = state.options.includeSkillIcons,
                    enabled = !state.isBusy,
                    onCheckedChange = { v -> onUpdateOptions { it.copy(includeSkillIcons = v) } },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                OptionSwitchRow(
                    title = s.optAudioTitle,
                    subtitle = s.optAudioDesc,
                    checked = state.options.includeAudio,
                    enabled = !state.isBusy,
                    onCheckedChange = { v -> onUpdateOptions { it.copy(includeAudio = v) } },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                OptionSwitchRow(
                    title = s.optLobbyTitle,
                    subtitle = s.optLobbyDesc,
                    checked = state.options.includeLobby,
                    enabled = !state.isBusy,
                    onCheckedChange = { v -> onUpdateOptions { it.copy(includeLobby = v) } },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                OptionSwitchRow(
                    title = s.optUiTitle,
                    subtitle = s.optUiDesc,
                    checked = state.options.includeUi,
                    enabled = !state.isBusy,
                    onCheckedChange = { v -> onUpdateOptions { it.copy(includeUi = v) } },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                OptionSwitchRow(
                    title = s.optForceStopTitle,
                    subtitle = s.optForceStopDesc,
                    checked = state.options.forceStopMlbb,
                    enabled = !state.isBusy,
                    onCheckedChange = { v -> onUpdateOptions { it.copy(forceStopMlbb = v) } },
                )
            }
        }

        val canApply = !state.isBusy &&
            state.selectedHero != null &&
            state.fromSkin != null &&
            state.toSkin != null &&
            state.fromSkin.rid != state.toSkin.rid

        Button(
            onClick = onApplySwap,
            enabled = canApply,
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 54.dp),
        ) {
            Text(
                text = s.btnApplySkin,
                style = MaterialTheme.typography.titleMedium,
            )
        }

        Text(
            text = s.swapFooterNote,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun SelectorCard(
    label: String,
    value: String,
    subtitle: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun OptionSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}

@Composable
private fun ActiveSwapsTabContent(
    swaps: List<ActiveSwapRecord>,
    s: AppStrings,
    isBusy: Boolean,
    onRestoreOne: (String) -> Unit,
    onRestoreAll: () -> Unit,
) {
    if (swaps.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = s.activeEmptyTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = s.activeEmptyBody,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = s.activeListHeaderFmt(swaps.size),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                OutlinedButton(
                    onClick = onRestoreAll,
                    enabled = !isBusy,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(s.btnRestoreAll)
                }
            }
        }

        items(swaps, key = { it.id }) { item ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = item.heroName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "${item.fromName} -> ${item.toName}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = s.activeFilesSummaryFmt(item.overwrittenFiles.size, item.createdFiles.size, item.timestamp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = { onRestoreOne(item.id) },
                        enabled = !isBusy,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(s.btnRestoreOne)
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionTabContent(
    state: MainUiState,
    s: AppStrings,
    onModeChange: (TransportMode) -> Unit,
    onRefreshShizuku: () -> Unit,
    onRequestShizukuPermission: () -> Unit,
    onAdbHostChange: (String) -> Unit,
    onAdbPortChange: (String) -> Unit,
    onTestConnection: () -> Unit,
    onSyncTables: () -> Unit,
) {
    val semantic = LocalSemanticColors.current
    val scroll = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = s.sectionConnectionMethod,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ModeButton(
                label = "Shizuku",
                selected = state.transportMode == TransportMode.SHIZUKU,
                enabled = !state.isBusy,
                onClick = { onModeChange(TransportMode.SHIZUKU) },
                modifier = Modifier.weight(1f),
            )
            ModeButton(
                label = "ADB Wi-Fi",
                selected = state.transportMode == TransportMode.ADB_WIFI,
                enabled = !state.isBusy,
                onClick = { onModeChange(TransportMode.ADB_WIFI) },
                modifier = Modifier.weight(1f),
            )
        }

        if (state.transportMode == TransportMode.SHIZUKU) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val statusText = when (state.shizukuStatus) {
                        ShizukuStatus.NOT_INSTALLED -> s.shizukuNotInstalled
                        ShizukuStatus.NOT_RUNNING -> s.shizukuNotRunning
                        ShizukuStatus.PERMISSION_NEEDED -> s.shizukuPermissionNeeded
                        ShizukuStatus.READY -> s.shizukuReady
                    }
                    val statusOk = state.shizukuStatus == ShizukuStatus.READY

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = if (statusOk) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                            contentDescription = null,
                            tint = if (statusOk) semantic.success else MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (state.shizukuStatus == ShizukuStatus.PERMISSION_NEEDED) {
                            Button(
                                onClick = onRequestShizukuPermission,
                                enabled = !state.isBusy,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                            ) {
                                Text(s.btnRequestPermission)
                            }
                        } else {
                            Button(
                                onClick = onTestConnection,
                                enabled = !state.isBusy,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp),
                            ) {
                                Text(s.btnConnectTest)
                            }
                        }
                        OutlinedButton(
                            onClick = onRefreshShizuku,
                            enabled = !state.isBusy,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = s.btnRefresh, modifier = Modifier.size(18.dp))
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(
                        text = s.shizukuGuide,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = state.adbHost,
                        onValueChange = onAdbHostChange,
                        label = { Text(s.labelHost) },
                        placeholder = { Text("127.0.0.1") },
                        singleLine = true,
                        enabled = !state.isBusy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = state.adbPort,
                        onValueChange = onAdbPortChange,
                        label = { Text(s.labelPort) },
                        placeholder = { Text("5555") },
                        singleLine = true,
                        enabled = !state.isBusy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = onTestConnection,
                        enabled = !state.isBusy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp),
                    ) {
                        Text(s.btnConnectTest)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(
                        text = s.adbGuide,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = s.sectionGameTables,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = if (state.heroes.isNotEmpty()) {
                        s.tablesReadyFmt(state.heroes.size, state.totalSkins)
                    } else {
                        s.tablesEmptyNote
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = onSyncTables,
                    enabled = !state.isBusy,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Outlined.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(s.btnUpdateTables)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun AboutTabContent(
    state: MainUiState,
    s: AppStrings,
    onLanguageSelect: (AppLanguage) -> Unit,
) {
    val context = LocalContext.current
    val scroll = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // App Identity Card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "M",
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 22.sp,
                        )
                        Text(
                            text = "S",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                            fontSize = 22.sp,
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "${s.appTitle} v${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = s.aboutSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = BuildConfig.APPLICATION_ID,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        // Language Selector Card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = s.aboutSectionLanguage,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ModeButton(
                        label = s.langSystem,
                        selected = state.language == AppLanguage.SYSTEM,
                        enabled = true,
                        onClick = { onLanguageSelect(AppLanguage.SYSTEM) },
                        modifier = Modifier.weight(1f),
                    )
                    ModeButton(
                        label = s.langEnglish,
                        selected = state.language == AppLanguage.ENGLISH,
                        enabled = true,
                        onClick = { onLanguageSelect(AppLanguage.ENGLISH) },
                        modifier = Modifier.weight(1f),
                    )
                    ModeButton(
                        label = s.langTurkish,
                        selected = state.language == AppLanguage.TURKISH,
                        enabled = true,
                        onClick = { onLanguageSelect(AppLanguage.TURKISH) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // Developer Card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = s.aboutSectionDeveloper,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = s.aboutDeveloperName,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = s.aboutDeveloperDesc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = {
                        runCatching {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_REPO_URL))
                            context.startActivity(intent)
                        }
                    },
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(s.aboutOpenGithub)
                }
            }
        }

        // Safety Notice Card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = s.aboutSectionNotice,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = s.aboutNoticeBody,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    text = s.aboutSectionCredits,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = s.aboutCreditsBody,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ModeButton(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (selected) {
        Button(
            onClick = onClick,
            enabled = enabled,
            shape = RoundedCornerShape(10.dp),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
            modifier = modifier.heightIn(min = 48.dp),
        ) {
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            shape = RoundedCornerShape(10.dp),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = modifier.heightIn(min = 48.dp),
        ) {
            Text(label, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun HeroPickerSheet(
    heroes: List<HeroInfo>,
    s: AppStrings,
    selectedId: Int?,
    onSelect: (HeroInfo) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(heroes, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) heroes
        else heroes.filter {
            it.nameEn.lowercase().contains(q) ||
                it.nameTr.lowercase().contains(q) ||
                it.heroId.toString() == q
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 320.dp, max = 560.dp)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = s.pickerHeroTitleFmt(filtered.size),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(s.pickerHeroSearch) },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            items(filtered, key = { it.heroId }) { hero ->
                val isSelected = hero.heroId == selectedId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clickable { onSelect(hero) }
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = hero.displayName(s.isTurkish),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = s.skinsAvailableFmt(hero.skins.size, hero.heroId),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Outlined.CheckCircle,
                            contentDescription = s.pickerSelectedCd,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
private fun SkinPickerSheet(
    titleFmt: (Int) -> String,
    skins: List<SkinInfo>,
    s: AppStrings,
    selectedRid: Int?,
    disabledRid: Int?,
    onSelect: (SkinInfo) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(skins, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) skins
        else skins.filter {
            it.nameEn.lowercase().contains(q) ||
                it.nameTr.lowercase().contains(q) ||
                it.rid.toString().contains(q)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 320.dp, max = 560.dp)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = titleFmt(filtered.size),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(s.pickerSkinSearch) },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            items(filtered, key = { it.rid }) { skin ->
                val isSelected = skin.rid == selectedRid
                val isDisabled = skin.rid == disabledRid
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp)
                        .clickable(enabled = !isDisabled) { onSelect(skin) }
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = skin.displayName(s.isTurkish),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = when {
                                isDisabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                isSelected -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurface
                            },
                        )
                        val suffix = if (isDisabled) s.pickerSourceDisabledSuffix else ""
                        Text(
                            text = formatSkinMeta(skin, s) + suffix,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Outlined.CheckCircle,
                            contentDescription = s.pickerSelectedCd,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}
