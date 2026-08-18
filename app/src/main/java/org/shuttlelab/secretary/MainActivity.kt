package org.shuttlelab.secretary

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlin.coroutines.cancellation.CancellationException
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import org.shuttlelab.secretary.data.Lang
import org.shuttlelab.secretary.data.Prefs
import org.shuttlelab.secretary.push.NotificationHelper
import org.shuttlelab.secretary.push.PushRegistrar
import org.shuttlelab.secretary.push.Upkeep
import org.shuttlelab.secretary.ui.AccountScreen
import org.shuttlelab.secretary.ui.AuthScreen
import org.shuttlelab.secretary.ui.rememberHaptics
import org.shuttlelab.secretary.ui.ChatScreen
import org.shuttlelab.secretary.ui.DoneScreen
import org.shuttlelab.secretary.ui.Motion
import org.shuttlelab.secretary.ui.SecretaryViewModel
import org.shuttlelab.secretary.ui.SettingsScreen
import org.shuttlelab.secretary.ui.SetupScreen
import org.shuttlelab.secretary.ui.TaskEditScreen
import org.shuttlelab.secretary.ui.TodoScreen
import org.shuttlelab.secretary.ui.rememberReduceMotion
import org.shuttlelab.secretary.ui.theme.SecretaryTheme
import org.shuttlelab.secretary.ui.theme.brandError
import org.shuttlelab.secretary.ui.theme.brandPrimary

class MainActivity : ComponentActivity() {

    companion object {
        /** 通知点击深链:打开某条任务。 */
        const val ACTION_OPEN_TASK = "org.shuttlelab.secretary.OPEN_TASK"
        const val EXTRA_TASK_ID = "task_id"
    }

    // 待消费的深链任务 id(Compose 起来之后由 LaunchedEffect 取走)。
    private var pendingTaskId by mutableStateOf<Long?>(null)

    /**
     * 通知权限申请。用 Activity Result API 而不是已废弃的
     * requestPermissions/onRequestPermissionsResult。必须在 Activity STARTED 之前
     * 注册,所以放在字段初始化里。
     * EN: notification permission request via the Activity Result API rather
     * than the deprecated requestPermissions/onRequestPermissionsResult pair.
     * Registration must happen before the activity is STARTED, hence a field.
     */
    private val notifPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        // 授权流程结束(无论准不准)才轮到电池白名单,避免两个弹窗抢焦点。
        maybeRequestBattery()
        if (!granted) return@registerForActivityResult
        // 授权完成:创建渠道 —— 授权前我们从不创建提醒渠道(见 onCreate 的守卫,
        // 以及 KeepAliveService 只建状态渠道),所以此刻是"已授权"状态下的全新
        // 创建,铃声/震动按我们的配置生效。
        // 渠道的声音/震动只在**首次创建**时生效,之后再传新配置一律被忽略;而删除
        // 后用同 ID 重建会把旧渠道连同旧设置一起复活(不是重来一次)。因此这里只
        // 创建、不修复,改策略请换新的 CHANNEL_ID。
        // EN: permission granted — create the channels. The reminders channel is
        // never created before the grant, so this is a fresh birth in the granted
        // state with our sound config applied. Sound/vibration only take effect
        // at first creation, and deleting then recreating the same id restores
        // the OLD settings rather than starting over — never "repair" here; bump
        // CHANNEL_ID instead.
        NotificationHelper.ensureChannels(this)
        // 未登录时不启动保活服务:否则会挂一条"运行中"的常驻通知,而此时根本没有
        // 可推送的账号。与 onCreate 里的同类调用保持一致。
        if (Prefs.isConfigured(this)) {
            Upkeep.ensure(this)
            PushRegistrar.registerOnStart(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 显式声明 edge-to-edge。targetSdk 36 下系统本来就会强制开启(SDK 35 起默认,
        // SDK 36 起 opt-out 被移除),但显式调用有两个作用:在 Android 15 以下也得到一致的
        // 观感,并且让"内容会画到系统栏底下、必须自己处理 insets"这件事在代码里是**写明的**,
        // 而不是靠某个 SDK 版本的默认行为默默生效。
        // EN: declare edge-to-edge explicitly. On targetSdk 36 the system enforces it anyway
        // (default from SDK 35, opt-out removed in 36), but calling it does two things: it
        // gives the same look below Android 15, and it makes "content draws under the system
        // bars and we must handle insets ourselves" a stated fact in the code rather than a
        // silent consequence of one SDK level's defaults.
        enableEdgeToEdge()
        Lang.init(this)
        pendingTaskId = taskIdFrom(intent)
        // Android 13+ 未授权前不创建渠道(授权回调里以"已授权"状态创建,
        // 保证铃声/震动默认开启);13 以下直接创建。
        // EN: don't create channels before the permission grant on Android 13+
        // (created in the granted state in onRequestPermissionsResult).
        if (Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) {
            NotificationHelper.ensureChannels(this)
        }
        // 已配置过 = 在用本 App:自动拉起保活服务 + 注册 FCM token。
        if (Prefs.isConfigured(this)) {
            Upkeep.ensure(this)
            PushRegistrar.registerOnStart(this)
        }
        // 先要通知权限,电池白名单等授权流程结束后再要(见 onRequestPermissionsResult)。
        // 两个都在 onCreate 里弹会各自启一个 Activity 抢焦点,顺序不可控;通知权限
        // 是提醒能不能响的前提,必须排在前面。
        // EN: ask for the notification permission first and defer the battery
        // whitelist until that flow finishes — both start their own activity, so
        // firing them together makes the ordering unpredictable, and the
        // notification grant is the prerequisite for reminders making a sound.
        if (!requestNotifPermission()) {
            maybeRequestBattery()
        }
        setContent {
            val vm: SecretaryViewModel = viewModel()
            // 启动即拉一次任务,从而重建本地闹钟排程。**不能**依赖 TodoScreen 的
            // LaunchedEffect:App 落地页是聊天页,不切到「待办」就永远不会刷新,
            // 重装/换机/在别处改过任务之后本地排程会一直是空的 —— 提醒就不响了。
            // EN: fetch tasks on launch so the local alarm schedule is rebuilt.
            // Must NOT rely on TodoScreen's LaunchedEffect: the app lands on the
            // chat tab, so without visiting Todo the schedule stays empty after a
            // reinstall, a device change, or an edit made elsewhere — and no
            // reminder ever fires.
            // 回到前台就刷一次。挂在 Compose 侧而不是 Activity.onResume:onResume 在
            // setContent 之前也会跑,那时 vm 还没有;而 LifecycleEventEffect 只在有
            // 组合的时候触发,天然对齐。
            // EN: refresh on returning to the foreground. Hooked on the Compose side rather
            // than Activity.onResume, which also runs before setContent when there is no vm
            // yet; LifecycleEventEffect only fires while composed, which lines up naturally.
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                if (vm.loggedIn) vm.onAppResume()
            }
            LaunchedEffect(vm.loggedIn) {
                if (vm.loggedIn) {
                    vm.onAppStart()
                    // 首次登录后走一次权限引导:国产 ROM 上那三个开关是提醒能否
                    // 到达的前提,不引导用户根本找不到。
                    if (vm.needsSetup()) vm.openSetup()
                }
            }
            // 通知栏动作(已完成 / 稍后提醒)改了任务:界面立刻重新拉取。
            //
            // 那些动作在 ReminderActionReceiver 里执行,它碰不到 ViewModel —— 少了这一步,App 开着的
            // 时候从通知栏勾掉一条任务,服务端已经改了、通知也收掉了,而列表里那一行还在原地,要等切走
            // 再切回来才消失。用户看到的是"点了没反应"。
            //
            // 跳过初值:version 从 0 开始,而这里不该在启动时白拉一次(onAppStart 已经拉过)。
            //
            // EN: a notification action changed the tasks — refetch at once. Those actions run in
            // ReminderActionReceiver, which cannot reach the ViewModel, so without this the row stays in
            // the list while the app is open even though the server is already updated and the
            // notification is gone. That reads as "I tapped it and nothing happened".
            // The initial value is skipped: version starts at 0 and this must not duplicate the fetch
            // onAppStart already did.
            LaunchedEffect(org.shuttlelab.secretary.data.TaskChanged.version) {
                if (org.shuttlelab.secretary.data.TaskChanged.version > 0 && vm.loggedIn) {
                    vm.refreshTasks()
                }
            }
            // 深链:通知点进来时落到待办列表。
            LaunchedEffect(pendingTaskId) {
                pendingTaskId?.let { id ->
                    pendingTaskId = null
                    vm.openTaskById(id)
                }
            }
            SecretaryTheme(themePref = vm.themePref, dynamicColor = vm.useDynamicColor) {
                MainScaffold(vm)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 回到前台:校验通知渠道 + 重新上报 FCM token。
        // 注意:Android 13+ 在授权前不创建渠道 —— 渠道在"已授权"状态下创建
        // 才能保证铃声/震动默认开启(和其他 App 行为一致);授权由
        // onRequestPermissionsResult 回调里创建。
        // EN: on resume — verify channels (Android 13+ only creates them once
        // the permission is granted, see onRequestPermissionsResult) and
        // re-register the FCM token.
        if (Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) {
            NotificationHelper.ensureChannels(this)
        }
        if (Prefs.isConfigured(this)) {
            PushRegistrar.registerOnStart(this)
        }
    }

    // 通知深链:点提醒直接打开对应任务。singleTop 下 App 已在前台时走这里。
    // EN: notification deep link — tapping a reminder opens that task. With
    // singleTop this is the path taken when the app is already running.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingTaskId = taskIdFrom(intent)
    }

    private fun taskIdFrom(intent: Intent?): Long? {
        if (intent?.action != ACTION_OPEN_TASK) return null
        return intent.getLongExtra(EXTRA_TASK_ID, -1L).takeIf { it >= 0 }
    }

    // Android 13+ 需要运行时通知权限,否则提醒静默丢失。
    // 返回 true 表示已弹出授权框(后续动作要等 notifPermission 回调),
    // false 表示无需申请。
    // EN: returns true when a permission dialog was actually shown, so the
    // caller knows to defer follow-up prompts to the notifPermission callback.
    private fun requestNotifPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            return true
        }
        return false
    }

    // 引导加入电池优化白名单(未豁免时弹一次;被拒就静默,用户可在设置页手动来)
    private fun maybeRequestBattery() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) return
        try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName"),
                ),
            )
        } catch (_: Exception) {
        }
    }
}

@Composable
fun MainScaffold(vm: SecretaryViewModel = viewModel()) {
    // 全应用一个 Snackbar 宿主,挂在所有页面之上。
    //
    // 放在根上而不是每个 Scaffold 里:设置页、账号页、编辑页各自有 Scaffold,分别挂一个
    // 宿主会让提示在切页时消失 —— 而「撤销」恰恰要在提示还在的时候能点到。挂在根上,
    // 提示的存活与当前显示哪一页无关。
    //
    // EN: one app-wide snackbar host, above every page. It sits at the root rather than in
    // each Scaffold: Settings, Account and the editor each have their own, and a host per
    // Scaffold would drop the message when the page changes — while Undo specifically needs
    // to stay tappable. At the root, a message's lifetime is independent of which page shows.
    val hostState = remember { SnackbarHostState() }
    val haptics = rememberHaptics(vm)
    LaunchedEffect(vm.snack) {
        val s = vm.snack ?: return@LaunchedEffect
        vm.snack = null
        val result = hostState.showSnackbar(
            message = s.text,
            actionLabel = s.actionLabel,
            withDismissAction = s.actionLabel == null,
            duration = if (s.actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) {
            haptics.confirm()
            s.action?.invoke()
        }
    }

    // 系统返回键。没有它时,在设置/编辑/登录/账号这些全屏页按返回会**直接退出 App** ——
    // 每个页面都有自己的返回箭头,唯独手机的返回键没接。栈空(在主 tab 上)时不拦截,
    // 交回系统去退出。
    // EN: system Back. Without this, pressing it on a full-screen page — Settings, the
    // editor, login, account — quit the app outright: each page had its own back arrow
    // but the phone's own button was never wired. When the stack is empty (on a main
    // tab) it stays disabled so the system exits as usual.
    /*
     * 预测式返回(Predictive Back)。
     *
     * targetSdk 36 下这个特性是默认开启的,但**能不能看到返回预览取决于用哪个 API**:
     * 旧的 `BackHandler` 拦截返回事件后,系统无从知道我们打算返回,于是不画预览动画,手势
     * 拖到一半松手就只是内容突然换掉。`PredictiveBackHandler` 提供的是**手势进度流**,拖动
     * 过程中系统能把当前页往后缩、露出上一页,松手才真正提交;中途取消则回弹。
     *
     * 这里只消费进度、不按进度自己做变换 —— 页面转场已经由 AnimatedContent 负责(见下),
     * 系统提供的是窗口层面的预览。两边各管一层,叠在一起才是完整的返回手势。
     *
     * `completion` 正常走完代表用户确实要返回;抛出 CancellationException 代表手势被取消,
     * 那时**什么都不能做** —— 早期实现常犯的错就是在 finally 里执行返回,于是取消手势也退了页。
     *
     * EN: predictive back. The feature is on by default under targetSdk 36, but whether the
     * user SEES the preview depends on which API is used: the old BackHandler consumes the
     * event, leaving the system no way to know we intend to go back, so it draws no preview and
     * a half-dragged gesture just swaps the content. PredictiveBackHandler exposes the gesture
     * as a progress flow, letting the system shrink the current page and reveal the previous one
     * during the drag, committing only on release and springing back on cancel.
     *
     * The progress is consumed without being turned into our own transform: page transitions are
     * AnimatedContent's job below, while the system supplies the window-level preview. Each
     * layer handles its own, and together they make the whole gesture.
     *
     * Reaching completion means the user really is going back; a thrown CancellationException
     * means the gesture was cancelled, and then nothing must happen — the classic mistake is to
     * navigate in a finally block, which makes a cancelled gesture leave the page anyway.
     */
    PredictiveBackHandler(enabled = vm.canGoBack) { progress ->
        try {
            progress.collect { /* 系统负责画预览;这里不需要自己变换 */ }
            vm.back()
        } catch (_: CancellationException) {
            // 手势被取消:停留在当前页。
        }
    }

    val reduceMotion = rememberReduceMotion()

    Box(Modifier.fillMaxSize()) {
        // 页面转场。方向来自导航栈,所以"往里走"和"退出来"看起来不一样 —— 那是一条免费的
        // 空间线索,少了它每次换页都只是内容突然被替换掉,用户得靠读标题才知道发生了什么。
        //
        // 三种关系对应三种动效:深入(滑入)、返回(滑出)、同级切换(淡入淡出)。tab 之间
        // 用滑动是错的:它们是并列的,不存在谁在谁里面,滑动会暗示一个不存在的层级。
        //
        // 位移只用四分之一屏宽而不是整屏:整屏平移看起来是在"搬运"界面,而 M3 的转场是让
        // 新内容在原地成形,位移只负责提示来向。
        //
        // EN: page transitions. The direction comes from the navigation stack so descending
        // and backing out look different — a free spatial cue, without which changing pages
        // is just content being swapped and the user has to read the title to know what
        // happened. Three relationships, three motions: descend (slide in), back (slide out),
        // sibling (cross-fade). Sliding between tabs would be wrong: they are peers, neither
        // contains the other, and a slide implies a hierarchy that isn't there. The offset is
        // a quarter of the width rather than a full screen — a full-width translation looks
        // like the UI is being carted around, whereas an M3 transition has the new content
        // form in place and uses displacement only to hint where it came from.
        AnimatedContent(
            targetState = vm.screen,
            transitionSpec = {
                when {
                    reduceMotion -> EnterTransition.None togetherWith ExitTransition.None
                    vm.navDirection == SecretaryViewModel.Nav.Forward ->
                        (slideInHorizontally(Motion.pageSpec()) { it / 4 } +
                            fadeIn(Motion.pageSpec())) togetherWith
                            (slideOutHorizontally(Motion.exitSpec()) { -it / 8 } +
                                fadeOut(Motion.exitSpec()))
                    vm.navDirection == SecretaryViewModel.Nav.Back ->
                        (slideInHorizontally(Motion.pageSpec()) { -it / 8 } +
                            fadeIn(Motion.pageSpec())) togetherWith
                            (slideOutHorizontally(Motion.exitSpec()) { it / 4 } +
                                fadeOut(Motion.exitSpec()))
                    else -> fadeIn(Motion.pageSpec()) togetherWith fadeOut(Motion.exitSpec())
                }
            },
            label = "screen",
        ) { screen ->
            // 未登录也可以浏览主界面;全屏页隐藏底部导航。
            // EN: the main tabs are browsable without logging in; full-screen pages hide
            // the bottom bar.
            when (screen) {
                SecretaryViewModel.Screen.TaskEdit -> TaskEditScreen(vm)
                SecretaryViewModel.Screen.Settings -> SettingsScreen(vm)
                SecretaryViewModel.Screen.Auth -> AuthScreen(vm)
                SecretaryViewModel.Screen.Setup -> SetupScreen(vm)
                SecretaryViewModel.Screen.Account -> AccountScreen(vm)
                else -> MainTabs(vm)
            }
        }
        // 提示条必须让开底部标签栏。
        //
        // 它原来只加了 navigationBarsPadding() —— 那让开的是**系统**导航栏,而不是 App 自己的
        // NavigationBar。这个宿主刻意放在 tabs 的 Scaffold **之外**(为了让一条提示能活过翻页),
        // 代价就是 Scaffold 的 innerPadding 帮不到它,于是提示条被画在标签栏**上面**。
        // 后果不只是难看:删除的「撤销」按钮就压在「待办」那个 tab 上,用户根本没注意到有撤销可点 ——
        // 这正是把删除的安全网从"事后撤销"改成"事前确认"的直接起因。而完成任务的撤销仍然存在,它也
        // 需要真的能被看见、被点到。
        //
        // 只在主页签上让开:全屏页(编辑、设置、账号……)没有标签栏,那里多让 80dp 会把提示条吊在半空。
        //
        // EN: the snackbar has to clear the bottom tab bar. It only had navigationBarsPadding(), which
        // clears the SYSTEM navigation bar, not the app's own NavigationBar. This host sits deliberately
        // OUTSIDE the tabs Scaffold so a message survives a page change, and the price is that the
        // Scaffold's innerPadding cannot help it — so the snackbar was drawn ON TOP of the tab bar. Not
        // merely ugly: the delete "Undo" button sat over the "Todo" tab, so nobody noticed an undo was
        // offered at all — the direct cause of moving delete's safety net from undo-afterwards to
        // confirm-beforehand. Complete still offers an Undo, and that one needs to be genuinely visible
        // and tappable.
        // Only inset on the main tabs: full-screen pages (editor, settings, account…) have no tab bar,
        // where an extra 80dp would leave the message floating in mid-air.
        SnackbarHost(
            hostState = hostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = if (vm.screen.isTab) 80.dp else 0.dp),
        )
    }
}

// 三个主页签:聊天 / 待办 / 已完成;右上角文字按钮进设置。
// EN: the three main tabs — Chat / Todo / Done; the text button opens Settings.
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun MainTabs(vm: SecretaryViewModel) {
    val haptics = rememberHaptics(vm)
    Scaffold(
        topBar = {
            // 标题省略:当前 tab 由底部导航指示,顶栏左侧只放用户名 + 同步状态。
            // EN: no page title — the tab bar shows where you are; the top-left
            // holds the username + last-sync time.
            TopAppBar(
                title = {
                    if (vm.loggedIn) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // 用户名 → 账号页。以前点它直接弹「退出登录?」—— 点自己的
                            // 名字得到一个注销确认框是个陷阱:名字读起来像"查看我的账号"。
                            // EN: the username opens the account page. It used to fire
                            // "Log out?" straight away, which is a trap: a name reads as
                            // "view my account", not as "sign out".
                            Text(
                                "@" + vm.username.take(10),
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Medium,
                                color = brandPrimary(),
                                maxLines = 1,
                                modifier = Modifier.clickable(onClick = haptics.clicking { vm.openAccount() }),
                            )
                            Spacer(Modifier.width(8.dp))
                            val status = when {
                                vm.syncFailed -> Lang.t("Sync failed", "同步失败")
                                vm.lastSyncAt != null -> Lang.t("Synced at", "最近同步") + " " + vm.lastSyncAt
                                else -> ""
                            }
                            if (status.isNotEmpty()) {
                                Text(
                                    status,
                                    fontSize = 12.sp,
                                    color = if (vm.syncFailed) brandError()
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                },
                actions = {
                    // 操作进行中:小转圈。
                    if (vm.actionBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.padding(end = 4.dp).size(16.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                    // 未登录:语言开关 + 登录。
                    //
                    // 语言开关平时藏在设置里,但**没登录的人恰恰最需要它** —— 如果默认语言
                    // 猜错了,他连"登录"引导文案都读不懂,更不会想到去设置里翻。这一个保持
                    // 文字而不是图标:"中 / EN" 自己就说明了一切,而任何地球图标都不能告诉
                    // 用户按下去会变成哪种语言。登录之后它收回设置页。
                    //
                    // EN: a language toggle, then Log in. The switch normally lives in
                    // Settings, but a not-logged-in user needs it most: if the default guess
                    // was wrong they cannot even read the onboarding copy, let alone think to
                    // dig through Settings. This one stays text rather than an icon — "中 /
                    // EN" says it all, while no globe icon can tell you which language you
                    // are about to get. It returns to Settings once logged in.
                    if (!vm.loggedIn) {
                        val ctx = LocalContext.current
                        TextButton(onClick = haptics.selecting { Lang.set(ctx, if (Lang.current == "zh") "en" else "zh") }) {
                            Text(
                                if (Lang.current == "zh") "EN" else "中",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = haptics.clicking { vm.navigate(SecretaryViewModel.Screen.Auth) }) {
                            Text(Lang.t("Log in", "登录"), color = brandPrimary())
                        }
                    }
                    // 新建任务。之前这是待办页右下角的一个 FAB,而 FAB 在 Material 里的含义是"本屏最重要
                    // 的动作" —— 待办页最重要的动作是**看和勾掉**,不是新建。按本产品的定位,任务是靠说话
                    // 建出来的(agent 的 add_task 才是主创建路径,REST 那个接口 App 几乎不用),所以那个 FAB
                    // 把次要路径提成了主要的;而它还浮在列表上面,实际挡住了最后几行、点不到。
                    // 挪到顶栏之后遮挡从结构上消失(顶栏图标不可能盖住内容),手动新建也回到它应有的位置:
                    // 一个"不想走一次模型往返"时用的快捷入口。已完成页的「记一笔」用的就是同一个做法。
                    //
                    // 放在「设置」**之前**:actions 是靠右对齐的 Row,插在设置之后会让设置在切到待办页时
                    // 左右跳动;插在前面则设置永远钉在最右边,位置稳定。
                    //
                    // 用 expandHorizontally/shrinkHorizontally 而不是 scaleIn/scaleOut:只做缩放的话图标
                    // 一出现就占满宽度,设置会先被**瞬间挤开**再看到加号淡入。
                    //
                    // 离线时收起。新建任务要打服务端,离线点它只会失败 —— 而且待办页此刻是只读的,留一个
                    // 能新建的按钮会自相矛盾。
                    //
                    // EN: create a task. This used to be a FAB in the Todo screen's bottom-right corner, but
                    // in Material a FAB means "the most important action on this screen" — and on the todo
                    // list that action is REVIEWING AND TICKING OFF, not creating. By this product's
                    // positioning tasks are created by talking (the agent's add_task is the primary creation
                    // path; the REST endpoint is one the app barely uses), so the FAB promoted the secondary
                    // path to primary status — while also floating over the list and actually covering the
                    // last rows, making them untappable. In the app bar the obstruction is structurally gone
                    // (a bar icon cannot cover content) and manual creation returns to what it is: a shortcut
                    // for when you do not want a model round trip. The Done screen's "log an entry" does the
                    // same thing.
                    // Placed BEFORE Settings: actions is an end-aligned Row, so inserting after Settings
                    // would shift Settings sideways whenever Todo is selected; before it, Settings stays
                    // pinned to the right edge. expandHorizontally/shrinkHorizontally rather than
                    // scaleIn/scaleOut because a scale-only enter measures at full width immediately, so
                    // Settings would jump sideways before the plus faded in. Retracted while offline: a
                    // create needs the server, and the Todo screen is read-only at that moment.
                    AnimatedVisibility(
                        visible = vm.loggedIn &&
                            vm.screen == SecretaryViewModel.Screen.Todo &&
                            !vm.tasksOffline,
                        enter = fadeIn(Motion.elementSpec()) + expandHorizontally(Motion.elementSpec()),
                        exit = fadeOut(Motion.elementSpec()) + shrinkHorizontally(Motion.elementSpec()),
                    ) {
                        IconButton(onClick = haptics.clicking { vm.newTask() }) {
                            Icon(
                                Icons.Filled.Add,
                                contentDescription = Lang.t("New task", "新建任务"),
                                tint = brandPrimary(),
                            )
                        }
                    }
                    IconButton(onClick = haptics.clicking { vm.navigate(SecretaryViewModel.Screen.Settings) }) {
                        Icon(
                            Icons.Filled.Settings,
                            contentDescription = Lang.t("Settings", "设置"),
                            tint = brandPrimary(),
                        )
                    }
                    // 溢出菜单只在真的有条目时出现。空的「⋮」是纯粹的噪音,而"清空聊天记录"
                    // 也不该作为顶栏上一个常驻的、和「设置」等大的红色按钮 —— 它是个破坏性
                    // 操作,一年用一次,却一直摆在最容易误触的位置。
                    // EN: the overflow appears only when it actually has entries. An empty "⋮"
                    // is pure noise, and "clear chat history" does not belong as a permanent
                    // red button sized like Settings: it is destructive, used about once a
                    // year, and sat in the easiest place on screen to hit by accident.
                    if (vm.loggedIn && vm.screen == SecretaryViewModel.Screen.Chat) {
                        var menuOpen by remember { mutableStateOf(false) }
                        IconButton(onClick = haptics.clicking { menuOpen = true }) {
                            Icon(
                                Icons.Filled.MoreVert,
                                contentDescription = Lang.t("More", "更多"),
                            )
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(Lang.t("Refresh", "刷新")) },
                                onClick = haptics.clicking {
                                    menuOpen = false
                                    vm.refreshMessages()
                                },
                                leadingIcon = {
                                    Icon(Icons.Filled.Refresh, contentDescription = null)
                                },
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        Lang.t("Clear chat history", "清空聊天记录"),
                                        color = brandError(),
                                    )
                                },
                                onClick = haptics.clicking {
                                    menuOpen = false
                                    vm.clearChatPending = true
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.DeleteSweep,
                                        contentDescription = null,
                                        tint = brandError(),
                                    )
                                },
                            )
                        }
                    }
                },
            )
        },
        bottomBar = { TabBar(vm) },
    ) { innerPadding ->
        // consumeWindowInsets 是这里的关键,不是可省的一句。
        //
        // Scaffold 已经用 innerPadding 把底栏的高度让了出来;而 ChatScreen 又加了 imePadding()。
        // 两者会**叠加**:键盘弹出时,内容被顶起"底栏高度 + 键盘高度",而底栏本身此刻正被键盘盖住 ——
        // 于是输入框和键盘之间空出一条正好等于底栏高度的带子。
        //
        // consumeWindowInsets(innerPadding) 声明这部分内边距已经被消费掉了,于是嵌套的 imePadding()
        // 只补上"键盘高度里尚未被覆盖的那一部分",总和恰好等于键盘高度,空隙消失。
        //
        // EN: consumeWindowInsets is load-bearing here. The Scaffold has already reserved the bottom
        // bar's height via innerPadding, and ChatScreen additionally applies imePadding(). The two
        // ADD UP: when the keyboard opens the content is pushed by bottom-bar height PLUS keyboard
        // height, while the bottom bar itself is hidden behind the keyboard — leaving a band of empty
        // space between the input and the keyboard exactly as tall as the bottom bar.
        // Consuming innerPadding declares that padding already applied, so the nested imePadding()
        // contributes only the part of the IME inset not covered by it. The total is the keyboard
        // height and the gap is gone.
        Box(
            Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding),
        ) {
            when (vm.screen) {
                SecretaryViewModel.Screen.Chat -> ChatScreen(vm)
                SecretaryViewModel.Screen.Todo -> TodoScreen(vm)
                SecretaryViewModel.Screen.Done -> DoneScreen(vm)
                else -> Unit
            }
        }
    }
}

/**
 * 底部导航。M3 的 [NavigationBar]:图标 + 标签,选中项带 pill 形指示器。
 *
 * 换掉了原来手搓的"纯文字 + 竖分隔线 + 自绘下划线"版本 —— 那一版 22sp 的字撑起 56dp 高,
 * 三个标签之间的竖线在任何原生 Android 界面上都找不到对应物,选中态只靠颜色和一条 24dp
 * 的横条表达。图标让每个 tab 在扫视时就能认出来(不必逐个读字),指示器与系统其它应用一致,
 * 而且无障碍服务能正确播报"标签 2/3 已选中"—— 手搓的 Box + clickable 做不到这件事。
 *
 * EN: bottom navigation, M3's [NavigationBar] — icons plus labels with the selected pill
 * indicator. This replaces a hand-rolled "text only + vertical dividers + custom underline"
 * bar whose 22sp labels forced a 56dp height, whose dividers between tabs have no counterpart
 * anywhere in native Android, and whose selected state was carried by colour plus a 24dp
 * bar. Icons make each tab recognisable at a glance instead of read word by word, the
 * indicator matches every other app on the device, and accessibility services now announce
 * "tab 2 of 3, selected" — which a hand-rolled Box + clickable cannot do.
 */
@Composable
private fun TabBar(vm: SecretaryViewModel) {
    val haptics = rememberHaptics(vm)
    val items = listOf(
        Triple(SecretaryViewModel.Screen.Chat, Lang.t("Chat", "聊天"), Icons.AutoMirrored.Filled.Chat),
        Triple(SecretaryViewModel.Screen.Todo, Lang.t("Todo", "待办"), Icons.AutoMirrored.Filled.FormatListBulleted),
        Triple(SecretaryViewModel.Screen.Done, Lang.t("Done", "已完成"), Icons.Filled.DoneAll),
    )
    NavigationBar {
        items.forEach { (screen, label, icon) ->
            NavigationBarItem(
                selected = vm.screen == screen,
                // 切 tab 用最轻的 select 档,而不是普通点击那一档 —— 换位置比按下一个键更轻。
                // EN: a tab switch uses the lightest select level rather than the tap level —
                // changing place is a lighter event than pressing a key.
                onClick = haptics.selecting { vm.navigate(screen) },
                icon = { Icon(icon, contentDescription = null) },
                // labelLarge (14sp) 而不是 NavigationBar 默认的 labelMedium (12sp)。
                // 这三个标签是全 App 使用频率最高的文字,而 12sp 在这个位置偏小 —— 手搓的旧底栏
                // 用的是 22sp,虽然那个尺寸配上图标会挤,但 12sp 确实退得太多。14sp 是在"保住图标
                // 与 M3 指示器"的前提下能取到的一档。
                // EN: labelLarge (14sp) rather than NavigationBar's default labelMedium (12sp).
                // These three labels are the most-read text in the app and 12sp is small for the
                // position — the hand-rolled bar this replaced used 22sp, which would crowd the
                // icons, but 12sp overcorrected. 14sp is the step available while keeping the icons
                // and the M3 indicator.
                label = { Text(label, style = MaterialTheme.typography.labelLarge) },
            )
        }
    }
}
