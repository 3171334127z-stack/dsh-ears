package com.dsh.ears

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dsh.ears.asr.ModelSpec
import com.dsh.ears.service.AudioCaptureService
import com.dsh.ears.ui.MainViewModel
import com.dsh.ears.ui.screens.HistoryScreen
import com.dsh.ears.ui.screens.ListenScreen
import com.dsh.ears.ui.screens.ModelsScreen
import com.dsh.ears.ui.screens.SettingsScreen
import com.dsh.ears.ui.theme.DshColors
import com.dsh.ears.ui.theme.DshEarsTheme
import com.dsh.ears.util.CrashReporter

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            DshEarsTheme {
                val statusSnapshot by viewModel.listeningStatus.collectAsStateWithLifecycle()
                val contextSnapshot by viewModel.contextSnapshot.collectAsStateWithLifecycle()
                val telemetry by viewModel.telemetry.collectAsStateWithLifecycle()
                val modelStates by viewModel.modelStates.collectAsStateWithLifecycle()
                val vadReady by viewModel.vadReady.collectAsStateWithLifecycle()
                val bridgeStatus by viewModel.bridgeStatus.collectAsStateWithLifecycle()
                val settings by viewModel.settings.collectAsStateWithLifecycle()
                val historyEntries by viewModel.historyEntries.collectAsStateWithLifecycle()
                val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
                val languageFilter by viewModel.languageFilter.collectAsStateWithLifecycle()

                var selectedTab by remember { mutableIntStateOf(0) }
                var pendingImportSpec by remember { mutableStateOf<ModelSpec?>(null) }
                var crashDialogText by remember {
                    mutableStateOf(CrashReporter.readUnreadCrash(this@MainActivity))
                }
                val snackbarHostState = remember { SnackbarHostState() }
                val clipboard = LocalClipboardManager.current

                LaunchedEffect(Unit) {
                    viewModel.toastMessage.collect { msg ->
                        snackbarHostState.showSnackbar(msg)
                    }
                }

                // Step 2 of startup order: MediaProjection consent callback starts Foreground Service
                val projectionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartActivityForResult()
                ) { result ->
                    if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                        val intent = AudioCaptureService.startIntent(
                            this@MainActivity,
                            result.resultCode,
                            result.data!!,
                        )
                        ContextCompat.startForegroundService(this@MainActivity, intent)
                    } else {
                        viewModel.cancelConsent()
                        viewModel.notifyMessage("已取消系统音频捕获授权")
                    }
                }

                fun launchMediaProjectionConsent() {
                    if (!viewModel.requestConsentTransition()) {
                        viewModel.notifyMessage("当前状态无法发起新的捕获授权")
                        return
                    }
                    val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    projectionLauncher.launch(manager.createScreenCaptureIntent())
                }

                // Step 1 of startup order: request RECORD_AUDIO & POST_NOTIFICATIONS before MediaProjection
                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) { grants ->
                    val audioGranted = grants[Manifest.permission.RECORD_AUDIO] == true ||
                        ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.RECORD_AUDIO,
                        ) == PackageManager.PERMISSION_GRANTED
                    if (audioGranted) {
                        launchMediaProjectionConsent()
                    } else {
                        viewModel.notifyMessage("需要录音权限（RECORD_AUDIO）才能通过 AudioRecord 接收系统音频流")
                    }
                }

                val folderImportLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocumentTree()
                ) { uri ->
                    val spec = pendingImportSpec
                    pendingImportSpec = null
                    if (uri != null && spec != null) {
                        viewModel.importModel(spec, uri)
                    }
                }

                fun startListeningFlow() {
                    if (!viewModel.isSelectedModelReady()) {
                        selectedTab = 1
                        viewModel.notifyMessage("请先下载或导入所选 ASR 模型")
                        return
                    }
                    val needed = mutableListOf<String>()
                    if (ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.RECORD_AUDIO,
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        needed.add(Manifest.permission.RECORD_AUDIO)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.POST_NOTIFICATIONS,
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        needed.add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    if (needed.isNotEmpty()) {
                        permissionLauncher.launch(needed.toTypedArray())
                    } else {
                        launchMediaProjectionConsent()
                    }
                }

                val selectedSpec = viewModel.selectedModelSpec()
                val isModelReady = modelStates[settings.selectedModelId] is com.dsh.ears.asr.ModelInstallState.Ready

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = DshColors.Background,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    bottomBar = {
                        NavigationBar(containerColor = DshColors.Surface) {
                            val navItems = listOf(
                                Triple(0, "监听", Icons.Outlined.GraphicEq),
                                Triple(1, "模型", Icons.Outlined.Memory),
                                Triple(2, "历史", Icons.Outlined.History),
                                Triple(3, "设置", Icons.Outlined.Settings),
                            )
                            navItems.forEach { (idx, label, icon) ->
                                NavigationBarItem(
                                    selected = selectedTab == idx,
                                    onClick = { selectedTab = idx },
                                    icon = { Icon(icon, contentDescription = label) },
                                    label = { Text(label) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = DshColors.Mint,
                                        selectedTextColor = DshColors.Mint,
                                        indicatorColor = DshColors.MintDim,
                                        unselectedIconColor = DshColors.TextMuted,
                                        unselectedTextColor = DshColors.TextMuted,
                                    ),
                                )
                            }
                        }
                    },
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        when (selectedTab) {
                            0 -> ListenScreen(
                                statusSnapshot = statusSnapshot,
                                contextSnapshot = contextSnapshot,
                                telemetry = telemetry,
                                selectedModel = selectedSpec,
                                isModelReady = isModelReady,
                                onStartClick = ::startListeningFlow,
                                onPauseClick = {
                                    startService(
                                        AudioCaptureService.controlIntent(
                                            this@MainActivity,
                                            AudioCaptureService.ACTION_PAUSE,
                                        )
                                    )
                                },
                                onResumeClick = {
                                    startService(
                                        AudioCaptureService.controlIntent(
                                            this@MainActivity,
                                            AudioCaptureService.ACTION_RESUME,
                                        )
                                    )
                                },
                                onStopClick = {
                                    startService(
                                        AudioCaptureService.controlIntent(
                                            this@MainActivity,
                                            AudioCaptureService.ACTION_STOP,
                                        )
                                    )
                                },
                                onResetError = viewModel::resetFromError,
                                onNavigateToModels = { selectedTab = 1 },
                                onCopyToast = viewModel::notifyMessage,
                            )

                            1 -> ModelsScreen(
                                vadReady = vadReady,
                                modelStates = modelStates,
                                selectedModelId = settings.selectedModelId,
                                onDownload = viewModel::downloadModel,
                                onImportLocal = { spec ->
                                    pendingImportSpec = spec
                                    folderImportLauncher.launch(null)
                                },
                                onSelect = { spec -> viewModel.selectModel(spec.id) },
                                onDelete = viewModel::deleteModel,
                            )

                            2 -> HistoryScreen(
                                entries = historyEntries,
                                searchQuery = searchQuery,
                                languageFilter = languageFilter,
                                rollingSummary = contextSnapshot.rollingSummary,
                                onSearchChange = viewModel::setSearchQuery,
                                onLanguageFilterChange = viewModel::setLanguageFilter,
                                onCopyContextJson = {
                                    clipboard.setText(AnnotatedString(viewModel.formatContextJson()))
                                    viewModel.notifyMessage("已复制 Context Store JSON")
                                },
                                onDeleteEntry = viewModel::deleteHistoryEntry,
                                onClearAll = viewModel::clearAllHistory,
                                onCopyToast = viewModel::notifyMessage,
                            )

                            3 -> SettingsScreen(
                                settings = settings,
                                bridgeStatus = bridgeStatus,
                                onLanguageChange = viewModel::setLanguage,
                                onSaveHistoryChange = viewModel::setSaveHistory,
                                onBridgeEnabledChange = viewModel::setBridgeEnabled,
                                onRegenerateToken = viewModel::regenerateBridgeToken,
                                onVadThresholdChange = viewModel::setVadThreshold,
                                onNumThreadsChange = viewModel::setNumThreads,
                                onCopyToast = viewModel::notifyMessage,
                            )
                        }
                    }
                }

                crashDialogText?.let { report ->
                    AlertDialog(
                        onDismissRequest = {
                            CrashReporter.markRead(this@MainActivity)
                            crashDialogText = null
                        },
                        containerColor = DshColors.SurfaceElevated,
                        title = { Text("检测到上次异常堆栈", color = DshColors.Coral) },
                        text = {
                            Box(
                                modifier = Modifier.verticalScroll(rememberScrollState())
                            ) {
                                Text(
                                    text = report,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace
                                    ),
                                    color = DshColors.TextPrimary,
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(report))
                                    viewModel.notifyMessage("已复制崩溃日志")
                                }
                            ) { Text("复制日志", color = DshColors.Mint) }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = {
                                    CrashReporter.clear(this@MainActivity)
                                    crashDialogText = null
                                }
                            ) { Text("清除并关闭") }
                        },
                    )
                }
            }
        }
    }
}
