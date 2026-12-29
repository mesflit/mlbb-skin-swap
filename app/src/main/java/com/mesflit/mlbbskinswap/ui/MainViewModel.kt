package com.mesflit.mlbbskinswap.ui

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mesflit.mlbbskinswap.engine.ActiveSwapRecord
import com.mesflit.mlbbskinswap.engine.HeroInfo
import com.mesflit.mlbbskinswap.engine.MlbbDatabase
import com.mesflit.mlbbskinswap.engine.SkinInfo
import com.mesflit.mlbbskinswap.engine.SkinSwapManager
import com.mesflit.mlbbskinswap.engine.SwapOptions
import com.mesflit.mlbbskinswap.transport.AdbWifiTransport
import com.mesflit.mlbbskinswap.transport.PrivilegedTransport
import com.mesflit.mlbbskinswap.transport.ShizukuStatus
import com.mesflit.mlbbskinswap.transport.ShizukuTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.File

enum class TransportMode {
    SHIZUKU,
    ADB_WIFI,
}

enum class AppTab {
    SWAP,
    ACTIVE,
    CONNECTION,
    ABOUT,
}

data class MainUiState(
    val darkTheme: Boolean = true,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val selectedTab: AppTab = AppTab.SWAP,
    val transportMode: TransportMode = TransportMode.SHIZUKU,
    val shizukuStatus: ShizukuStatus = ShizukuStatus.NOT_INSTALLED,
    val adbHost: String = "127.0.0.1",
    val adbPort: String = "5555",
    val isConnected: Boolean = false,
    val connectionMessage: String = "",
    val isLoadingCatalog: Boolean = false,
    val heroes: List<HeroInfo> = emptyList(),
    val totalSkins: Int = 0,
    val selectedHero: HeroInfo? = null,
    val fromSkin: SkinInfo? = null,
    val toSkin: SkinInfo? = null,
    val options: SwapOptions = SwapOptions(),
    val activeSwaps: List<ActiveSwapRecord> = emptyList(),
    val isBusy: Boolean = false,
    val progressStep: String = "",
    val progressValue: Float = 0f,
    val progressDetail: String = "",
    val errorMessage: String? = null,
    val snackbarMessage: String? = null,
) {
    val isTurkish: Boolean get() = language.resolveIsTurkish()
    val strings: AppStrings get() = stringsFor(isTurkish)
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = application.getSharedPreferences("mlbb_skin_swap_prefs", Context.MODE_PRIVATE)
    private val swapManager = SkinSwapManager(File(application.filesDir, "skin_swap_data"))
    private val database = MlbbDatabase(swapManager.cacheDir)
    private val adbKeyDir = File(application.filesDir, "adb_key")

    private var shizukuTransport: ShizukuTransport? = null
    private var adbTransport: AdbWifiTransport? = null

    private val initialLang = AppLanguage.fromPref(prefs.getString("app_language", "system"))

    private val _uiState = MutableStateFlow(
        MainUiState(
            darkTheme = prefs.getBoolean("dark_theme", true),
            language = initialLang,
            transportMode = if (prefs.getString("transport_mode", "SHIZUKU") == "ADB_WIFI") {
                TransportMode.ADB_WIFI
            } else {
                TransportMode.SHIZUKU
            },
            adbHost = prefs.getString("adb_host", "127.0.0.1") ?: "127.0.0.1",
            adbPort = prefs.getString("adb_port", "5555") ?: "5555",
            connectionMessage = stringsFor(initialLang.resolveIsTurkish()).notConnected,
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshShizukuStatus()
    }
    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        refreshShizukuStatus()
        if (_uiState.value.transportMode == TransportMode.SHIZUKU) {
            _uiState.update { st ->
                st.copy(isConnected = false, connectionMessage = st.strings.msgShizukuDisconnected)
            }
        }
    }
    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == ShizukuTransport.PERMISSION_REQUEST_CODE) {
            refreshShizukuStatus()
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                testConnection()
            } else {
                _uiState.update { st -> st.copy(errorMessage = st.strings.msgShizukuDenied) }
            }
        }
    }

    init {
        runCatching {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
        }
        refreshShizukuStatus()
        loadInitialData()
    }

    private fun loadInitialData() {
        viewModelScope.launch {
            val swaps = withContext(Dispatchers.IO) { swapManager.loadActiveSwaps() }
            _uiState.update { it.copy(activeSwaps = swaps) }
            if (database.hasCachedTables()) {
                loadCatalogFromCache()
            }
        }
    }

    fun refreshShizukuStatus() {
        val status = ShizukuTransport.checkStatus(getApplication())
        _uiState.update { state ->
            val s = state.strings
            val msg = if (state.transportMode == TransportMode.SHIZUKU && !state.isConnected) {
                when (status) {
                    ShizukuStatus.NOT_INSTALLED -> s.msgShizukuNotInstalled
                    ShizukuStatus.NOT_RUNNING -> s.msgShizukuNotRunning
                    ShizukuStatus.PERMISSION_NEEDED -> s.msgShizukuPermNeeded
                    ShizukuStatus.READY -> s.msgShizukuReadyIdle
                }
            } else {
                state.connectionMessage
            }
            state.copy(shizukuStatus = status, connectionMessage = msg)
        }
    }

    fun toggleTheme() {
        val next = !_uiState.value.darkTheme
        prefs.edit().putBoolean("dark_theme", next).apply()
        _uiState.update { it.copy(darkTheme = next) }
    }

    fun setLanguage(lang: AppLanguage) {
        prefs.edit().putString("app_language", lang.prefValue).apply()
        _uiState.update { st ->
            val nextStrings = stringsFor(lang.resolveIsTurkish())
            val nextConnMsg = if (!st.isConnected) nextStrings.notConnected else st.connectionMessage
            st.copy(language = lang, connectionMessage = nextConnMsg)
        }
        refreshShizukuStatus()
    }

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun setTransportMode(mode: TransportMode) {
        prefs.edit().putString("transport_mode", mode.name).apply()
        _uiState.update { st ->
            val s = st.strings
            st.copy(
                transportMode = mode,
                isConnected = false,
                connectionMessage = if (mode == TransportMode.SHIZUKU) s.msgShizukuSelected else s.msgAdbSelected,
                errorMessage = null,
            )
        }
        if (mode == TransportMode.SHIZUKU) {
            refreshShizukuStatus()
        }
    }

    fun updateAdbHost(host: String) {
        val clean = host.trim()
        prefs.edit().putString("adb_host", clean).apply()
        _uiState.update { it.copy(adbHost = clean) }
    }

    fun updateAdbPort(port: String) {
        val digits = port.filter { it.isDigit() }.take(5)
        prefs.edit().putString("adb_port", digits).apply()
        _uiState.update { it.copy(adbPort = digits) }
    }

    fun requestShizukuPermission() {
        val status = ShizukuTransport.checkStatus(getApplication())
        _uiState.update { it.copy(shizukuStatus = status) }
        val s = _uiState.value.strings
        when (status) {
            ShizukuStatus.NOT_INSTALLED -> _uiState.update { it.copy(errorMessage = s.shizukuNotInstalled) }
            ShizukuStatus.NOT_RUNNING -> _uiState.update { it.copy(errorMessage = s.shizukuNotRunning) }
            ShizukuStatus.PERMISSION_NEEDED -> {
                runCatching {
                    Shizuku.requestPermission(ShizukuTransport.PERMISSION_REQUEST_CODE)
                }.onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: s.msgShizukuDenied) }
                }
            }
            ShizukuStatus.READY -> testConnection()
        }
    }

    private fun getActiveTransport(): PrivilegedTransport {
        val st = _uiState.value
        return when (st.transportMode) {
            TransportMode.SHIZUKU -> {
                val cur = shizukuTransport
                if (cur != null) cur else ShizukuTransport(getApplication()).also { shizukuTransport = it }
            }
            TransportMode.ADB_WIFI -> {
                val host = st.adbHost.ifBlank { "127.0.0.1" }
                val port = st.adbPort.toIntOrNull()?.takeIf { it in 1..65535 }
                    ?: throw IllegalArgumentException(st.strings.msgInvalidPortError)
                adbTransport?.close()
                AdbWifiTransport(host, port, adbKeyDir).also { adbTransport = it }
            }
        }
    }

    fun testConnection() {
        if (_uiState.value.isBusy) return
        val s = _uiState.value.strings
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    progressStep = s.msgTestingConnection,
                    progressValue = 0.25f,
                    progressDetail = if (it.transportMode == TransportMode.SHIZUKU) s.msgConnectingShizuku else "${it.adbHost}:${it.adbPort}...",
                    errorMessage = null,
                )
            }
            val result = runCatching {
                val transport = getActiveTransport()
                transport.testConnection().getOrThrow()
            }
            result.fold(
                onSuccess = { msg ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            isConnected = true,
                            connectionMessage = msg,
                            snackbarMessage = s.msgConnectionSuccess,
                        )
                    }
                    if (!database.hasCachedTables() || _uiState.value.heroes.isEmpty()) {
                        syncTables(force = false)
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            isConnected = false,
                            connectionMessage = s.msgConnectionFailed,
                            errorMessage = err.message ?: s.msgConnectionFailed,
                        )
                    }
                },
            )
        }
    }

    fun syncTables(force: Boolean = true) {
        if (_uiState.value.isBusy) return
        val s = _uiState.value.strings
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    isLoadingCatalog = true,
                    progressStep = s.msgFetchingTables,
                    progressValue = 0.2f,
                    progressDetail = "Document.unity3d",
                    errorMessage = null,
                )
            }
            val result = runCatching {
                val transport = getActiveTransport()
                database.syncTables(transport, force = force) { detail ->
                    _uiState.update { st -> st.copy(progressDetail = detail, progressValue = 0.55f) }
                }
                _uiState.update { st ->
                    st.copy(
                        progressStep = s.msgParsingCatalog,
                        progressValue = 0.85f,
                        progressDetail = s.msgParsingDetail,
                    )
                }
                withContext(Dispatchers.IO) { database.loadFromCache() }
            }
            result.fold(
                onSuccess = {
                    val heroes = database.heroes
                    val prevHeroId = _uiState.value.selectedHero?.heroId
                    val chosenHero = heroes.firstOrNull { it.heroId == prevHeroId }
                        ?: heroes.firstOrNull { it.nameEn.equals("Gusion", ignoreCase = true) }
                        ?: heroes.firstOrNull()
                    val defaultFrom = chosenHero?.skins?.firstOrNull { it.isDefault } ?: chosenHero?.skins?.firstOrNull()
                    val defaultTo = chosenHero?.skins?.firstOrNull { it.rid != defaultFrom?.rid }
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            isLoadingCatalog = false,
                            isConnected = true,
                            heroes = heroes,
                            totalSkins = database.skinsByRid.size,
                            selectedHero = chosenHero,
                            fromSkin = defaultFrom,
                            toSkin = defaultTo,
                            snackbarMessage = s.msgCatalogLoadedFmt(heroes.size, database.skinsByRid.size),
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            isLoadingCatalog = false,
                            errorMessage = err.message ?: s.msgConnectionFailed,
                        )
                    }
                },
            )
        }
    }

    private fun loadCatalogFromCache() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingCatalog = true) }
            val result = runCatching {
                withContext(Dispatchers.IO) { database.loadFromCache() }
            }
            result.fold(
                onSuccess = {
                    val heroes = database.heroes
                    val chosenHero = heroes.firstOrNull { it.nameEn.equals("Gusion", ignoreCase = true) }
                        ?: heroes.firstOrNull()
                    val defaultFrom = chosenHero?.skins?.firstOrNull { it.isDefault } ?: chosenHero?.skins?.firstOrNull()
                    val defaultTo = chosenHero?.skins?.firstOrNull { it.rid != defaultFrom?.rid }
                    _uiState.update {
                        it.copy(
                            isLoadingCatalog = false,
                            heroes = heroes,
                            totalSkins = database.skinsByRid.size,
                            selectedHero = chosenHero,
                            fromSkin = defaultFrom,
                            toSkin = defaultTo,
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingCatalog = false,
                            errorMessage = err.message,
                        )
                    }
                },
            )
        }
    }

    fun selectHero(hero: HeroInfo) {
        val defaultFrom = hero.skins.firstOrNull { it.isDefault } ?: hero.skins.firstOrNull()
        val defaultTo = hero.skins.firstOrNull { it.rid != defaultFrom?.rid }
        _uiState.update {
            it.copy(
                selectedHero = hero,
                fromSkin = defaultFrom,
                toSkin = defaultTo,
                errorMessage = null,
            )
        }
    }

    fun selectFromSkin(skin: SkinInfo) {
        _uiState.update { st ->
            val nextTo = if (st.toSkin?.rid == skin.rid) {
                st.selectedHero?.skins?.firstOrNull { it.rid != skin.rid }
            } else {
                st.toSkin
            }
            st.copy(fromSkin = skin, toSkin = nextTo, errorMessage = null)
        }
    }

    fun selectToSkin(skin: SkinInfo) {
        _uiState.update { it.copy(toSkin = skin, errorMessage = null) }
    }

    fun updateOptions(transform: (SwapOptions) -> SwapOptions) {
        _uiState.update { it.copy(options = transform(it.options)) }
    }

    fun applySelectedSwap() {
        val st = _uiState.value
        if (st.isBusy) return
        val s = st.strings
        val hero = st.selectedHero ?: return
        val fromSkin = st.fromSkin ?: return
        val toSkin = st.toSkin ?: return
        if (fromSkin.rid == toSkin.rid) {
            _uiState.update { it.copy(errorMessage = s.msgSameSkinError) }
            return
        }

        val isTr = st.isTurkish
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    progressStep = s.msgPreparing,
                    progressValue = 0.02f,
                    progressDetail = "${hero.displayName(isTr)}: ${fromSkin.displayName(isTr)} -> ${toSkin.displayName(isTr)}",
                    errorMessage = null,
                )
            }
            val result = runCatching {
                val transport = getActiveTransport()
                withContext(Dispatchers.IO) {
                    swapManager.executeSwap(
                        transport = transport,
                        hero = hero,
                        fromSkin = fromSkin,
                        toSkin = toSkin,
                        options = st.options,
                        isTurkish = isTr,
                    ) { step, progress, detail ->
                        _uiState.update { cur ->
                            cur.copy(progressStep = step, progressValue = progress, progressDetail = detail)
                        }
                    }
                }
            }
            result.fold(
                onSuccess = { res ->
                    val swaps = withContext(Dispatchers.IO) { swapManager.loadActiveSwaps() }
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            isConnected = true,
                            activeSwaps = swaps,
                            snackbarMessage = s.msgSwapDoneFmt(
                                res.totalFilesPushed,
                                res.modelCount,
                                res.vfxCount,
                                res.skillIconCount,
                                res.audioCount,
                            ),
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            errorMessage = err.message ?: "Swap failed",
                        )
                    }
                },
            )
        }
    }

    fun restoreSwap(swapId: String?, restoreAll: Boolean) {
        val st = _uiState.value
        if (st.isBusy) return
        val s = st.strings
        val isTr = st.isTurkish
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    progressStep = s.msgRestoringStart,
                    progressValue = 0.05f,
                    progressDetail = if (restoreAll) s.msgRestoringAllDetail else s.msgRestoringOneDetail,
                    errorMessage = null,
                )
            }
            val result = runCatching {
                val transport = getActiveTransport()
                withContext(Dispatchers.IO) {
                    swapManager.restoreSwaps(
                        transport = transport,
                        targetSwapId = swapId,
                        restoreAll = restoreAll,
                        isTurkish = isTr,
                    ) { step, progress, detail ->
                        _uiState.update { cur ->
                            cur.copy(progressStep = step, progressValue = progress, progressDetail = detail)
                        }
                    }
                }
            }
            result.fold(
                onSuccess = { (restored, deleted) ->
                    val swaps = withContext(Dispatchers.IO) { swapManager.loadActiveSwaps() }
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            activeSwaps = swaps,
                            snackbarMessage = s.msgRestoreDoneFmt(restored, deleted),
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            errorMessage = err.message ?: "Restore failed",
                        )
                    }
                },
            )
        }
    }

    fun dismissError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    override fun onCleared() {
        super.onCleared()
        runCatching {
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
            Shizuku.removeBinderDeadListener(binderDeadListener)
            Shizuku.removeRequestPermissionResultListener(permissionResultListener)
        }
        shizukuTransport?.close()
        adbTransport?.close()
    }
}
