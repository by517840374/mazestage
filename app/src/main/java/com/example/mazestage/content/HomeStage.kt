package com.example.mazestage.content

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pico.spatial.tracking.controller.ControllerActionData
import com.pico.spatial.tracking.controller.ControllerTrackingProvider
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.OpenStageResult
import com.pico.spatial.ui.platform.containers.StageStyle
import com.example.mazestage.BuildConfig
import com.example.mazestage.MAZE_MENU_WINDOW
import com.example.mazestage.MAZE_PLAY_STAGE
import com.example.mazestage.input.MazeCommand
import com.example.mazestage.input.MazeDebugKeyboard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

internal enum class MazeScreen(val needsStage: Boolean = false) {
    PROFILES, HELP, ENTRY(true), PLAYING(true), RESULT(true), HUB(true), GALLERY, ERROR,
}

internal data class ActiveMaze(
    val profileId: String,
    val level: MazeSavedLevel,
    val layout: MazeLayout,
    val resumeAtSafePoint: Boolean = false,
)

/** Navigation and the selected run are shared by the menu window and the Stage. */
internal class MazeHomeState(context: Context) {
    val store = MazeProgressStore(context)
    private val initial = runCatching { store.snapshot() }
    var profiles by mutableStateOf(initial.getOrNull()?.profiles.orEmpty())
    var profile by mutableStateOf(initial.getOrNull()?.profile())
    var screen by mutableStateOf(
        when {
            initial.isFailure -> MazeScreen.ERROR
            profiles.isEmpty() -> MazeScreen.HELP
            else -> MazeScreen.PROFILES
        },
    )
    var error by mutableStateOf(initial.exceptionOrNull()?.message ?: "")
    var active by mutableStateOf<ActiveMaze?>(null)
    var receipt by mutableStateOf<MazeCompletionReceipt?>(null)
    var selectedGalleryReceipt by mutableStateOf<MazeCompletionReceipt?>(null)
    var helpReturnScreen by mutableStateOf(MazeScreen.PROFILES)

    fun refresh() {
        val current = store.snapshot()
        profiles = current.profiles
        profile = current.profile()
    }
    fun fail(cause: Throwable) {
        error = cause.message ?: cause.javaClass.simpleName
        active = null
        screen = MazeScreen.ERROR
    }
    fun openHelp(from: MazeScreen) {
        helpReturnScreen = from
        screen = MazeScreen.HELP
    }
    fun openLevel(selected: MazeUserProfile) {
        try {
            val chosen = store.selectProfile(selected.userId)
            val (level, layout) = loadOrCreateLevel(store, chosen)
            refresh()
            val completed = store.snapshot().profile(chosen.userId)?.receipts
                ?.lastOrNull { it.levelIndex == level.levelIndex && it.layoutHash == level.layoutHash }
            if (completed != null) {
                receipt = completed
                active = null
                screen = MazeScreen.RESULT
            } else {
                active = ActiveMaze(chosen.userId, level, layout)
                receipt = null
                screen = MazeScreen.ENTRY
            }
        } catch (cause: Throwable) { fail(cause) }
    }
    fun nextLevel() {
        try {
            val currentReceipt = requireNotNull(receipt)
            store.markReceiptViewed(requireNotNull(profile).userId, currentReceipt.receiptId)
            val currentProfile = requireNotNull(store.activeProfile())
            val oldLevel = requireNotNull(currentProfile.currentLevel)
            val (next, layout) = createNewLevel(store, currentProfile, oldLevel.levelIndex + 1)
            refresh()
            receipt = null
            active = ActiveMaze(currentProfile.userId, next, layout)
            screen = MazeScreen.ENTRY
        } catch (cause: Throwable) { fail(cause) }
    }
}

@Composable
internal fun HomeStage(home: MazeHomeState, immersive: Boolean) = with(home) {
    val navigator = LocalSpatialNavigator.current
    if (immersive) {
        DisposableEffect(Unit) {
            navigator.closeWindowContainer(MAZE_MENU_WINDOW)
            onDispose {
                if (screen.needsStage) {
                    active = null
                    screen = MazeScreen.PROFILES
                    navigator.openWindowContainer(MAZE_MENU_WINDOW)
                }
            }
        }
    }
    if (screen.needsStage != immersive) {
        LaunchedEffect(immersive) {
            if (immersive) {
                navigator.openWindowContainer(MAZE_MENU_WINDOW)
                navigator.closeStage()
            } else {
                when (val result = navigator.openStage(MAZE_PLAY_STAGE, StageStyle.Full)) {
                    is OpenStageResult.Allowed -> Unit
                    is OpenStageResult.NotAllowed -> fail(IllegalStateException("系统暂时不允许打开沉浸场景"))
                    is OpenStageResult.Error -> fail(IllegalStateException("沉浸场景打开失败（${result.code}）"))
                }
            }
        }
        if (!immersive) CenteredMenu("正在打开迷宫") {}
        return@with
    }

    when (screen) {
        MazeScreen.PROFILES -> CenteredMenu("迷宫档案") {
            Text("选择自己的档案；老用户会继续上次的地图与机关状态。")
            Spacer(Modifier.height(18.dp))
            LazyColumn(
                modifier = Modifier.weight(1f, fill = false),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(profiles, key = { it.userId }) { user ->
                    Button(onClick = { openLevel(user) }) {
                        Text("${user.displayName} · 已完成 ${user.completedCount} 关")
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Button(onClick = {
                try {
                    val created = store.createProfile("")
                    refresh()
                    openLevel(created)
                } catch (cause: Throwable) { fail(cause) }
            }) { Text("新用户 · 创建独立迷宫") }
            if (profile != null) {
                Spacer(Modifier.height(10.dp))
                Button(onClick = { screen = MazeScreen.HUB }) { Text("查看记忆中枢") }
            }
            Spacer(Modifier.height(10.dp))
            Button(onClick = { openHelp(MazeScreen.PROFILES) }) { Text("使用说明") }
        }
        MazeScreen.HELP -> CenteredMenu("使用说明") {
            MazeHelpContent()
            Spacer(Modifier.height(10.dp))
            if (helpReturnScreen == MazeScreen.PROFILES) {
                Button(onClick = { screen = MazeScreen.PROFILES }) { Text("开始探索") }
                Spacer(Modifier.height(8.dp))
            }
            Button(onClick = { screen = helpReturnScreen }) {
                Text(if (helpReturnScreen == MazeScreen.PROFILES) "返回档案" else "返回当前页面")
            }
        }
        MazeScreen.ENTRY, MazeScreen.PLAYING -> {
            val current = active
            if (current != null) {
                MazeRuntime(
                    active = current,
                    store = store,
                    playing = screen == MazeScreen.PLAYING,
                    onEnter = { screen = MazeScreen.PLAYING },
                    onResume = {
                        active = current.copy(resumeAtSafePoint = true)
                        screen = MazeScreen.PLAYING
                    },
                    onLeave = {
                        active = null
                        refresh()
                        screen = MazeScreen.PROFILES
                    },
                    onCompleted = { earned ->
                        receipt = earned
                        active = null
                        refresh()
                        screen = MazeScreen.RESULT
                    },
                    onError = ::fail,
                )
            }
        }
        MazeScreen.RESULT -> {
            val earned = receipt
            val currentProfile = profile
            if (earned != null && currentProfile != null) {
                var routeStep by remember(earned.receiptId) {
                    mutableStateOf(earned.routeCells.lastIndex.coerceAtLeast(0))
                }
                val nowLayout = remember(earned.receiptId) {
                    runCatching {
                        if (earned.layoutSnapshot.isBlank()) MazeGenerator.baseline()
                        else MazeLayoutCodec.decode(earned.layoutSnapshot)
                    }.getOrNull()
                }
                val currentRouteCell = earned.routeCells.getOrNull(routeStep)?.let(MazeRouteCell::parse)
                val routeLayer = currentRouteCell?.layer ?: MazeLayer.NOW
                val futureLayout by remember(nowLayout) { lazy { nowLayout?.let(MazeLayerVariant::future) } }
                val resultLayout = if (routeLayer == MazeLayer.FUTURE) futureLayout else nowLayout
                Box(Modifier.fillMaxSize()) {
                    if (resultLayout != null) MazeResultBackdrop(resultLayout, earned, routeLayer, routeStep)
                    CenteredMenu("迷宫已解开") {
                    Text("${currentProfile.displayName} · 第 ${earned.levelIndex} 关")
                    Text("通关印章 ${earned.layoutHash.take(8).uppercase()}  ·  记忆碎片 +${earned.fragmentAward}")
                    if (resultLayout != null) {
                        val visited = remember(earned.receiptId, routeLayer) {
                            earned.visitedCells.mapNotNull { MazeRouteCell.parse(it).gridIdIn(routeLayer) }.toSet()
                        }
                        Text("${mazeLayerLabel(routeLayer)}已探索 ${visited.size}/${resultLayout.cells.size} 格")
                        Text("有效路线判断 ${resultLayout.decisionBudget} · 最短解 ${resultLayout.minimumSolutionSteps} 步")
                        Text("静态路口 ${resultLayout.visibleJunctions} · 远程重组 ${resultLayout.reconfigurationEvents} 次")
                        Text(mazeMapPreview(resultLayout, earned, routeLayer, routeStep))
                        if (currentRouteCell != null) {
                            Text("路线回顾 ${routeStep + 1}/${earned.routeCells.size} · ${mazeLayerLabel(routeLayer)} ${currentRouteCell.gridId}")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { routeStep = (routeStep - 1).coerceAtLeast(0) }) {
                                    Text("上一步")
                                }
                                Button(onClick = {
                                    routeStep = (routeStep + 1).coerceAtMost(earned.routeCells.lastIndex)
                                }) { Text("下一步") }
                            }
                        }
                    }
                    Button(onClick = ::nextLevel) { Text("进入下一关") }
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = {
                        try {
                            store.markReceiptViewed(currentProfile.userId, earned.receiptId)
                            refresh()
                            screen = MazeScreen.HUB
                        } catch (cause: Throwable) { fail(cause) }
                    }) { Text("返回记忆中枢") }
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { screen = MazeScreen.PROFILES }) { Text("稍后继续") }
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { openHelp(MazeScreen.RESULT) }) { Text("查看使用说明") }
                    }
                }
            }
        }
        MazeScreen.HUB -> Box(Modifier.fillMaxSize()) {
            val current = profile
            if (current != null) MazeHubBackdrop(current.userId, current.completedCount)
            CenteredMenu("记忆中枢") {
              if (current != null) {
                Text("${current.displayName} · 完成 ${current.completedCount} 关 · 记忆碎片 ${current.fragments}")
                Text(hubProgress(current.completedCount))
                Spacer(Modifier.height(12.dp))
                Button(onClick = {
                    val latest = current.receipts.lastOrNull()
                    if (latest != null && current.currentLevel?.levelIndex == latest.levelIndex) {
                        receipt = latest
                        nextLevel()
                    } else openLevel(current)
                }) { Text(if (current.receipts.lastOrNull()?.levelIndex == current.currentLevel?.levelIndex) "进入下一关" else "继续当前关") }
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    selectedGalleryReceipt = current.receipts.lastOrNull()
                    screen = MazeScreen.GALLERY
                }) { Text("查看迷宫图鉴") }
              }
              Spacer(Modifier.height(8.dp))
              Button(onClick = { openHelp(MazeScreen.HUB) }) { Text("使用说明") }
              Spacer(Modifier.height(8.dp))
              Button(onClick = { screen = MazeScreen.PROFILES }) { Text("返回档案") }
            }
        }
        MazeScreen.GALLERY -> CenteredMenu("迷宫图鉴") {
            val current = profile
            current?.receipts?.asReversed()?.take(20)?.forEach { item ->
                Button(onClick = { selectedGalleryReceipt = item }) {
                    Text("第 ${item.levelIndex} 关 · ${item.layoutHash.take(8).uppercase()}")
                }
            }
            val item = selectedGalleryReceipt
            if (item != null) {
                val nowLayout = remember(item.receiptId) {
                    runCatching {
                        if (item.layoutSnapshot.isBlank()) MazeGenerator.baseline()
                        else MazeLayoutCodec.decode(item.layoutSnapshot)
                    }.getOrNull()
                }
                val layers = remember(item.receiptId) {
                    item.routeCells.map { MazeRouteCell.parse(it).layer }.distinct()
                }
                var galleryLayer by remember(item.receiptId) {
                    mutableStateOf(item.routeCells.lastOrNull()?.let(MazeRouteCell::parse)?.layer ?: MazeLayer.NOW)
                }
                val futureLayout by remember(nowLayout) { lazy { nowLayout?.let(MazeLayerVariant::future) } }
                if (layers.size > 1) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        layers.forEach { layer ->
                            Button(enabled = layer != galleryLayer, onClick = { galleryLayer = layer }) {
                                Text(mazeLayerLabel(layer))
                            }
                        }
                    }
                }
                val map = if (galleryLayer == MazeLayer.FUTURE) futureLayout else nowLayout
                if (map != null) Text(mazeMapPreview(map, item, galleryLayer))
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = { openHelp(MazeScreen.GALLERY) }) { Text("使用说明") }
            Button(onClick = { screen = MazeScreen.HUB }) { Text("返回中枢") }
        }
        MazeScreen.ERROR -> CenteredMenu("迷宫暂时无法载入") {
            Text(error)
            Text("存档保持原样，没有清除。")
            Button(onClick = {
                try {
                    refresh()
                    screen = MazeScreen.PROFILES
                } catch (cause: Throwable) { error = cause.message ?: "读取失败" }
            }) { Text("重试") }
        }
    }
}

private fun loadOrCreateLevel(store: MazeProgressStore, profile: MazeUserProfile): Pair<MazeSavedLevel, MazeLayout> {
    val level = profile.currentLevel ?: return createNewLevel(store, profile, profile.completedCount + 1)
    val layout = if (level.layoutSnapshot.isBlank()) MazeGenerator.baseline()
        else MazeLayoutCodec.decode(level.layoutSnapshot)
    require(level.layoutSnapshot.isBlank() || layout.fingerprint == level.layoutHash) { "关卡地图校验失败" }
    return level to layout
}

private fun createNewLevel(
    store: MazeProgressStore, profile: MazeUserProfile, levelIndex: Int,
): Pair<MazeSavedLevel, MazeLayout> {
    val occupied = store.usedLayoutHashes()
    val occupiedInternal = store.snapshot().profiles.flatMap { saved ->
        listOfNotNull(saved.currentLevel?.layoutSnapshot) + saved.receipts.map { it.layoutSnapshot }
    }.filter { it.isNotBlank() }.distinct().map { snapshot ->
        MazeLayoutCodec.decode(snapshot).mazeFingerprint
    }.toSet()
    val base = profile.userSeed xor (levelIndex.toLong() * -7046029254386353131L)
    for (attempt in 0 until 96) {
        val seed = base + attempt * 7919L
        val layout = runCatching { MazeGenerator.generate(seed) }.getOrNull() ?: continue
        if (layout.fingerprint in occupied || layout.mazeFingerprint in occupiedInternal) continue
        val level = MazeSavedLevel(
            levelIndex = levelIndex,
            seed = seed,
            generatorVersion = 4,
            layoutHash = layout.fingerprint,
            layoutSnapshot = MazeLayoutCodec.encode(layout),
            checkpoint = MazeCheckpoint(MazeState.T0, MazeNode.S),
            safeCellId = "entrance",
        )
        store.saveCurrentLevel(profile.userId, level)
        return level to layout
    }
    error("未能生成一张不重复且可通关的新迷宫，请重试")
}

private fun savedSafePoint(layout: MazeLayout, level: MazeSavedLevel): MazePoint {
    if (level.safeCellId.startsWith("logical:")) {
        val logicalId = level.safeCellId.removePrefix("logical:")
        MazeLogicalCells.cellForId(layout, logicalId)?.let { return it.center }
    }
    val fields = level.safeCellId.split(',')
    if (fields.size == 2) {
        val col = fields[0].toIntOrNull()
        val row = fields[1].toIntOrNull()
        layout.cells.firstOrNull { it.col == col && it.row == row }?.let { return it.center }
    }
    return layout.safePoints.getValue(level.checkpoint.safeNode)
}

@Composable
private fun MazeResultBackdrop(layout: MazeLayout, receipt: MazeCompletionReceipt, layer: MazeLayer, step: Int) {
    val map = remember(receipt.receiptId, layer) { MazeResultScene.create(layout, receipt, layer) }
    val hmd = remember(map) { HMDTrackingProvider() }
    LaunchedEffect(map, step) { map.showRouteStep(step) }
    DisposableEffect(map, hmd) {
        hmd.start()
        onDispose {
            hmd.stop()
            map.root.destroy(true)
        }
    }
    LaunchedEffect(map, hmd) {
        hmd.dataFlow.collect { data ->
            map.anchorAt(data.hmdPose.position, data.hmdPose.rotation)
        }
    }
    key(map) {
        SpatialView(modifier = Modifier.fillMaxSize(), initial = { content, _ ->
            content.addEntity(map.root)
        })
    }
}

@Composable
private fun MazeHubBackdrop(userId: String, completedCount: Int) {
    val hub = remember(userId) { MazeHubScene.create() }
    val hmd = remember(hub) { HMDTrackingProvider() }
    LaunchedEffect(hub, completedCount) { hub.showProgress(completedCount) }
    DisposableEffect(hub, hmd) {
        hmd.start()
        onDispose {
            hmd.stop()
            hub.root.destroy(true)
        }
    }
    LaunchedEffect(hub, hmd) {
        hmd.dataFlow.collect { data ->
            hub.anchorAt(data.hmdPose.position, data.hmdPose.rotation)
        }
    }
    SpatialView(modifier = Modifier.fillMaxSize(), initial = { content, _ ->
        content.addEntity(hub.root)
    })
}

@Composable
private fun MazeRuntime(
    active: ActiveMaze,
    store: MazeProgressStore,
    playing: Boolean,
    onEnter: () -> Unit,
    onResume: () -> Unit,
    onLeave: () -> Unit,
    onCompleted: (MazeCompletionReceipt) -> Unit,
    onError: (Throwable) -> Unit,
) {
    val runtimeScope = rememberCoroutineScope()
    val geometry = remember(active.layout) { MazeWorldGeometry(active.layout) }
    val futureLayout = remember(active.layout) { MazeLayerVariant.future(active.layout) }
    val futureGeometry = remember(futureLayout) { MazeWorldGeometry(futureLayout, MazeLayer.FUTURE) }
    val session = remember(active) {
        val model = MazeModel()
        val safeNode = model.restore(active.level.checkpoint)
        val initialGeometry = if (active.level.checkpoint.layer == MazeLayer.FUTURE) futureGeometry else geometry
        val initialPoint = if (active.resumeAtSafePoint) {
            savedSafePoint(initialGeometry.layout, active.level)
        } else initialGeometry.entrance.spawn
        val start = if (initialGeometry.isWalkable(initialPoint, MazeGraph.openEdges(model.state)))
            initialPoint else initialGeometry.safePoints.getValue(safeNode)
        MazeSession(
            scene = MazeScene.create(geometry, futureGeometry, initialLayer = active.level.checkpoint.layer),
            model = model,
            geometry = geometry,
            startNode = safeNode,
            startPoint = start,
            initialVisitedCells = active.level.visitedCells,
            initialRouteCells = active.level.routeCells,
            initialDynamicClosures = active.level.checkpoint.dynamicClosures,
            initialLayer = active.level.checkpoint.layer,
            initialLayerRevision = active.level.checkpoint.layerRevision,
            initialLinkStates = active.level.checkpoint.linkStates,
            initialDiscoveredHints = active.level.checkpoint.discoveredHints,
            initialOpenedLayerEffects = active.level.checkpoint.openedLayerEffects,
            saveProgress = { progress ->
                runCatching {
                    store.updateCheckpoint(active.profileId, progress.checkpoint, progress.safeCellId,
                        progress.visitedCells, progress.routeCells)
                }.onFailure(onError)
            },
            onCompleted = { progress ->
                runCatching { store.completeCurrent(active.profileId, progress) }
                    .onSuccess { earned ->
                        runtimeScope.launch {
                            delay(COMPLETION_REVEAL_MS)
                            onCompleted(earned)
                        }
                    }.onFailure(onError)
            },
            initialPace = store.snapshot().profile(active.profileId)?.walkPace ?: WalkPace.STANDARD,
            savePace = { pace -> runCatching { store.updatePace(active.profileId, pace) }.onFailure(onError) },
            futureGeometry = futureGeometry,
            enableCrossLayerEffects = active.level.generatorVersion >= 4,
        )
    }
    val hmd = remember(session) { HMDTrackingProvider() }
    val controller = remember(session) { ControllerTrackingProvider() }
    val controllerActions = remember(session) { AtomicReference<ControllerActionData?>(null) }
    var runtimeState by remember(session) { mutableStateOf(session.model.state) }
    var runtimeLayer by remember(session) { mutableStateOf(session.activeLayer) }
    var runtimeLinkCount by remember(session) { mutableStateOf(session.activeCrossLayerLinks.size) }
    var runtimeHintCount by remember(session) { mutableStateOf(session.discoveredCrossLayerHints.size) }
    var runtimeEffectCount by remember(session) { mutableStateOf(session.openedCrossLayerEffects.size) }
    var pendingCommand by remember(session) { mutableStateOf<MazeCommand?>(null) }
    var showingHelp by remember(session) { mutableStateOf(false) }
    var debugReplayRunning by remember(session) { mutableStateOf(false) }
    var debugReplayStatus by remember(session) {
        mutableStateOf<MazeDebugReplayStatus?>(null)
    }
    val playingState by rememberUpdatedState(playing && !showingHelp)
    val listener = remember(controller) {
        ControllerTrackingProvider.ControllerActionListener { actions -> controllerActions.set(actions) }
    }

    fun updateHud() {
        runtimeState = session.model.state
        runtimeLayer = session.activeLayer
        runtimeLinkCount = session.activeCrossLayerLinks.size
        runtimeHintCount = session.discoveredCrossLayerHints.size
        runtimeEffectCount = session.openedCrossLayerEffects.size
    }

    fun requestCommand(command: MazeCommand, source: String) {
        val received = SystemClock.elapsedRealtime()
        fun report(applied: Boolean) {
            Log.i("MazeStage", "input_command source=$source command=$command applied=$applied layer=${session.activeLayer} " +
                "state=${session.model.state} command_ms=${SystemClock.elapsedRealtime() - received}")
        }
        if (!playingState || pendingCommand != null) {
            report(false)
            return
        }
        if (BuildConfig.DEBUG) MazeDebugKeyboard.clearMovement()
        pendingCommand = command
        runtimeScope.launch {
            try {
                withFrameNanos { }
                val applied = when (command) {
                    MazeCommand.SWITCH_LAYER -> session.toggleLayer()
                    MazeCommand.RESET -> session.reset()
                }
                updateHud()
                report(applied)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                report(false)
                onError(failure)
            } finally {
                pendingCommand = null
            }
        }
    }

    if (BuildConfig.DEBUG) {
        val onKeyboardCommand by rememberUpdatedState<(MazeCommand) -> Unit> {
            requestCommand(it, "keyboard")
        }
        DisposableEffect(session) {
            val unbind = MazeDebugKeyboard.bind(
                canMove = { playingState && pendingCommand == null && !debugReplayRunning },
            ) { onKeyboardCommand(it) }
            onDispose(unbind)
        }
    }

    // The Tripo asset is optional visual decoration. Load it off the Compose
    // frame path; the procedural maze remains available if the GLB is absent
    // or fails to decode on a particular runtime.
    // The optional 4.4 MB GLB is intentionally not loaded during the first
    // frame.  On the x86 PICO emulator the synchronous asset decoder can hold
    // the Spatial main thread long enough to trip the 10 s ANR watchdog.  The
    // procedural gate remains visible, so startup and gameplay are unaffected;
    // the generated prop can be enabled again once an async asset-loading path
    // is available for the target runtime.

    DisposableEffect(session, hmd, controller, listener) {
        controller.addControllerActionListener(listener)
        hmd.start()
        controller.start()
        onDispose {
            controller.removeControllerActionListener(listener)
            controller.stop()
            hmd.stop()
            session.scene.dispose()
        }
    }
    LaunchedEffect(session) {
        delay(500L)
        session.scene.prewarmInactiveTextures()
    }
    LaunchedEffect(session, hmd) {
        var resetHeld = false
        var paceHeld = false
        var layerHeld = false
        hmd.dataFlow.collect { data ->
            val actions = controllerActions.get()
            val resetNow = actions?.left?.xButtonPressed == true
            val resetEdge = resetNow && !resetHeld
            resetHeld = resetNow
            val paceNow = actions?.left?.yButtonPressed == true
            val paceEdge = paceNow && !paceHeld
            paceHeld = paceNow
            val layerNow = actions?.right?.aButtonPressed == true
            val layerEdge = layerNow && !layerHeld
            layerHeld = layerNow
            session.onTracking(
                headsetPosition = data.hmdPose.position,
                headsetRotation = data.hmdPose.rotation,
                stickX = if (playingState) actions?.left?.thumbstickValue?.x ?: 0f else 0f,
                stickY = if (playingState) actions?.left?.thumbstickValue?.y ?: 0f else 0f,
                paceTogglePressed = playingState && paceEdge,
                nowMs = SystemClock.elapsedRealtime(),
                allowMovement = playingState && !resetEdge,
                keyboardStick = if (BuildConfig.DEBUG) MazeDebugKeyboard.sampleMovement() else null,
            )
            if (playingState) {
                if (resetEdge) requestCommand(MazeCommand.RESET, "controller")
                else if (layerEdge) requestCommand(MazeCommand.SWITCH_LAYER, "controller")
            }
            updateHud()
        }
    }

    if (BuildConfig.DEBUG) {
        LaunchedEffect(session, debugReplayRunning, showingHelp) {
            if (!debugReplayRunning || showingHelp) return@LaunchedEffect
            while (true) {
                val status = session.debugReplayStep(SystemClock.elapsedRealtime())
                debugReplayStatus = status
                runtimeState = status.state
                runtimeLayer = status.layer
                if (status.completed || !status.running) {
                    debugReplayRunning = false
                    break
                }
                delay(16L)
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        key(session) {
            SpatialView(modifier = Modifier.fillMaxSize(), initial = { content, _ ->
                content.addEntity(session.scene.root)
            })
        }
        if (showingHelp) {
            CenteredMenu("使用说明") {
                MazeHelpContent()
                Spacer(Modifier.height(10.dp))
                Button(onClick = { showingHelp = false }) { Text("返回当前页面") }
            }
        } else if (!playing) {
            Column(Modifier.align(Alignment.BottomStart).padding(24.dp),
                horizontalAlignment = Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("第 ${active.level.levelIndex} 关 · ${MazeLayerTheme.NOW.label} · 入口在${if (active.layout.entrance.side == EntranceSide.LEFT) "左" else "右"}前方")
                Text("地图 ${active.layout.cells.size} 格 · 有效路线判断 ${active.layout.decisionBudget} 次 · 最短解 ${active.layout.minimumSolutionSteps} 步")
                Text("静态路口 ${active.layout.visibleJunctions} · 远程重组 ${active.layout.reconfigurationEvents} 次")
                Text("沿前庭地面引导线，从石门进入迷宫")
                Button(onClick = onEnter) { Text("从入口进入") }
                if (active.level.visitedCells.isNotEmpty() || active.level.checkpoint.state != MazeState.T0) {
                    Button(onClick = onResume) { Text("继续上次安全位置") }
                }
                Button(onClick = { showingHelp = true }) { Text("查看操作说明") }
                Button(onClick = onLeave) { Text("返回档案") }
            }
        } else {
            Column(Modifier.align(Alignment.TopStart).padding(14.dp),
                horizontalAlignment = Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = onLeave) { Text("保存并返回档案") }
                    Button(onClick = { showingHelp = true }) { Text("操作说明") }
                }
                Text("第 ${active.level.levelIndex} 关 · ${MazeLayerTheme.forLayer(runtimeLayer).label} · ${runtimeState.name} · ${mazeLayerLabel(runtimeLayer)}")
                if (active.level.generatorVersion >= 4) {
                    val links = remember(active.layout) { MazeCrossLayerPlan.links(active.layout) }
                    Text("跨层线索 ${runtimeHintCount}/${links.size} · 已激活链接 ${runtimeLinkCount}/${links.size} · 已改变通路 ${runtimeEffectCount}/${links.count { it.effectPassageKey != null }}")
                }
                Text("有效路线判断 ${active.layout.decisionBudget} · 最短解 ${active.layout.minimumSolutionSteps} 步")
                Text("静态路口 ${active.layout.visibleJunctions} · 远程重组 ${active.layout.reconfigurationEvents} 次")
                Text("下一目标：${mazeObjective(runtimeState)}")
                Text("左摇杆移动 · 左 X 重置 · 左 Y 速度 · 右 A 切换时间层")
                Button(
                    enabled = pendingCommand == null,
                    onClick = { requestCommand(MazeCommand.SWITCH_LAYER, "hud") },
                ) {
                    Text(when (pendingCommand) {
                        MazeCommand.SWITCH_LAYER -> "正在重建${mazeLayerLabel(runtimeLayer.toggled())}…"
                        MazeCommand.RESET -> "重置中…"
                        null -> "切换到${mazeLayerLabel(runtimeLayer.toggled())}"
                    })
                }
                if (BuildConfig.DEBUG) {
                    Text("调试键盘 · ↑↓←→ 移动 · F6 切层 · F7 重置")
                    Button(
                        onClick = {
                            if (!debugReplayRunning && session.startDebugReplay(SystemClock.elapsedRealtime())) {
                                MazeDebugKeyboard.clearMovement()
                                debugReplayRunning = true
                            }
                        },
                        enabled = !debugReplayRunning && pendingCommand == null,
                    ) { Text(if (debugReplayRunning) "Debug 回放进行中…" else "Debug 回放 P1→K→P2→P3→出口") }
                    debugReplayStatus?.let { status ->
                        Text("[Debug] ${status.message} · ${status.state} · ${status.steps} 帧")
                    }
                }
            }
        }
    }
}

@Composable
private fun MazeHelpContent() {
    Text("先看懂入口，再开始探索；每位用户都有自己的地图。")
    Spacer(Modifier.height(10.dp))
    Text("左摇杆移动 · 左 X 重置本关 · 左 Y 切换速度 · 右 A 切换时间层")
    Text("模拟器请使用手柄模式。W/A/S/D 会移动模拟头显，可能触发安全透视。")
    Spacer(Modifier.height(8.dp))
    Text("在入口观察区沿绿色门楣和地面引导线进入。")
    Text("机关顺序：P1 → K → P2 → P3 → 出口。")
    Text("新版关卡中，P1 和钥匙会激活未来层线索。找到线索可以打开现在层的支路。")
}

@Composable
private fun CenteredMenu(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Text(title, style = PicoTheme.typography.headlineMedium)
        Spacer(Modifier.height(16.dp))
        content()
    }
}

private fun hubProgress(completions: Int): String = when {
    completions >= 6 -> "中枢已恢复完整记忆 · 可继续收集独特迷宫"
    completions >= 3 -> "中枢结构已恢复 · 距下一段记忆 ${6 - completions} 关"
    completions >= 1 -> "中枢核心已点亮 · 距结构修复 ${3 - completions} 关"
    else -> "完成第一关，点亮记忆中枢"
}

private fun mazeObjective(state: MazeState): String = when (state) {
    MazeState.T0 -> "寻找金色 P1，打开第一道门"
    MazeState.T1 -> "前往 A 区寻找 K，取得钥匙"
    MazeState.T2 -> "回到 H 区触发 P2，让路径重新排列"
    MazeState.T3 -> "前往 C 区触发 P3，打开出口通道"
    MazeState.T4 -> "沿绿色引导线前往出口 E"
}

private fun mazeLayerLabel(layer: MazeLayer): String = when (layer) {
    MazeLayer.NOW -> "现在层"
    MazeLayer.FUTURE -> "未来层"
}

private fun mazeMapPreview(
    layout: MazeLayout, receipt: MazeCompletionReceipt,
    layer: MazeLayer,
    routeStep: Int = receipt.routeCells.lastIndex,
): String {
    val byGrid = layout.cells.associateBy { it.col to it.row }
    val visited = receipt.visitedCells.mapNotNull { MazeRouteCell.parse(it).gridIdIn(layer) }.toSet()
    val route = receipt.routeCells.take(routeStep + 1).mapNotNull { MazeRouteCell.parse(it).gridIdIn(layer) }.toSet()
    val current = receipt.routeCells.getOrNull(routeStep)?.let { MazeRouteCell.parse(it).gridIdIn(layer) }
    val minCol = layout.cells.minOf { it.col }
    val maxCol = layout.cells.maxOf { it.col }
    val minRow = layout.cells.minOf { it.row }
    val maxRow = layout.cells.maxOf { it.row }
    return (minRow..maxRow).joinToString("\n") { row ->
        (minCol..maxCol).joinToString("") { col ->
            val cell = byGrid[col to row]
            val id = "$col,$row"
            when {
                cell == null -> "  "
                id == current -> "◆"
                cell == layout.triggerCells[MazeTrigger.EXIT] -> "出"
                cell == layout.triggerCells[MazeTrigger.K] -> "印"
                cell == layout.triggerCells[MazeTrigger.P1] ||
                    cell == layout.triggerCells[MazeTrigger.P2] ||
                    cell == layout.triggerCells[MazeTrigger.P3] -> "机"
                id in route -> "●"
                id in visited -> "·"
                else -> "□"
            } + " "
        }
    }
}
