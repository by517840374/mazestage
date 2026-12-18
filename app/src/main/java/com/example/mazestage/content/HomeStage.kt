package com.example.mazestage.content

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.pico.spatial.core.ecs.AnchorComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.anchor.AnchorTarget
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.DataProvider
import com.pico.spatial.tracking.controller.ControllerActionData
import com.pico.spatial.tracking.controller.ControllerTrackingProvider
import com.pico.spatial.tracking.hand.HandJoint
import com.pico.spatial.tracking.hand.HandPose
import com.pico.spatial.tracking.hand.HandTrackingProvider
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.platform.LocalSpatialContainerStateManager
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.OpenStageResult
import com.pico.spatial.ui.platform.containers.StageStyle
import com.example.mazestage.BuildConfig
import com.example.mazestage.MAZE_MENU_WINDOW
import com.example.mazestage.MAZE_PLAY_STAGE
import com.example.mazestage.MAZE_LOG_WINDOW
import com.example.mazestage.input.MazeCommand
import com.example.mazestage.input.MazeDebugKeyboard
import com.example.mazestage.input.MazeHandInput
import com.example.mazestage.input.MazeStepInput
import com.example.mazestage.input.timePalm
import com.example.mazestage.platform.MazeControls
import com.example.mazestage.platform.SpatialApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.sqrt

internal enum class MazeScreen(val needsStage: Boolean = false) {
    PROFILES, HELP, ENTRY, PLAYING(true), RESULT, MAP(true), HUB, FRAGMENTS(true), GALLERY, ERROR,
}

internal data class ActiveMaze(
    val profileId: String?,
    val level: MazeSavedLevel,
    val layout: MazeLayout,
    val resumeAtSafePoint: Boolean = false,
    val guided: Boolean = false,
) {
    val challenge get() = profileId == null
    val title get() = when {
        guided -> "首次体验"
        challenge -> "随机挑战"
        else -> "第 ${level.levelIndex} 关"
    }
    val exitLabel get() = if (challenge) "结束挑战" else "保存并返回档案"
}

/** Navigation and the selected run are shared by the menu window and the Stage. */
internal class MazeHomeState(context: Context) {
    val application = context.applicationContext as SpatialApplication
    val controls = application.controls
    val store = MazeProgressStore(context)
    private val initial = runCatching { store.snapshot() }
    var profiles by mutableStateOf(initial.getOrNull()?.profiles.orEmpty())
    var profile by mutableStateOf(initial.getOrNull()?.profile())
    var screen by mutableStateOf(
        when {
            initial.isFailure -> MazeScreen.ERROR
            else -> MazeScreen.PROFILES
        },
    )
    var error by mutableStateOf(initial.exceptionOrNull()?.message ?: "")
    var active by mutableStateOf<ActiveMaze?>(null)
    var receipt by mutableStateOf<MazeCompletionReceipt?>(null)
    var challengeRun by mutableStateOf<ActiveMaze?>(null)
    private val recentChallenges = ArrayDeque<String>()
    var routeStep by mutableStateOf(0)
    var selectedGalleryReceipt by mutableStateOf<MazeCompletionReceipt?>(null)
    var helpReturnScreen by mutableStateOf(MazeScreen.PROFILES)

    fun refresh(current: MazeProgressState = store.snapshot()) {
        profiles = current.profiles
        profile = current.profile()
    }
    suspend fun deleteProfile(userId: String) {
        val saved = withContext(Dispatchers.IO) { store.deleteProfile(userId) }
        refresh(saved)
        active = null
        receipt = null
        selectedGalleryReceipt = null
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
    suspend fun prepareChallenge(guided: Boolean) {
        val prepared = withContext(Dispatchers.Default) {
            if (guided) {
                firstVisit()
            } else {
                val seed = java.security.SecureRandom().nextLong()
                val (level, layout) = generateLevel(store.snapshot(), seed, 1, recentChallenges)
                ActiveMaze(null, level, layout)
            }
        }
        recentChallenges.addLast(prepared.layout.mazeFingerprint)
        if (recentChallenges.size > 32) recentChallenges.removeFirst()
        challengeRun = prepared
        active = prepared
        receipt = null
        screen = MazeScreen.ENTRY
    }

    suspend fun prepareLevel(selected: MazeUserProfile?, advance: MazeCompletionReceipt? = null) {
        val prepared = withContext(Dispatchers.Default) {
            val chosen = if (selected == null) store.createProfile("") else store.selectProfile(selected.userId)
            val (level, layout) = if (advance == null) {
                loadOrCreateLevel(store, chosen)
            } else {
                store.markReceiptViewed(chosen.userId, advance.receiptId)
                createNewLevel(store, chosen, requireNotNull(chosen.currentLevel).levelIndex + 1)
            }
            ActiveMaze(chosen.userId, level, layout)
        }
        refresh()
        challengeRun = null
        receipt = profile?.receipts?.lastOrNull {
            it.levelIndex == prepared.level.levelIndex && it.layoutHash == prepared.level.layoutHash
        }
        active = prepared.takeIf { receipt == null }
        routeStep = receipt?.routeCells?.lastIndex?.coerceAtLeast(0) ?: 0
        screen = if (receipt == null) MazeScreen.ENTRY else MazeScreen.RESULT
    }
}

@Composable
internal fun HomeStage(home: MazeHomeState, immersive: Boolean) = with(home) {
    val navigator = LocalSpatialNavigator.current
    if (immersive) {
        DisposableEffect(Unit) {
            navigator.closeWindowContainer(MAZE_LOG_WINDOW)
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

    LaunchedEffect(screen) { Log.i("MazeStage", "screen=$screen") }
    val menuScope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    fun openLevel(selected: MazeUserProfile?, advance: MazeCompletionReceipt? = null, challenge: Boolean = false,
                  guided: Boolean = false) {
        if (loading) return
        loading = true
        menuScope.launch {
            try {
                if (challenge || guided) prepareChallenge(guided) else prepareLevel(selected, advance)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (cause: Exception) {
                fail(cause)
            } finally {
                loading = false
            }
        }
    }
    if (loading) {
        CenteredMenu("正在准备迷宫…") { Text("正在检查两层路线，请稍候。") }
        return@with
    }
    var settingsOpen by remember(screen) { mutableStateOf(false) }
    if (settingsOpen) {
        CenteredMenu("控制设置") {
            ControlSettings(controls)
            Spacer(Modifier.height(16.dp))
            Button(onClick = { settingsOpen = false }) { Text("完成 · 返回") }
        }
        return@with
    }
    when (screen) {
        MazeScreen.PROFILES -> CenteredMenu("迷宫档案") {
            var pendingDeleteId by remember { mutableStateOf<String?>(null) }
            var deleting by remember { mutableStateOf(false) }
            var notice by remember { mutableStateOf("") }
            val target = profiles.firstOrNull { it.userId == pendingDeleteId }
            if (target != null) {
                Text("删除「${target.displayName}」的存档？", style = PicoTheme.typography.headlineMedium)
                Spacer(Modifier.height(12.dp))
                Text("已完成 ${target.completedCount} 关 · 记忆碎片 ${target.fragments} 枚")
                target.currentLevel?.let { Text("当前地图 · 第 ${it.levelIndex} 关") }
                Spacer(Modifier.height(12.dp))
                Text("将永久删除这个档案的地图、关卡进度、路线、图鉴和记忆碎片。")
                Text("删除后无法恢复，其他档案会保留。")
                Spacer(Modifier.height(24.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                    Button(enabled = !deleting, onClick = { pendingDeleteId = null }) { Text("取消") }
                    Button(enabled = !deleting, onClick = {
                        if (!deleting && pendingDeleteId == target.userId) {
                            deleting = true
                            menuScope.launch {
                                try {
                                    deleteProfile(target.userId)
                                    notice = "已删除「${target.displayName}」的存档"
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    Log.e("MazeStage", "Failed to delete profile", failure)
                                    notice = "删除失败，请重新打开档案页后重试。"
                                } finally {
                                    pendingDeleteId = null
                                    deleting = false
                                }
                            }
                        }
                    }) { Text(if (deleting) "正在删除…" else "确认删除") }
                }
                return@CenteredMenu
            }
            if (notice.isNotEmpty()) Text(notice)
            ControlRow(controls) { settingsOpen = true }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Button(onClick = { openLevel(null, guided = true) }) { Text("首次体验 · 有引导") }
                Button(onClick = { openLevel(null, challenge = true) }) { Text("随机挑战") }
                Button(onClick = { openLevel(null) }) { Text("新建档案") }
            }
            Spacer(Modifier.height(10.dp))
            Text("首次体验和随机挑战仅限本局。用档案保存进度、收集记忆碎片。")
            Spacer(Modifier.height(18.dp))
            LazyColumn(
                modifier = Modifier.weight(1f, fill = false),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(profiles, key = { it.userId }) { user ->
                    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Button(onClick = { openLevel(user) }) {
                            val current = user.currentLevel
                            val action = when {
                                current == null -> "开始探索"
                                user.receipts.lastOrNull()?.levelIndex == current.levelIndex -> "已通关 · 查看结算"
                                else -> "继续第 ${current.levelIndex} 关 · ${current.layoutHash.take(6).uppercase()}"
                            }
                            Text("${user.displayName} · $action")
                        }
                        Button(onClick = {
                            notice = ""
                            pendingDeleteId = user.userId
                        }) { Text("删除存档") }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (profile != null) Button(onClick = { screen = MazeScreen.HUB }) { Text("查看记忆中枢") }
                Button(onClick = { navigator.openWindowContainer(MAZE_LOG_WINDOW) }) { Text("探险记录 · 新窗口") }
                Button(onClick = { openHelp(MazeScreen.PROFILES) }) { Text(HELP_TITLE) }
            }
        }
        MazeScreen.HELP -> MazeHelp(
            palmSwitch = controls.palmSwitch,
            returnLabel = if (helpReturnScreen == MazeScreen.PROFILES) "返回档案" else "返回当前页面",
            onSettings = { settingsOpen = true },
            onReturn = { screen = helpReturnScreen },
        )
        MazeScreen.ENTRY -> {
            val current = active ?: return@with
            val level = current.level
            val layout = current.layout
            CenteredMenu("${current.title} · 地图 ${level.layoutHash.take(6).uppercase()}") {
                ControlRow(controls) { settingsOpen = true }
                Spacer(Modifier.height(16.dp))
                Text(if (controls.handsEnabled && controls.palmSwitch) "左手捏食指前进，右手捏食指左右移转向。右手托掌，看到时空球后握拳切层。"
                    else if (controls.handsEnabled) "张开左手，拇指捏食指前进，松开停步。右手捏食指左右移转向，捏中指切层。"
                    else "用左摇杆移动，按右手 A 键切层。也可展开「移动与设置」用按钮行走。")
                Spacer(Modifier.height(20.dp))
                val side = if (layout.entrance.side == EntranceSide.LEFT) "左" else "右"
                Text("${mazeLayerLabel(level.checkpoint.layer)} · 石门在${side}前方 · 沿地面引导线进入")
                if (current.guided) {
                    Text("先在蓝墙前停步，切到未来，看看同一条路发生了什么。")
                    Text("跟随方向提示寻找踏板和钥匙。紫星可选，本局不存档。")
                } else if (layout.sharedTimeline) {
                    Text("时空迷宫 · ${layout.cells.size} 格 · ${layout.junctionCount} 个路口 · 同一地点切换时间")
                    Text("蓝色条纹墙 → 切未来　橙色条纹墙 → 切现在")
                    if (layout.stars.isNotEmpty()) {
                        Text(if (current.challenge) "支路藏着 3 颗紫星 · 本局不存档，不影响主线"
                            else "支路藏着 3 颗紫星 · 集齐再通关额外获得 1 枚记忆碎片")
                    }
                } else {
                    Text("经典迷宫 · 保留原地图。新建档案或进入下一关体验时空迷宫。")
                }
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(enabled = !controls.requesting, onClick = { screen = MazeScreen.PLAYING }) {
                        Text("从入口进入")
                    }
                    if (current.challenge && !current.guided) {
                        Button(onClick = { openLevel(null, challenge = true) }) { Text("换一张图") }
                    }
                    if (level.visitedCells.isNotEmpty() || level.checkpoint.state != MazeState.T0) {
                        Button(enabled = !controls.requesting, onClick = {
                            active = current.copy(resumeAtSafePoint = true)
                            screen = MazeScreen.PLAYING
                        }) { Text("继续上次安全位置") }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { openHelp(MazeScreen.ENTRY) }) { Text(HELP_TITLE) }
                    Button(onClick = { active = null; screen = MazeScreen.PROFILES }) { Text("返回档案") }
                }
            }
        }
        MazeScreen.PLAYING -> {
            val current = active
            if (current != null) {
                MazeRuntime(
                    context = application,
                    active = current,
                    store = store,
                    controls = controls,
                    onLeave = {
                        active = null
                        refresh()
                        screen = MazeScreen.PROFILES
                    },
                    onCompleted = { earned ->
                        receipt = earned
                        routeStep = earned.routeCells.lastIndex.coerceAtLeast(0)
                        active = null
                        refresh()
                        screen = MazeScreen.RESULT
                    },
                    onError = ::fail,
                )
            }
        }
        MazeScreen.RESULT, MazeScreen.MAP -> {
            val earned = receipt
            val currentProfile = profile
            val challenge = challengeRun
            if (earned != null && (currentProfile != null || challenge != null)) {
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
                if (screen == MazeScreen.MAP) {
                    if (resultLayout == null) {
                        LaunchedEffect(Unit) { screen = MazeScreen.RESULT }
                    } else {
                        MazeResultBackdrop(resultLayout, earned, routeLayer, routeStep) { screen = MazeScreen.RESULT }
                    }
                } else {
                    CenteredMenu(if (challenge != null) "${challenge.title}完成" else "第 ${earned.levelIndex} 关已通关") {
                        val code = earned.layoutHash.take(6).uppercase()
                        if (challenge != null) Text("地图 $code · 仅本局有效，主线档案未变更")
                        else Text("${currentProfile?.displayName} · 通关印章 $code · 记忆碎片 +${earned.fragmentAward}")
                        if (nowLayout != null && nowLayout.stars.isNotEmpty()) {
                            val collected = remember(earned) { nowLayout.collectedStars(earned.visitedCells).size }
                            val explored = remember(earned) { earned.visitedCells.map { MazeRouteCell.parse(it).gridId }.distinct().size }
                            val rank = if (collected == 3) "星辉探险家" else "时空旅人"
                            Text("$rank · 紫星 $collected/3 · 两层合计探索 $explored/${nowLayout.cells.size} 格")
                        }
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (challenge != null) {
                                Button(onClick = { openLevel(null, challenge = true) }) { Text("随机新图") }
                                Button(onClick = {
                                    active = challenge
                                    receipt = null
                                    screen = MazeScreen.ENTRY
                                }) { Text("重玩本图") }
                            } else Button(onClick = { openLevel(currentProfile, earned) }) { Text("进入下一关") }
                            Button(onClick = { screen = MazeScreen.PROFILES }) { Text("返回档案") }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (challenge == null && currentProfile != null) Button(onClick = {
                                try {
                                    store.markReceiptViewed(currentProfile.userId, earned.receiptId)
                                    refresh()
                                    screen = MazeScreen.HUB
                                } catch (cause: Throwable) { fail(cause) }
                            }) { Text("记忆中枢") }
                            Button(onClick = { openHelp(MazeScreen.RESULT) }) { Text(HELP_TITLE) }
                        }
                        if (resultLayout != null) {
                            Spacer(Modifier.height(14.dp))
                            val visited = remember(earned.receiptId, routeLayer) {
                                earned.visitedCells.mapNotNull { MazeRouteCell.parse(it).gridIdIn(routeLayer) }.toSet()
                            }
                            Text("路线回顾 · ${mazeLayerLabel(routeLayer)}已探索 ${visited.size}/${resultLayout.cells.size} 格 · 已结束游玩")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Button(enabled = routeStep > 0, onClick = { routeStep-- }) { Text("上一步") }
                                Text("${if (earned.routeCells.isEmpty()) 0 else routeStep + 1}/${earned.routeCells.size}")
                                Button(enabled = routeStep < earned.routeCells.lastIndex, onClick = { routeStep++ }) { Text("下一步") }
                                Button(onClick = { screen = MazeScreen.MAP }) { Text("查看空间全图") }
                            }
                            LazyColumn(Modifier.weight(1f, fill = false)) {
                                item { Text(mazeMapPreview(resultLayout, earned, routeLayer, routeStep)) }
                            }
                        }
                    }
                }
            }
        }
        MazeScreen.FRAGMENTS -> {
            val current = profile
            if (current != null) {
                MazeHubBackdrop(current.userId, current.completedCount) { screen = MazeScreen.HUB }
            }
        }
        MazeScreen.HUB -> {
            val current = profile
            CenteredMenu("记忆中枢") {
              if (current != null) {
                Text("${current.displayName} · 完成 ${current.completedCount} 关 · 记忆碎片 ${current.fragments}")
                Text(hubProgress(current.completedCount))
                Button(onClick = { screen = MazeScreen.FRAGMENTS }) { Text("查看空间碎片") }
                Spacer(Modifier.height(12.dp))
                Button(onClick = {
                    val latest = current.receipts.lastOrNull()
                    if (latest != null && current.currentLevel?.levelIndex == latest.levelIndex) {
                        openLevel(current, latest)
                    } else openLevel(current)
                }) { Text(if (current.receipts.lastOrNull()?.levelIndex == current.currentLevel?.levelIndex) "进入下一关" else "继续当前关") }
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    selectedGalleryReceipt = current.receipts.lastOrNull()
                    screen = MazeScreen.GALLERY
                }) { Text("查看迷宫图鉴") }
              }
              Spacer(Modifier.height(8.dp))
              Button(onClick = { openHelp(MazeScreen.HUB) }) { Text(HELP_TITLE) }
              Spacer(Modifier.height(8.dp))
              Button(onClick = { screen = MazeScreen.PROFILES }) { Text("返回档案") }
            }
        }
        MazeScreen.GALLERY -> CenteredMenu("迷宫图鉴") {
            val current = profile
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { screen = MazeScreen.HUB }) { Text("返回中枢") }
                Button(onClick = { screen = MazeScreen.PROFILES }) { Text("返回档案") }
                Button(onClick = { openHelp(MazeScreen.GALLERY) }) { Text(HELP_TITLE) }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally) {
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
            }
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
    val base = profile.userSeed xor (levelIndex.toLong() * -7046029254386353131L)
    val prepared = generateLevel(store.snapshot(), base, levelIndex)
    store.saveCurrentLevel(profile.userId, prepared.first)
    return prepared
}

internal fun firstVisit(): ActiveMaze {
    val (level, layout) = generateLevel(MazeProgressState(), base = 2L, levelIndex = 1)
    return ActiveMaze(null, level, layout, guided = true)
}

internal fun generateLevel(
    state: MazeProgressState, base: Long, levelIndex: Int, excluded: Collection<String> = emptySet(),
): Pair<MazeSavedLevel, MazeLayout> {
    val occupied = state.usedLayoutHashes()
    val occupiedInternal = state.profiles.flatMap { saved ->
        listOfNotNull(saved.currentLevel?.layoutSnapshot) + saved.receipts.map { it.layoutSnapshot }
    }.filter { it.isNotBlank() }.distinct().map { snapshot ->
        MazeLayoutCodec.decode(snapshot).mazeFingerprint
    }.toSet()
    for (attempt in 0 until 96) {
        val seed = base + attempt * 7919L
        val layout = runCatching { MazeGenerator.generate(seed) }.getOrNull() ?: continue
        val fingerprint = layout.mazeFingerprint
        if (layout.fingerprint in occupied || fingerprint in occupiedInternal || fingerprint in excluded) continue
        val level = MazeSavedLevel(
            levelIndex = levelIndex,
            seed = seed,
            generatorVersion = 7,
            layoutHash = layout.fingerprint,
            layoutSnapshot = MazeLayoutCodec.encode(layout),
            checkpoint = MazeCheckpoint(MazeState.T0, MazeNode.S),
            safeCellId = "entrance",
        )
        return level to layout
    }
    error("未能生成一张不重复且可通关的新迷宫，请重试")
}

private fun savedSafePoint(layout: MazeLayout, level: MazeSavedLevel): MazePoint {
    if (layout.sharedTimeline && level.safeCellId == "entrance") return layout.entrance.spawn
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
private fun MazeResultBackdrop(layout: MazeLayout, receipt: MazeCompletionReceipt, layer: MazeLayer, step: Int,
                               onReturn: () -> Unit) {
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
    SpatialPreview(map.root, "路线回顾 · 返回结算", onReturn)
}

@Composable
private fun MazeHubBackdrop(userId: String, completedCount: Int, onReturn: () -> Unit) {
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
    SpatialPreview(hub.root, "返回记忆中枢", onReturn)
}

@Composable
private fun SpatialPreview(root: Entity, label: String, onReturn: () -> Unit) {
    val anchor = remember(root) {
        Entity().apply {
            components.set(AnchorComponent(AnchorTarget.createCameraTarget()).apply {
                positionOffset = Vector3(0f, -0.28f, -1f)
            })
        }
    }
    DisposableEffect(anchor) { onDispose { anchor.destroy(true) } }
    key(root) {
        SpatialView(modifier = Modifier.fillMaxSize(), attachments = {
            AttachmentPanel("preview-back") {
                PicoTheme { Button(onClick = onReturn) { Text(label) } }
            }
        }, initial = { content, attachments ->
            content.addEntity(root)
            content.addEntity(anchor)
            attachments.entity("preview-back")?.let { anchor.addChild(it) }
        })
    }
}

private fun HandPose.thumbGap(finger: HandJoint.Index): Float? {
    if (handJoints.size < 26) return null
    val thumb = this[HandJoint.Index.THUMB_TIP].position
    val tip = this[finger].position
    val dx = thumb.x - tip.x
    val dy = thumb.y - tip.y
    val dz = thumb.z - tip.z
    return sqrt(dx * dx + dy * dy + dz * dz).takeIf { it.isFinite() && it > 0f }
}

@Composable
private fun MazeRuntime(
    context: Context,
    active: ActiveMaze,
    store: MazeProgressStore,
    controls: MazeControls,
    onLeave: () -> Unit,
    onCompleted: (MazeCompletionReceipt) -> Unit,
    onError: (Throwable) -> Unit,
) {
    val runtimeScope = rememberCoroutineScope()
    var finished by remember(active) { mutableStateOf(false) }
    val geometry = remember(active.layout) { MazeWorldGeometry(active.layout) }
    val futureLayout = remember(active.layout) { MazeLayerVariant.future(active.layout) }
    val futureGeometry = remember(futureLayout) { MazeWorldGeometry(futureLayout, MazeLayer.FUTURE) }
    val audio = remember(active) {
        runCatching { MazeAudioController(context, runtimeScope, active.level.checkpoint.layer) }
            .onFailure { Log.w("MazeStage", "audio_unavailable", it) }.getOrNull()
    }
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
            audio = audio,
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
            saveProgress = save@{ progress ->
                val userId = active.profileId ?: return@save
                runCatching {
                    store.updateCheckpoint(userId, progress.checkpoint, progress.safeCellId,
                        progress.visitedCells, progress.routeCells)
                }.onFailure(onError)
            },
            onCompleted = { progress ->
                runCatching {
                    active.profileId?.let { store.completeCurrent(it, progress) } ?: active.level.challengeReceipt(progress)
                }
                    .onSuccess { earned ->
                        finished = true
                        runtimeScope.launch {
                            delay(COMPLETION_REVEAL_MS)
                            onCompleted(earned)
                        }
                    }.onFailure(onError)
            },
            initialPace = active.profileId?.let { store.snapshot().profile(it)?.walkPace } ?: WalkPace.STANDARD,
            savePace = { pace -> active.profileId?.let { userId ->
                runCatching { store.updatePace(userId, pace) }.onFailure(onError)
            } },
            futureGeometry = futureGeometry,
            enableCrossLayerEffects = active.level.generatorVersion >= 4,
        )
    }
    val hmd = remember(session) { HMDTrackingProvider() }
    val controller = remember(session) { ControllerTrackingProvider() }
    val controllerActions = remember(session) { AtomicReference<ControllerActionData?>(null) }
    var runtimeState by remember(session) { mutableStateOf(session.model.state) }
    var runtimeLayer by remember(session) { mutableStateOf(session.activeLayer) }
    var runtimeLinkCount by remember(session) { mutableStateOf(session.activeLinkCount) }
    var runtimeHintCount by remember(session) { mutableStateOf(session.discoveredHintCount) }
    var runtimeEffectCount by remember(session) { mutableStateOf(session.openedEffectCount) }
    var runtimeStars by remember(session) { mutableStateOf(session.collectedStarCount) }
    var pendingCommand by remember(session) { mutableStateOf<MazeCommand?>(null) }
    // In normal play the debug camera stays at the identity transform.
    val camera = remember(session) { if (BuildConfig.DEBUG) Entity() else null }
    val pitch = remember(session) { if (BuildConfig.DEBUG) Entity() else null }
    val rig = remember(session) { if (BuildConfig.DEBUG) Entity() else null }
    var shooting by remember(session) { mutableStateOf(false) }
    LaunchedEffect(session, controls.mistEnabled, shooting) {
        session.scene.setMist(controls.mistEnabled && !shooting)
    }
    var showingHelp by remember(session) { mutableStateOf(false) }
    var debugReplayRunning by remember(session) { mutableStateOf(false) }
    var debugReplayStatus by remember(session) {
        mutableStateOf<MazeDebugReplayStatus?>(null)
    }
    var showingSettings by remember(session) { mutableStateOf(false) }
    val playingState by rememberUpdatedState(!showingHelp && !showingSettings && !finished)
    val hands = remember(session) { MazeHandInput() }
    val step = remember(session) { MazeStepInput() }
    val focused by LocalSpatialContainerStateManager.current.isFocused
    val tracking by rememberUpdatedState(controls.handsEnabled && focused && playingState && !shooting &&
        pendingCommand == null && !debugReplayRunning && !session.model.completed)
    LaunchedEffect(session, focused, showingHelp, showingSettings, finished,
        controls.muted, controls.ambience, controls.effects) {
        val inStage = focused && !showingHelp && !showingSettings
        session.scene.animateEntrance(inStage && !finished)
        // Keep the reward audible during the 1.8-second route reveal.
        val bed = if (finished) 0f else listOf(0f, 0.11f, 0.22f)[controls.ambience]
        audio?.configure(inStage && !controls.muted, bed, listOf(0f, 0.42f, 0.82f)[controls.effects])
    }
    LaunchedEffect(playingState, focused, debugReplayRunning) {
        if (!playingState || !focused || debugReplayRunning) step.cancel()
        Log.i("MazeStage", "maze_input playing=$playingState focused=$focused hands=${controls.handsEnabled}")
    }
    var handStatus by remember(session) { mutableStateOf("") }
    var palmNotice by remember(session) { mutableStateOf("") }
    val guide = remember(session) { if (active.guided) MazeGuide() else null }
    var guidance by remember(session) { mutableStateOf("") }
    var expanded by remember(session) { mutableStateOf(false) }
    var nearTimeWall by remember(session) { mutableStateOf(false) }
    var nearbyInscription by remember(session) { mutableStateOf<MazeNode?>(null) }
    var nearBearing by remember(session) { mutableStateOf(false) }
    var currentPace by remember(session) { mutableStateOf(session.pace) }
    var changePace by remember(session) { mutableStateOf(false) }
    var trackingIssue by remember(session) { mutableStateOf("") }
    var commandNotice by remember(session) { mutableStateOf("") }
    LaunchedEffect(commandNotice) {
        if (commandNotice.isNotEmpty()) {
            delay(3500L)
            commandNotice = ""
        }
    }
    LaunchedEffect(hands, tracking, controls.palmSwitch) {
        hands.clear()
        palmNotice = ""
        session.scene.showPalm(null)
        handStatus = ""
        trackingIssue = ""
        if (!tracking) return@LaunchedEffect
        try {
            val provider = HandTrackingProvider()
            try {
                val result = provider.start()
                Log.i("MazeStage", "hand_tracking start=$result support=${provider.supportState}")
                trackingIssue = when (provider.supportState) {
                    DataProvider.SupportState.WITHOUT_PERMISSION -> "缺少手部追踪权限，请打开控制设置"
                    DataProvider.SupportState.NOT_IN_FULL_SPACE -> "正在等待进入沉浸空间"
                    DataProvider.SupportState.DEVICE_NOT_SUPPORTED -> "手部追踪暂不可用，请检查头显设置"
                    else -> ""
                }
                var firstPose = true
                provider.dataFlow.collect { frame ->
                    trackingIssue = ""
                    val nowMs = SystemClock.elapsedRealtime()
                    val rightIndex = frame.right?.thumbGap(HandJoint.Index.INDEX_TIP)
                    val palm = if (controls.palmSwitch) session.palmHead(nowMs)?.let { head ->
                        val pinch = frame.rightPinch?.takeIf { it.isReady }?.pinchValue
                        frame.right?.timePalm(
                            head,
                            pinching = (pinch ?: 0f) >= 0.9f || (rightIndex ?: 1f) <= 0.023f,
                            allowFist = hands.palm.preview != null,
                        )
                    } else null
                    hands.update(
                        frame.left?.thumbGap(HandJoint.Index.INDEX_TIP),
                        frame.right?.thumbGap(HandJoint.Index.MIDDLE_TIP),
                        rightIndex,
                        nowMs,
                        frame.leftPinch?.takeIf { it.isReady }?.pinchValue,
                        frame.right?.takeIf { it.handJoints.size >= 26 }
                            ?.get(HandJoint.Index.THUMB_TIP)?.position?.let(session::handLateral),
                        palmMode = controls.palmSwitch,
                        palmPose = palm,
                    )
                    if (firstPose && hands.tracked) {
                        firstPose = false
                        Log.i("MazeStage", "hand_tracking pose received")
                    }
                }
            } finally {
                hands.clear()
                session.scene.showPalm(null)
                palmNotice = ""
                provider.stop()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            trackingIssue = "手部追踪启动失败，可用「前进一步」或手柄"
            Log.w("MazeStage", "Hand tracking unavailable", failure)
        }
    }
    val listener = remember(controller) {
        ControllerTrackingProvider.ControllerActionListener { actions -> controllerActions.set(actions) }
    }

    fun updateHud() {
        runtimeState = session.model.state
        nearTimeWall = guide == null && session.geometry.nearTimeWall(session.player)
        nearbyInscription = if (session.model.pendingTransition == null) session.nearbyInscription() else null
        val bearing = session.bearing
        val cell = session.geometry.cellAt(session.player)
        nearBearing = bearing != null && !session.model.bearingOpen &&
            cell != null && abs(cell.col - bearing.anchorCell.col) + abs(cell.row - bearing.anchorCell.row) <= 1
        if (guide != null && pendingCommand == null && !debugReplayRunning) {
            guidance = when (session.model.pendingTransition?.trigger) {
                MazeTrigger.P2 -> "站在 P2 中央，等通道转动完毕"
                null -> guide.hint(session.geometry, runtimeState, session.player, session.facing)
                else -> "机关已触发，等门打开"
            }
        }
        currentPace = session.pace
        runtimeLayer = session.activeLayer
        if (session.openedEffectCount > runtimeEffectCount) {
            commandNotice = "读懂未来的碑文 · 现在层已打开一条支路"
        } else if (session.activeLinkCount > runtimeLinkCount) {
            commandNotice = if (runtimeState == MazeState.T1) "P1 已点亮未来的碑 · 在 P2 处切到未来读碑"
                else "钥匙已点亮未来的碑 · 在 P3 处切到未来读碑"
        }
        runtimeLinkCount = session.activeLinkCount
        runtimeHintCount = session.discoveredHintCount
        runtimeEffectCount = session.openedEffectCount
        if (session.collectedStarCount > runtimeStars) {
            commandNotice = when {
                session.collectedStarCount < 3 -> "找到紫星！已收集 ${session.collectedStarCount}/3"
                active.challenge -> "三颗紫星已集齐！继续寻找出口"
                else -> "三颗紫星已集齐！通关时额外获得 1 枚记忆碎片"
            }
        }
        runtimeStars = session.collectedStarCount
    }

    fun hudClick(action: () -> Unit): () -> Unit = {
        if (focused && pendingCommand == null && hands.acceptsClick(SystemClock.elapsedRealtime())) action()
    }

    fun requestCommand(command: MazeCommand, source: String) {
        val received = SystemClock.elapsedRealtime()
        fun report(applied: Boolean) {
            Log.i("MazeStage", "input_command source=$source command=$command applied=$applied layer=${session.activeLayer} " +
                "state=${session.model.state} command_ms=${SystemClock.elapsedRealtime() - received}")
        }
        if (shooting || !focused || !playingState || pendingCommand != null || hands.palm.preview != null) {
            report(false)
            return
        }
        if (BuildConfig.DEBUG) MazeDebugKeyboard.clearMovement()
        hands.clear()
        step.cancel()
        pendingCommand = command
        runtimeScope.launch {
            try {
                withFrameNanos { }
                if (!focused || !playingState) {
                    report(false)
                    return@launch
                }
                val applied = when (command) {
                    MazeCommand.SWITCH_LAYER -> session.toggleLayer()
                    MazeCommand.RESET -> session.reset()
                    MazeCommand.TURN_LEFT, MazeCommand.TURN_RIGHT -> session.turn(command == MazeCommand.TURN_RIGHT)
                }
                commandNotice = when {
                    applied && (command == MazeCommand.TURN_LEFT || command == MazeCommand.TURN_RIGHT) -> commandNotice
                    applied -> ""
                    command == MazeCommand.SWITCH_LAYER && session.switchBlockedByWall -> "另一层这里是墙 · 先走出门框再切换"
                    session.model.completed -> "已到达出口，即将显示结算"
                    session.model.pendingTransition?.trigger == MazeTrigger.P2 -> "通道调整中 · 回到 P2 中央站稳，稍后再切层"
                    session.model.pendingTransition != null -> "机关动作中 · 等门打开后重试"
                    else -> "暂时无法操作 · 请站稳，松手后重试"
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
                canMove = { focused && playingState && !shooting && pendingCommand == null && !debugReplayRunning && hands.palm.preview == null },
            ) { onKeyboardCommand(it) }
            onDispose(unbind)
        }
    }

    DisposableEffect(session, hmd, controller, listener) {
        controller.addControllerActionListener(listener)
        hmd.start()
        controller.start()
        onDispose {
            controller.removeControllerActionListener(listener)
            controller.stop()
            hmd.stop()
            audio?.close()
            session.scene.dispose()
            camera?.destroy(true)
        }
    }
    LaunchedEffect(session) {
        delay(500L)
        session.scene.prewarmInactiveTextures()
        session.scene.loadEntranceModels()
        session.scene.loadTriggerProps()
    }
    // Debug-only shooting rig. A pose.txt pushed to the app's external files
    // directory parks the whole scene at a chosen spot with a chosen layer,
    // state, heading and camera height, which is how the 16:9 promo stills
    // are captured without walking the maze by hand.
    if (camera != null && pitch != null && rig != null) {
        LaunchedEffect(session, camera) {
            var prev = ""
            var prevStamp = -1L
            var savedHeading: Quat? = null
            while (true) {
                delay(150L)
                val poseFile = java.io.File(context.getExternalFilesDir(null), "pose.txt")
                // The emulator's FUSE view of the app directory caches content
                // and mtime, so the file is re-read whenever either changes.
                // A line is only processed once its text differs from the
                // previous read, which keeps the repeat-free behaviour while
                // the mtime keeps moving on its own.
                if (pendingCommand != null || debugReplayRunning || finished) continue
                val stamp = runCatching { poseFile.lastModified() }.getOrDefault(0L)
                if (stamp == prevStamp) continue
                prevStamp = stamp
                val line = runCatching { poseFile.readText().trim() }.getOrElse { "" }
                if (line == prev) continue
                prev = line
                if (line.isEmpty() && shooting) {
                    shooting = false
                    val identity = Quat(Vector3(0f, 1f, 0f), 0f)
                    camera.components[TransformComponent::class.java]?.apply {
                        position = Vector3.ZERO
                        setQuaternion(identity)
                    }
                    pitch.components[TransformComponent::class.java]?.setQuaternion(identity)
                    rig.components[TransformComponent::class.java]?.position = Vector3.ZERO
                    session.restoreAfterShot(requireNotNull(savedHeading))
                    Log.i("MazeStage", "shot_ended")
                    continue
                }
                val args = line.split(Regex("\\s+"))
                if (args.size != 8) continue
                val layer = runCatching { MazeLayer.valueOf(args[1]) }.getOrNull() ?: continue
                val next = runCatching { MazeState.valueOf(args[7]) }.getOrNull() ?: continue
                Log.i("MazeStage", "shot_ready $line")
                if (args[0] == "dump" || args[0] == "scene") {
                    val l = runCatching { geometry.layout }.getOrElse {
                        Log.w("MazeStage", "shot_dump_err ${it.javaClass.simpleName} ${it.message}")
                        return@LaunchedEffect
                    }
                    val dumped = runCatching {
                        Log.i("MazeStage", "shot_dump entrance spawn=${l.entrance.spawn.x},${l.entrance.spawn.z} door=${l.entrance.doorway.x},${l.entrance.doorway.z}")
                        l.triggerCells.forEach { (t, c) ->
                            Log.i("MazeStage", "shot_dump trigger ${t.name} col=${c.col} row=${c.row} cx=${c.center.x} cz=${c.center.z}")
                        }
                        l.stars.forEach { c -> Log.i("MazeStage", "shot_dump star col=${c.col} row=${c.row} cx=${c.center.x} cz=${c.center.z}") }
                        l.cells.groupBy { it.node }.forEach { (node, cells) ->
                            Log.i("MazeStage", "shot_dump region ${node.name} count=${cells.size} cells=${cells.joinToString("|") { "${it.col},${it.row}" } }")
                        }
                        l.timePassages.forEach { (k, v) -> Log.i("MazeStage", "shot_dump timepassage $k -> $v") }
                        l.passages.filter { it.gate != null }.forEach { p ->
                            val c1 = p.first.center
                            val c2 = p.second.center
                            Log.i("MazeStage", "shot_dump gate ${p.gate} (${c1.x},${c1.z})-(${c2.x},${c2.z})")
                        }
                        l.passages.forEach { p ->
                            val a = p.first
                            val b = p.second
                            Log.i("MazeStage", "shot_dump passage ${a.col},${a.row}-${b.col},${b.row}${p.gate?.let { "@" + it.name } ?: ""}")
                        }
                        Log.i("MazeStage", "shot_dump bearings ${l.bearingPassageKey}")
                    }.onFailure {
                        Log.w("MazeStage", "shot_dump_failed ${it.javaClass.simpleName} ${it.message}")
                    }
                    Log.i("MazeStage", "shot_dump_done ok=${dumped.isSuccess}")
                    continue
                }
                val values = args.subList(2, 7).mapNotNull { it.toFloatOrNull()?.takeIf(Float::isFinite) }
                if (values.size != 5) continue
                val (x, z, cameraHeight, yawDegrees, pitchDegrees) = values
                val shotYaw = Math.toRadians(yawDegrees.toDouble()).toFloat()
                if (!shooting) {
                    savedHeading = session.scene.heading()
                    if (savedHeading == null) {
                        prevStamp = -1L
                        prev = ""
                        continue
                    }
                }
                shooting = true
                hands.clear()
                step.cancel()
                session.scene.setActiveLayer(layer)
                session.scene.applyState(next)
                val edges = MazeGraph.openEdges(next)
                fun open(edge: MazeEdge) = if (edge in edges) 1f else 0f
                session.scene.setGates(open(MazeEdge.S_H), open(MazeEdge.H_A), open(MazeEdge.H_C), open(MazeEdge.C_E))
                session.scene.setCrossLayerState(
                    MazeCrossLayerPlan.earnedLinks(MazeCrossLayerPlan.links(geometry.layout), next),
                    emptySet(),
                )
                session.scene.setHeading(Quat(Vector3(0f, 1f, 0f), shotYaw))
                session.scene.placeForPlayer(0f, 0f, MazePoint(x, z))
                pitch.components[TransformComponent::class.java]?.setQuaternion(
                    Quat(Vector3(1f, 0f, 0f), Math.toRadians(-pitchDegrees.toDouble()).toFloat()),
                )
                rig.components[TransformComponent::class.java]?.position = Vector3(0f, -cameraHeight, 0f)
            }
        }
    }
    LaunchedEffect(session, hmd) {
        var lastShotMs = 0L
        var resetHeld = false
        var paceHeld = false
        var layerHeld = false
        hmd.dataFlow.collect { data ->
            if (shooting && camera != null) {
                val pose = data.hmdPose
                if (pose.position.isFinite() && pose.rotation.isFinite()) {
                    camera.components[TransformComponent::class.java]?.apply {
                        position = pose.position
                        setQuaternion(pose.rotation)
                    }
                }
                val now = SystemClock.elapsedRealtime()
                session.scene.tickGlow((now - lastShotMs).coerceIn(0L, 50L) / 1000f)
                lastShotMs = now
                return@collect
            }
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
            val nowMs = SystemClock.elapsedRealtime()
            if (!tracking || !focused) hands.clear()
            if (controls.palmSwitch && (!data.hmdPose.position.isFinite() || !data.hmdPose.rotation.isFinite() ||
                    session.palmHead(nowMs) == null)) hands.palm.clear()
            val confirmed = hands.consumeSwitch(nowMs)
            val palm = hands.palm.preview
            val previewing = palm != null
            val palmAttempt = controls.palmSwitch && confirmed
            val handSwitch = confirmed && (!palmAttempt || session.hasSwitchDestination())
            if (previewing) {
                val target = session.activeLayer.toggled().takeIf { session.hasSwitchDestination() }
                if (palmNotice.isEmpty()) {
                    Log.i("MazeStage", "palm_preview target=$target")
                    if (BuildConfig.DEBUG) MazeDebugKeyboard.clearMovement()
                }
                session.scene.showPalm(palm, target, hands.palm.scale(nowMs))
                palmNotice = if (target == null) "另一层这里是墙 · 放下手，走出门框再试"
                    else "握拳切到${mazeLayerLabel(target)} · 放下手取消"
            } else if (palmNotice.isNotEmpty()) {
                session.scene.showPalm(null)
                palmNotice = ""
                Log.i("MazeStage", "palm_end confirmed=$confirmed allowed=$handSwitch")
                if (palmAttempt && !handSwitch) commandNotice = "另一层这里是墙 · 先走出门框再切换"
            }
            val handTurn = hands.turnDegrees(nowMs, controls.smoothTurning)
            if (handTurn != 0f && !controls.smoothTurning) Log.i("MazeStage", "hand_turn degrees=$handTurn")
            val handForward = hands.forward(nowMs)
            val walking = handForward > 0f && !resetEdge && !layerEdge && !handSwitch
            if (walking || previewing || !playingState || !focused || debugReplayRunning) step.cancel()
            val stepping = step.active(nowMs)
            handStatus = when {
                !tracking -> ""
                hands.steering && controls.smoothTurning -> "平滑转向 · 右手左右移动，松开停转"
                hands.steering -> "分段转向 · 向左或右移，回到起点后可再拨一次"
                walking -> "前进中 · 松开左手停步，右手捏食指左右移动转向"
                controls.palmSwitch && hands.tracked -> "右手掌心朝上停稳 · 时空球出现后握拳切层"
                hands.readyToWalk -> "左食指前进 · 右食指捏住左右移转向 · 右中指切层"
                hands.tracked -> "张开左手准备前进 · 右手捏食指左右移动转向"
                else -> "未检测到手 · 请抬手张开手指，或点「前进一步」"
            }
            session.onTracking(
                headsetPosition = data.hmdPose.position,
                headsetRotation = data.hmdPose.rotation,
                stickX = if (playingState && !walking && !stepping) actions?.left?.thumbstickValue?.x ?: 0f else 0f,
                stickY = when {
                    walking -> handForward
                    stepping -> 1f
                    else -> actions?.left?.thumbstickValue?.y ?: 0f
                },
                paceTogglePressed = playingState && (paceEdge || changePace),
                nowMs = nowMs,
                allowMovement = focused && playingState && !previewing && !confirmed &&
                    !resetEdge && !layerEdge && pendingCommand == null,
                turnDegrees = handTurn,
                keyboardStick = if (BuildConfig.DEBUG) MazeDebugKeyboard.sampleMovement() else null,
            )
            changePace = false
            if (focused && playingState && !previewing) {
                if (palmAttempt) {
                    if (handSwitch) requestCommand(MazeCommand.SWITCH_LAYER, "palm")
                } else if (resetEdge) requestCommand(MazeCommand.RESET, "controller")
                else if (layerEdge) requestCommand(MazeCommand.SWITCH_LAYER, "controller")
                else if (handSwitch) requestCommand(MazeCommand.SWITCH_LAYER, "hand")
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

    val hud = remember(session) {
        Entity().apply {
            components.set(AnchorComponent(AnchorTarget.createCameraTarget()).apply {
                positionOffset = Vector3(0f, -0.42f, -1.25f)
            })
        }
    }
    DisposableEffect(hud) { onDispose { hud.destroy(true) } }
    val menuOpen = showingHelp || showingSettings
    LaunchedEffect(hud, menuOpen) {
        hud.components[AnchorComponent::class.java]?.positionOffset =
            if (menuOpen) Vector3(0f, 0f, -1f) else Vector3(0f, -0.42f, -1.25f)
    }
    val links = remember(active.layout) { MazeCrossLayerPlan.links(active.layout) }
    key(session) {
        SpatialView(
            modifier = Modifier.fillMaxSize(),
            attachments = {
                AttachmentPanel("maze-controls") {
                    PicoTheme {
                        Column(
                            Modifier.width(if (menuOpen) 820.dp else 720.dp)
                                .background(Color(if (menuOpen) 0xF5E3EAE4 else 0xDEE3EAE4), RoundedCornerShape(24.dp))
                                .padding(if (menuOpen) 14.dp else 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val available = !shooting && pendingCommand == null && !debugReplayRunning && !finished
                            when {
                                finished -> Text("已通关 · 正在返回结算窗口", style = PicoTheme.typography.headlineMedium)
                                showingHelp -> Box(Modifier.height(640.dp)) {
                                    MazeHelp("继续游戏", controls.palmSwitch) { showingHelp = false }
                                }
                                showingSettings -> {
                                    Text("控制设置 · 已暂停", style = PicoTheme.typography.headlineMedium)
                                    ControlSettings(controls)
                                    Text("静态路口 ${active.layout.visibleJunctions} · 远程重组 ${active.layout.reconfigurationEvents} 次")
                                    if (active.level.generatorVersion >= 4) {
                                        Text("跨层线索 $runtimeHintCount/${links.size} · 已激活链接 $runtimeLinkCount/${links.size} · 已改变通路 $runtimeEffectCount/${links.count { it.effectPassageKey != null }}")
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(onClick = { showingSettings = false }) { Text("继续游戏") }
                                        Button(onClick = { showingSettings = false; showingHelp = true }) { Text(HELP_TITLE) }
                                        Button(onClick = onLeave) { Text(active.exitLabel) }
                                    }
                                    if (BuildConfig.DEBUG) {
                                        Button(enabled = available, onClick = {
                                            if (session.startDebugReplay(SystemClock.elapsedRealtime())) {
                                                MazeDebugKeyboard.clearMovement()
                                                showingSettings = false
                                                debugReplayRunning = true
                                            }
                                        }) { Text("Debug 回放 P1→K→P2→P3→出口") }
                                    }
                                }
                                else -> {
                                    val objective = if (nearTimeWall) {
                                        if (runtimeLayer == MazeLayer.NOW) "蓝色条纹墙 · 切到未来层通过"
                                        else "橙色条纹墙 · 切到现在层通过"
                                    } else "下一目标：${mazeObjective(runtimeState)}"
                                    val stars = if (active.layout.stars.isEmpty()) "" else " · ★ $runtimeStars/3"
                                    Text("${active.title} · ${mazeLayerLabel(runtimeLayer)}$stars · $objective")
                                    val feedback = when {
                                        debugReplayRunning -> debugReplayStatus?.message ?: "Debug 回放进行中…"
                                        pendingCommand == MazeCommand.SWITCH_LAYER -> "正在切换时间层…"
                                        !focused -> "追踪已暂停 · 请返回迷宫"
                                        palmNotice.isNotEmpty() -> palmNotice
                                        commandNotice.isNotEmpty() -> commandNotice
                                        nearbyInscription != null -> "此处有碑文 · 可原地切到未来，开启现在的支路"
                                        nearBearing -> "墙上有轴承 · 走近推开，抄一条近路"
                                        trackingIssue.isNotEmpty() -> trackingIssue
                                        guidance.isNotEmpty() -> guidance
                                        expanded && controls.handsEnabled -> handStatus
                                        else -> ""
                                    }
                                    if (feedback.isNotEmpty()) Text(feedback)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(enabled = available, onClick = hudClick { requestCommand(MazeCommand.SWITCH_LAYER, "hud") }) {
                                            Text("切到${mazeLayerLabel(runtimeLayer.toggled())}")
                                        }
                                        Button(onClick = hudClick { expanded = !expanded }) {
                                            Text(if (expanded) "收起操作" else "移动与设置")
                                        }
                                    }
                                    if (expanded) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(enabled = available, onClick = hudClick { requestCommand(MazeCommand.TURN_LEFT, "hud") }) { Text("左转") }
                                            Button(enabled = available, onClick = hudClick { step.request(SystemClock.elapsedRealtime()) }) { Text("前进一步") }
                                            Button(enabled = available, onClick = hudClick { requestCommand(MazeCommand.TURN_RIGHT, "hud") }) { Text("右转") }
                                            Button(enabled = available, onClick = hudClick { changePace = true }) {
                                                Text(if (currentPace == WalkPace.STANDARD) "慢速" else "标准速度")
                                            }
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(enabled = available, onClick = hudClick { showingSettings = true }) { Text("控制设置") }
                                            Button(onClick = hudClick { showingHelp = true }) { Text(HELP_TITLE) }
                                            Button(onClick = hudClick(onLeave)) { Text(active.exitLabel) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            initial = { content, attachment ->
                if (camera != null && pitch != null && rig != null) {
                    camera.addChild(pitch)
                    pitch.addChild(rig)
                    rig.addChild(session.scene.root)
                    content.addEntity(camera)
                    content.addEntity(hud)
                } else {
                    content.addEntity(session.scene.root)
                    content.addEntity(hud)
                }
                val panel = attachment.entity("maze-controls")
                if (panel != null) hud.addChild(panel)
                Log.i("MazeStage", "maze_hud attached=${panel != null}")
            },
        )
    }
}

@Composable
private fun ControlRow(controls: MazeControls, onSettings: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(controls.status)
        if (!controls.handsEnabled) {
            Button(enabled = !controls.requesting, onClick = { controls.setHands(true) }) { Text("开启手势") }
        }
        Button(onClick = onSettings) { Text("控制设置") }
    }
}

@Composable
private fun ControlSettings(controls: MazeControls) {
    Text(controls.status)
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(enabled = !controls.requesting && !controls.handsEnabled, onClick = { controls.setHands(true) }) {
            Text(if (controls.handsEnabled) "手势已开启" else "开启手势")
        }
        Button(enabled = !controls.requesting, onClick = { controls.setHands(false) }) { Text("仅用手柄或按钮") }
    }
    Spacer(Modifier.height(8.dp))
    if (!controls.handsEnabled) Text("请开启头显手部追踪，并在系统应用权限中允许「MazeShift · 时隙迷宫」访问。")
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(enabled = controls.smoothTurning, onClick = { controls.selectSmoothTurning(false) }) {
            Text(if (controls.smoothTurning) "分段转向" else "已选 · 分段 30°")
        }
        Button(enabled = !controls.smoothTurning, onClick = { controls.selectSmoothTurning(true) }) {
            Text(if (controls.smoothTurning) "已选 · 平滑转向" else "平滑转向")
        }
        Button(onClick = controls::toggleMist) { Text(if (controls.mistEnabled) "远雾：开" else "远雾：关") }
    }
    val levels = listOf("关", "轻", "标准")
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = controls::toggleMute) { Text(if (controls.muted) "声音：静音" else "声音：开") }
        Button(enabled = !controls.muted, onClick = controls::cycleAmbience) { Text("环境：${levels[controls.ambience]}") }
        Button(enabled = !controls.muted, onClick = controls::cycleEffects) { Text("音效：${levels[controls.effects]}") }
    }
    Text("进场先张开左手，拇指捏住食指前进，松开停步。")
    Text("右手拇指捏住食指，左右移动超过 3 厘米转向。轻捏点菜单。")
    Button(onClick = controls::togglePalmSwitch) {
        Text(if (controls.palmSwitch) "托掌握拳已开 · 恢复中指切层" else "改用托掌握拳切层")
    }
    Text(if (controls.palmSwitch) "右手掌心朝上停稳 0.3 秒，看到时空球后握拳。放下手取消。仅本次运行有效。"
        else "右手伸开食指，拇指捏中指切层。也可用左摇杆或点「前进一步」。")
    Text("仅在关内游玩时读取手势。")
}

private const val HELP_TITLE = "手势与操作说明"

private enum class HelpTopic(val label: String, vararg val lines: String) {
    HANDS(
        "手势玩法",
        "在头显系统中开启手部追踪。点「控制设置」→「开启手势」，允许追踪。",
        "选择或新建档案，在「准备出发」确认显示「手势已开启 · 已授权」。",
        "点「从入口进入」即开始。先将左手放在视野内，张开手指。",
        "左手前进　拇指捏住食指约 0.25 秒。转头改变方向，松手停步。",
        "转向　右手捏住食指约 0.25 秒，左右移动超过 3 厘米。可边走边转。",
        "分段转向每次 30°，回到起点再拨或松开重捏。平滑转向偏移越大越快。可在控制设置里切换。",
        "右手切层　伸开食指，拇指捏住中指约 0.35 秒，切换现在和未来。",
        "点击菜单　右手拇指和食指轻捏一下。想走慢些，点「慢速」。",
    ),
    TROUBLESHOOTING(
        "手势没反应",
        "在档案、准备出发或关内点「控制设置」。手势开启后会自动记住。",
        "若曾拒绝授权，在头显的应用权限里为「MazeShift · 时隙迷宫」允许手部追踪。",
        "展开「移动与设置」，看向前方，点「前进一步」试走。",
        "切层、退出帮助或追踪中断后，先在视野内张开手，再重新捏合。",
        "右手切层时食指要离开拇指。每次只切一层，也可以直接点切层按钮。",
    ),
    ROUTE(
        "路线与存档",
        "「首次体验」提供固定路线引导。「随机挑战」每局换图。要存进度和获得碎片，请用档案。",
        "浅绿色菱形是你走过的岔路口，两层共享，不是机关。",
        "新图在入口区、钥匙区和 P3 区各藏一颗紫星，走近自动收集。先找钥匙区的星再触发 P2。",
        "紫星两层共享，不影响通关。档案模式集齐后通关多得一枚碎片。控制设置可关闭远雾。",
        "在出发页看入口在左前方还是右前方，进场后沿地面引导线穿过石门。",
        "时空迷宫中，蓝色条纹墙在未来开放，橙色条纹墙在现在开放。切换不改变位置。",
        "先走出门框再切回去，否则另一层的墙会挡住你。没有条纹的普通墙不能靠切层穿过。",
        "踩下中央有金色菱形的 P1 踏板打开第一道门，再去 A 区拿钥匙 K。",
        "回到 H 区触发 P2，等通路重排。去 C 区触发 P3。",
        "走到出口传送装置。迷路时看「下一目标」。",
        "抵达出口会自动结算。选「进入下一关」或「返回档案」。查看空间全图时，点下方「返回结算」。",
        "P1 和钥匙会激活未来层线索。找到线索可以打开现在层的支路。",
        "中途离开可点「保存并返回档案」，下次选择同一档案继续。",
        "在档案页点「删除存档」，核对用户名后点「确认删除」。该档案的进度、图鉴和碎片将永久删除。",
    ),
    CONTROLLER(
        "手柄操作",
        "左摇杆移动，转头改变前进方向。右手柄 A 键切换现在和未来。",
        "左手柄 Y 键切换慢速和标准速度，选择会保存在档案里。",
        "按左手柄 X 会立即回到现在层入口。保留地图，清空本关机关、紫星和路线进度。",
        "蓝色条纹墙切到未来，橙色条纹墙切回现在。若提示另一层这里是墙，先退出门框再按 A。",
    ),
}

@Composable
private fun MazeHelp(returnLabel: String, palmSwitch: Boolean, onSettings: (() -> Unit)? = null, onReturn: () -> Unit) {
    var topic by remember { mutableStateOf(HelpTopic.HANDS) }
    CenteredMenu(topic.label) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HelpTopic.entries.forEach { option ->
                Button(enabled = option != topic, onClick = { topic = option }) { Text(option.label) }
            }
        }
        Spacer(Modifier.height(16.dp))
        key(topic) {
            LazyColumn(
                modifier = Modifier.weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(topic.lines.size) { index ->
                    val line = topic.lines[index]
                    Text(if (palmSwitch && line.startsWith("右手切层"))
                        "右手切层　目视前方，掌心向上托稳，等时空球出现再握拳。放下手取消。" else line)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (onSettings != null) Button(onClick = onSettings) { Text("控制设置") }
            Button(onClick = onReturn) { Text(returnLabel) }
        }
    }
}

@Composable
internal fun ExpeditionLog(home: MazeHomeState) {
    val navigator = LocalSpatialNavigator.current
    val profiles = home.profiles
    val run = home.active
    CenteredMenu("探险记录") {
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text("蓝墙切到未来，橙墙切回现在。")
                Text("踏上 P1 或取得钥匙后，去未来寻找亮起的碑。")
                Text("读碑会打开现在的支路。集齐紫星可获得额外奖励。")
            }
            if (run != null) {
                item {
                    Text("准备出发 · ${run.title} · ${run.level.layoutHash.take(6).uppercase()}")
                    Text(mazeObjective(run.level.checkpoint.state))
                }
            }
            if (profiles.isEmpty()) {
                item { Text("新建档案并通关后，可以在这里回看探索记录。") }
            }
            items(profiles, key = { it.userId }) { user ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${user.displayName} · 已通关 ${user.completedCount} 关 · 碎片 ${user.fragments} 枚",
                        style = PicoTheme.typography.headlineMedium)
                    val level = user.currentLevel
                    if (level != null && user.receipts.lastOrNull()?.levelIndex != level.levelIndex) {
                        Text("第 ${level.levelIndex} 关 · ${mazeLayerLabel(level.checkpoint.layer)} · ${mazeObjective(level.checkpoint.state)}")
                    }
                    user.receipts.takeLast(3).asReversed().forEach { result ->
                        val explored = remember(result) { result.visitedCells.map { MazeRouteCell.parse(it).gridId }.distinct().size }
                        Text("第 ${result.levelIndex} 关 · ${result.layoutHash.take(6).uppercase()} · 探索 ${explored} 格 · 碎片 +${result.fragmentAward}")
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Button(onClick = { navigator.closeWindowContainer() }) { Text("关闭记录") }
    }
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
    MazeState.T0 -> "踩下金色菱形踏板 P1"
    MazeState.T1 -> "找到 A 区的记忆钥匙"
    MazeState.T2 -> "回到中央踏板 P2，站稳等通道打开"
    MazeState.T3 -> "踩下 C 区踏板 P3 打开出口"
    MazeState.T4 -> "前往出口传送装置"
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
                cell in layout.stars -> "★"
                id in route -> "●"
                id in visited -> "·"
                else -> "□"
            } + " "
        }
    }
}
