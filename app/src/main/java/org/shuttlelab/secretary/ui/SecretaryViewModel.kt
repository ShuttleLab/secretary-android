package org.shuttlelab.secretary.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.shuttlelab.secretary.data.ApiClient
import org.shuttlelab.secretary.data.ApiException
import org.shuttlelab.secretary.data.Lang
import org.shuttlelab.secretary.data.MessageDto
import org.shuttlelab.secretary.data.Prefs
import org.shuttlelab.secretary.data.ChatCache
import org.shuttlelab.secretary.data.JournalDto
import org.shuttlelab.secretary.data.JournalForm
import org.shuttlelab.secretary.data.TaskCache
import org.shuttlelab.secretary.data.TaskDto
import org.shuttlelab.secretary.data.TaskForm
import org.shuttlelab.secretary.data.Times

// 全应用共享的状态与动作。数据源只有服务端;本地只存登录凭据(设备 key)。
// EN: app-wide state and actions. The server is the only data source; the
// device only stores the login credential (per-device API key).
class SecretaryViewModel(app: Application) : AndroidViewModel(app) {
    private val api = ApiClient()
    private val ctx get() = getApplication<Application>()

    companion object {
        const val CHAT_PAGE_SIZE = 20
    }

    // --- 登录态 / 配置 ---
    // 服务器地址写死(内置默认),不再开放修改。
    // EN: server URL is hardcoded (baked-in default), not user-configurable.
    val baseUrl = Prefs.DEFAULT_BASE_URL
    var apiKey by mutableStateOf(Prefs.get(ctx, Prefs.KEY_API_KEY))
    var username by mutableStateOf(Prefs.get(ctx, Prefs.KEY_USERNAME))
    var deviceName by mutableStateOf(Prefs.get(ctx, Prefs.KEY_DEVICE_NAME).ifBlank { Prefs.defaultDeviceName() })
    var timezone by mutableStateOf(Prefs.get(ctx, Prefs.KEY_TZ).ifBlank { "Asia/Shanghai" })
    var authBusy by mutableStateOf(false)
    var authError by mutableStateOf<String?>(null)

    // 主题偏好("system"|"light"|"dark"):状态驱动根 Theme 立即重绘。
    var themePref by mutableStateOf(Prefs.get(ctx, Prefs.KEY_THEME, "system"))

    fun setTheme(t: String) {
        themePref = t
        Prefs.put(ctx, Prefs.KEY_THEME, t)
    }

    // Material You:按壁纸取色(Android 12+)。默认关 —— 见 Theme.kt 里的理由。
    // EN: Material You wallpaper-derived colour (Android 12+). Off by default; see Theme.kt.
    var useDynamicColor by mutableStateOf(Prefs.get(ctx, Prefs.KEY_DYNAMIC_COLOR) == "1")

    // 触感反馈开关。"0" 才是关,其余(含未设置)都是开 —— 见 Prefs.KEY_HAPTICS。
    // EN: the haptics switch. Only "0" is off; anything else including unset is on.
    var hapticsEnabled by mutableStateOf(Prefs.get(ctx, Prefs.KEY_HAPTICS) != "0")

    fun setHaptics(on: Boolean) {
        hapticsEnabled = on
        Prefs.put(ctx, Prefs.KEY_HAPTICS, if (on) "1" else "0")
    }

    fun setDynamicColor(on: Boolean) {
        useDynamicColor = on
        Prefs.put(ctx, Prefs.KEY_DYNAMIC_COLOR, if (on) "1" else "0")
    }

    // 首次进入未登录 → 显示登录页;登录成功后回填。
    var loggedIn by mutableStateOf(apiKey.isNotBlank())

    // 账号被管理员停用。/me 返回 is_disabled 时置位 —— 以前它只写进一个从不渲染的字段,
    // 于是"账号被停用"在界面上完全看不见:所有请求失败,却没有任何地方说明原因。
    // EN: the account was disabled by an administrator, set from /me's is_disabled.
    // This used to be written to a field that was never rendered, so a disabled account
    // was completely invisible in the UI: every request failed with nothing saying why.
    var accountDisabled by mutableStateOf(false)

    // --- 首页:聊天 ---
    /**
     * 聊天记录。与 [tasks] 同样从快照播种、同样写穿 —— 乐观上屏的用户消息因此也会被存下来,
     * 那正是断网时最想看到的那一条("我刚才说了什么")。
     * EN: the chat. Seeded from the snapshot and write-through like [tasks], so the optimistically
     * rendered user message is persisted too — which is exactly the one worth having offline
     * ("what did I just say").
     */
    private var messagesState by mutableStateOf(ChatCache.load(ctx))

    var messages: List<MessageDto>
        get() = messagesState
        set(value) {
            messagesState = value
            ChatCache.save(ctx, value)
        }

    var chatBusy by mutableStateOf(false)

    /**
     * 显示中的聊天是否为离线快照。与 [tasksOffline] 同理:界面据此明说数据是旧的,并禁用发送。
     * 离线时**不排队**待发消息 —— 一条消息的价值在于当时得到回应,几小时后自动发出去只会换来一个
     * 用户已经不在等的答案。
     * EN: whether the visible chat is an offline snapshot. Like [tasksOffline]: the UI says the data
     * is stale and disables sending. Nothing is queued for later — a message's value is a reply AT
     * THE TIME, and sending it hours later earns an answer nobody is waiting for any more.
     */
    var messagesOffline by mutableStateOf(false)
        private set

    val messagesCachedAt: String get() = ChatCache.savedAt(ctx)

    // --- 待办 ---
    private var tasksState by mutableStateOf(TaskCache.load(ctx))

    /**
     * 待办列表。初值来自本地快照,所以断网打开 App 也立刻有内容,而不是先空一屏再报错。
     *
     * setter **写穿到快照**。这一点不是优化,是修一个真实的不一致:快照原先只在 refreshTasks
     * 成功时写,而完成/删除任务是乐观更新 —— 它们改的是内存里的 tasks,快照毫不知情。于是
     * "完成一条任务 → 断网重开 App" 会看到那条已完成的任务**又回来了**,而且它就摆在待办列表里,
     * 像是操作没生效。
     *
     * 修法刻意是**结构性**的而不是"记得在那两处也更新一下快照":把持久化绑在 setter 上,任何
     * 改动 tasks 的路径(包括以后新增的)都自动一致,漂移不再是需要记住的事。
     *
     * 时间戳不在这里写(见 [TaskCache.save]):否则一次纯本地的乐观更新会把"最后同步于"刷成刚刚。
     *
     * EN: the todo list, seeded from the local snapshot so opening the app without a network shows
     * content immediately instead of an empty screen followed by an error.
     *
     * The setter WRITES THROUGH to the snapshot. That is not an optimisation but a fix for a real
     * inconsistency: the snapshot used to be written only on a successful refreshTasks, while
     * completing and deleting are optimistic — they change the in-memory list and the snapshot
     * knows nothing about it. So "complete a task, go offline, reopen the app" showed that
     * completed task BACK in the todo list, as though the action had never taken.
     *
     * The fix is deliberately structural rather than "remember to update the snapshot in those two
     * places too": binding persistence to the setter makes every path that mutates tasks — including
     * ones added later — consistent by construction, so drift stops being something to remember.
     *
     * The timestamp is not written here (see [TaskCache.save]), or a purely local optimistic update
     * would refresh "last synced at" to now.
     */
    var tasks: List<TaskDto>
        get() = tasksState
        set(value) {
            tasksState = value
            TaskCache.save(ctx, value)
        }

    var loadingTasks by mutableStateOf(true)

    /**
     * 当前显示的列表是不是**离线快照**(最近一次同步失败,且手里只有缓存)。
     *
     * 这个标志有两个用途,缺一不可:界面据此**明说**"这是离线数据 + 最后同步时间",以及据此
     * 把待办页切成**只读**。只做前者会让用户对着陈旧数据做修改,而每一次修改都会失败或者
     * 基于错误的前提;只做后者则是无声地禁用一切,用户不知道为什么点不动。
     *
     * EN: whether the visible list is an OFFLINE snapshot (the last sync failed and only the
     * cache is in hand). It serves two purposes and needs both: the UI SAYS "offline data, last
     * synced at X", and the Todo screen goes read-only. Doing only the first lets people edit
     * stale data, where every edit either fails or rests on a false premise; doing only the
     * second silently disables everything with no explanation.
     */
    var tasksOffline by mutableStateOf(false)
        private set

    /** 快照的同步时刻(RFC3339 UTC),供界面显示"最后同步于"。 */
    val tasksCachedAt: String get() = TaskCache.savedAt(ctx)

    // --- 已完成页 ---
    var doneTasks by mutableStateOf<List<TaskDto>>(emptyList())
    var loadingDone by mutableStateOf(false)

    /** 日志条目。与已完成任务合成同一条时间线,见 [doneTimeline]。 */
    var journal by mutableStateOf<List<JournalDto>>(emptyList())

    // 任务增删改等操作进行中(顶栏显示小转圈)。
    // EN: a task CRUD operation is in flight (small spinner in the top bar).
    var actionBusy by mutableStateOf(false)

    /**
     * 一条一次性提示,可带一个动作。
     *
     * 取代原来的 Toast。Toast 不属于 M3、样式不受控,而且**装不下动作按钮** —— 这正是
     * 「撤销」缺失的原因:完成任务是乐观更新,行立刻消失,误点之后唯一的补救是去「已完成」
     * 里翻出来。能承载动作的提示是把它补上的前提,所以先换掉承载方式。
     *
     * EN: a one-shot message that can carry an action, replacing Toast. Toast is not M3,
     * its appearance is out of our hands, and it cannot hold an action button — which is
     * precisely why Undo was missing: completing a task is optimistic, the row vanishes at
     * once, and the only recovery from a mis-tap was digging through Done. A message that
     * can carry an action is the prerequisite, so the carrier is replaced first.
     */
    data class Snack(
        val text: String,
        val actionLabel: String? = null,
        val action: (() -> Unit)? = null,
    )

    var snack by mutableStateOf<Snack?>(null)

    // 最近一次与服务端同步的状态(顶栏用户名下方显示)。
    // EN: latest sync status, shown under the username in the top bar.
    var lastSyncAt by mutableStateOf<String?>(null) // "HH:mm:ss" 本地时间
    var syncFailed by mutableStateOf(false)

    private fun markSynced() {
        lastSyncAt = java.time.LocalTime.now()
            .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))
        syncFailed = false
    }

    private fun markSyncFailed() {
        syncFailed = true
    }

    fun showMessage(msg: String) { snack = Snack(msg) }

    // --- 页面导航 ---
    /**
     * 全部页面。前三个是主 tab(底栏可达,互为根),其余是全屏页(压栈)。
     * EN: every page. The first three are the main tabs (reachable from the bottom
     * bar, roots of their own); the rest are full-screen pages that stack.
     */
    enum class Screen {
        Chat, Todo, Done, TaskEdit, Settings, Auth, Setup, Account;

        /** 主 tab 互为根:切 tab 是换位置,不是往里走。 */
        val isTab: Boolean get() = this == Chat || this == Todo || this == Done
    }

    /**
     * 当前页面。只能经 [navigate] / [back] / [resetTo] 改动,所以每一次前进都被记进
     * 回退栈 —— 之前各处直接赋值,系统返回键因此**完全没有实现**:在设置页、任务编辑页、
     * 登录页按返回会直接退出 App,而不是回到上一页。栈也顺带取代了原来那个只记得一个
     * 位置的 settingsReturnTab,以及三个各自写死目标的 backFromXxx。
     *
     * EN: the current page, mutable only through [navigate] / [back] / [resetTo] so
     * every forward move is recorded. Screens used to assign it directly, which is
     * why system Back was never implemented at all: pressing it on Settings, the task
     * editor or the login page quit the app instead of going back. The stack also
     * replaces settingsReturnTab (which remembered exactly one location) and the three
     * backFromXxx helpers that each hard-coded a destination.
     */
    var screen by mutableStateOf(Screen.Chat)
        private set

    /**
     * 最近一次导航的方向。转场动画靠它决定往哪边滑 —— 没有方向,前进和返回的动效一模一样,
     * 用户就失去了"我在往里走还是在退出来"这条免费的空间线索。
     * EN: the direction of the last navigation. Transitions use it to pick which way to
     * slide: without it, going in and coming back animate identically and the user loses a
     * free spatial cue about whether they are descending or backing out.
     */
    enum class Nav { Forward, Back, Sideways }

    var navDirection by mutableStateOf(Nav.Sideways)
        private set

    private val backStack = ArrayDeque<Screen>()

    /** 回退栈深度上限。正常最多两三层,给出余量后仍然有界,防止异常路径无限增长。 */
    private val maxBackDepth = 8

    val canGoBack: Boolean get() = backStack.isNotEmpty()

    fun navigate(to: Screen) {
        if (to == screen) return
        // 同级之间(tab 到 tab)是横向移动,不是深入 —— 转场该用淡入淡出而不是滑动。
        // EN: tab to tab is lateral movement, not descent — that transition should
        // cross-fade rather than slide.
        navDirection = if (to.isTab && screen.isTab) Nav.Sideways else Nav.Forward
        if (to.isTab) {
            // 切 tab = 换根,历史清空;否则从设置返回会退回上一个 tab,而不是它自己。
            // EN: switching tabs replaces the root and clears history; otherwise
            // backing out of Settings would land on a previous tab, not this one.
            backStack.clear()
        } else {
            backStack.addLast(screen)
            while (backStack.size > maxBackDepth) backStack.removeFirst()
        }
        screen = to
    }

    /** 返回上一页;栈空时返回 false,交给系统(退出 App)。 */
    fun back(): Boolean {
        val prev = backStack.removeLastOrNull() ?: return false
        navDirection = Nav.Back
        screen = prev
        return true
    }

    /** 回到某个 tab 并清空历史(登录、退出、删号之后:旧历史已经无意义)。 */
    fun resetTo(tab: Screen) {
        backStack.clear()
        navDirection = Nav.Sideways
        screen = tab
    }

    var editingTask by mutableStateOf<TaskDto?>(null)

    private fun configured(): Boolean = apiKey.isNotBlank()

    // --- 登录 / 注册 ---
    /** 登录或注册;成功后保存 key 并进入主界面。 */
    fun auth(uname: String, pwd: String, register: Boolean) {
        val u = uname.trim()
        if (u.isEmpty() || pwd.isEmpty()) {
            authError = Lang.t("Enter a username and password", "请输入用户名和密码")
            return
        }
        viewModelScope.launch {
            authBusy = true
            authError = null
            try {
                // 手机时区随登录上报:账号时区跟随设备(出国换时区也自动更新),
                // 而不是服务器默认值。
                // EN: the device timezone is sent at login so the account
                // follows the phone (auto-updates when travelling).
                val deviceTz = java.util.TimeZone.getDefault().id
                // 把本设备之前的 key 交给服务端(若有),登录成功后撤销它,避免
                // 重装/重复登录在设备列表留下孤儿 key。
                // EN: hand the previous key to the server (if any) so it gets
                // revoked after login — no orphaned keys from reinstalls.
                val oldKey = apiKey
                val res = if (register) {
                    api.register(baseUrl, u, pwd, deviceName, deviceTz, oldKey)
                } else {
                    api.login(baseUrl, u, pwd, deviceName, deviceTz, oldKey)
                }
                apiKey = res.token
                username = u
                timezone = res.timezone.ifBlank { timezone }
                Prefs.put(ctx, Prefs.KEY_API_KEY, apiKey)
                Prefs.put(ctx, Prefs.KEY_USERNAME, username)
                Prefs.put(ctx, Prefs.KEY_TZ, timezone)
                Prefs.put(ctx, Prefs.KEY_DEVICE_NAME, deviceName)
                Prefs.put(ctx, Prefs.KEY_USER_ID, res.user.id.toString())
                loggedIn = true
                resetTo(Screen.Chat)
                // 登录即完成全套配置:拉起保活服务 + 注册 FCM token。
                // EN: login completes the whole setup — start keep-alive and
                // register this device for FCM push.
                org.shuttlelab.secretary.push.Upkeep.ensure(ctx)
                org.shuttlelab.secretary.push.PushRegistrar.registerOnStart(ctx)
                refreshAll()
            } catch (e: Exception) {
                authError = friendly(e)
            } finally {
                authBusy = false
            }
        }
    }

    /**
     * 抹掉设备上所有属于当前账号的状态。退出登录与删除账号都走这里。
     *
     * 提成一个函数是因为这两处原本是两段几乎一样、各自维护的代码,而它们已经开始分叉。
     * 这类分叉的后果不是"界面有点不对":每加一份账号数据(离线快照、日志……),忘掉其中一处
     * 就意味着换人登录之后,上一个人的内容还留在设备上给下一个人看。这是一个隐私缺陷,而不是
     * 一个显示 bug,而且它**不会**以任何可见的方式报错。所以清空只有一个地方。
     *
     * EN: wipe every piece of the current account's state from the device. Both logout and account
     * deletion go through here. It is one function because these were two near-identical hand-
     * maintained blocks that had already begun to diverge — and the consequence of that divergence is
     * not a cosmetic one: each new piece of account data (offline snapshots, the journal, …) that
     * misses one of the two copies means the previous person's content stays on the device for
     * whoever logs in next. That is a privacy defect rather than a display bug, and it reports itself
     * nowhere. So there is exactly one place that clears.
     *
     * @param keepSetupDone 退出登录保留引导完成标记(重新登录不该再走一遍引导);
     *   删除账号不保留 —— 下一个注册的人是新用户。
     */
    private fun wipeAccountState(keepSetupDone: Boolean) {
        // 先撤闹钟:否则退出后手机仍会按上一个账号的排程响。
        // EN: alarms first — otherwise the phone keeps ringing on the previous account's schedule.
        org.shuttlelab.secretary.push.ReminderAlarms.sync(ctx, emptyList())
        apiKey = ""
        loggedIn = false
        username = ""
        messages = emptyList()
        tasks = emptyList()
        doneTasks = emptyList()
        journal = emptyList()
        hasMoreDone = false
        hasMoreJournal = false
        doneQuery = ""
        doneFilter = DoneFilter.All
        TaskCache.clear(ctx)
        ChatCache.clear(ctx)
        tasksOffline = false
        messagesOffline = false
        Prefs.remove(ctx, Prefs.KEY_API_KEY)
        Prefs.remove(ctx, Prefs.KEY_USERNAME)
        Prefs.remove(ctx, Prefs.KEY_USER_ID)
        if (!keepSetupDone) Prefs.remove(ctx, Prefs.KEY_SETUP_DONE)
    }

    /** 退出登录:撤销本设备 key 并清本地凭据,回到登录页。 */
    fun logout() {
        viewModelScope.launch {
            try {
                if (configured()) api.logout(baseUrl, apiKey)
            } catch (_: Exception) {
                // 撤销失败(断网等)也继续本地退出 —— key 在后台可手动撤。
            }
            wipeAccountState(keepSetupDone = true)
            resetTo(Screen.Chat)
        }
    }

    /** 首启引导页:登录后若尚未走过引导就显示一次。 */
    fun needsSetup(): Boolean = loggedIn && Prefs.get(ctx, Prefs.KEY_SETUP_DONE) != "1"

    /**
     * 引导完成/跳过。走 [back] 而不是写死回聊天页:引导既可能在登录后自动弹出,也可能
     * 从设置里手动打开 —— 后者写死回聊天会把用户从设置里甩出去。
     * EN: setup finished or skipped. Goes [back] rather than hard-coding Chat: the
     * walkthrough opens both automatically after login and by hand from Settings, and
     * hard-coding Chat would throw the second case out of Settings.
     */
    fun finishSetup() {
        if (!back()) resetTo(Screen.Chat)
    }

    // --- 密码 ---
    // 改密码与重置的对话框状态。
    var changePasswordPending by mutableStateOf(false)
    var passwordBusy by mutableStateOf(false)

    /**
     * 修改密码。旧密码由界面收集并原样交给服务端校验 —— 客户端不做任何本地比对,它手里没有哈希,
     * 也不该有。
     * EN: change the password. The old one is collected by the UI and handed to the server to verify;
     * the client compares nothing locally, since it does not hold the hash and should not.
     */
    fun changePassword(oldPassword: String, newPassword: String, onDone: () -> Unit) {
        if (!configured()) return
        viewModelScope.launch {
            passwordBusy = true
            try {
                api.changePassword(baseUrl, apiKey, oldPassword, newPassword)
                changePasswordPending = false
                snack = Snack(Lang.t("Password changed", "密码已修改"))
                onDone()
            } catch (e: Exception) {
                // 服务端会区分"旧密码不对"(403)和"新密码太短"(400),两句都是面向用户的,直接展示。
                // EN: the server distinguishes a wrong old password (403) from a too-short new one
                // (400); both messages are user-facing, so they are shown as they come.
                snack = Snack(friendly(e))
            } finally {
                passwordBusy = false
            }
        }
    }

    /**
     * 申请重置码。**登录页也能用**,所以不经过 configured()。
     *
     * 服务端对"账号不存在""没有关联聊天渠道""已发送"回同一句话,以免这个端点变成账号枚举的验证器。
     * 客户端因此原样展示那句话,不加任何自己的推断 —— 在这里"帮用户判断"就等于把服务端刻意藏起来的
     * 信息又漏出去。
     *
     * EN: request a reset code. Usable from the login screen, so it does not go through configured().
     * The server answers identically for "no such account", "no linked chat channel" and "sent", so
     * that this endpoint is not an account-enumeration oracle — which is why the client shows that
     * message verbatim and adds no inference of its own. "Helping the user work it out" here would
     * leak exactly what the server took care to hide.
     */
    fun requestPasswordReset(username: String) {
        viewModelScope.launch {
            passwordBusy = true
            try {
                val res = api.requestPasswordReset(baseUrl, username.trim())
                snack = Snack(res.message.ifBlank {
                    Lang.t("If that account exists, a code was sent.", "如果该账号存在,验证码已发送。")
                })
            } catch (e: Exception) {
                snack = Snack(friendly(e))
            } finally {
                passwordBusy = false
            }
        }
    }

    /** 用重置码设置新密码;成功后回到登录页让用户用新密码登录。 */
    fun confirmPasswordReset(username: String, code: String, newPassword: String, onDone: () -> Unit) {
        viewModelScope.launch {
            passwordBusy = true
            try {
                api.confirmPasswordReset(baseUrl, username.trim(), code.trim(), newPassword)
                snack = Snack(Lang.t("Password reset — log in with the new one", "密码已重置,请用新密码登录"))
                onDone()
            } catch (e: Exception) {
                snack = Snack(friendly(e))
            } finally {
                passwordBusy = false
            }
        }
    }

    /** 从设置里重新打开引导页。 */
    fun openSetup() {
        navigate(Screen.Setup)
    }

    // --- 通知渠道(账号关联) ---
    // 能到达本账号的渠道列表,以及当前展示中的关联码。
    var identities by mutableStateOf<List<org.shuttlelab.secretary.data.IdentityDto>>(emptyList())
    var linkCode by mutableStateOf<String?>(null)
    var linkCodeTtl by mutableStateOf(10)
    var linkUrl by mutableStateOf("")

    /**
     * 能接收关联码的平台(服务端给出)。界面据此说出真实可用的渠道名。
     * EN: the platforms that can receive a link code, as reported by the server, so the UI names the
     * channels that really work.
     */
    var linkPlatforms by mutableStateOf<List<String>>(emptyList())

    /** "Telegram""Telegram or Discord" —— 按服务端实际配置了什么来措辞。 */
    val linkTargets: String
        get() = linkPlatforms
            .filter { it != "android" }
            .map { it.replaceFirstChar { c -> c.uppercase() } }
            .let { names ->
                when (names.size) {
                    0 -> "Telegram"
                    1 -> names[0]
                    else -> names.dropLast(1).joinToString(", ") +
                        Lang.t(" or ", " 或 ") + names.last()
                }
            }

    // 拉取渠道列表失败的原因。必须与"确实没有渠道"区分开 —— 两者都渲染成一个空列表时,
    // 用户看到的是"我没关联过 Telegram",于是重新走一遍关联流程,而真实情况是这次请求挂了。
    // EN: why loading the channel list failed. It has to be distinguishable from
    // "there are genuinely no channels": rendered as the same empty list, the user reads
    // it as "my Telegram isn't linked" and redoes the whole linking flow, when in fact
    // the request just failed.
    var identitiesError by mutableStateOf<String?>(null)
    var loadingIdentities by mutableStateOf(false)

    fun refreshIdentities() {
        if (!configured()) return
        viewModelScope.launch {
            loadingIdentities = true
            try {
                identities = api.listIdentities(baseUrl, apiKey).identities
                identitiesError = null
            } catch (e: Exception) {
                identitiesError = friendly(e)
            } finally {
                loadingIdentities = false
            }
        }
    }

    /** 打开账号页(顶栏点用户名、或设置里的账号入口)。 */
    fun openAccount() {
        navigate(Screen.Account)
        refreshIdentities()
    }

    /**
     * 取一个关联码。App 不能自己挂上一个聊天身份 —— 它无法证明自己控制着某个 Telegram
     * 账号。所以由用户拿这个码去那边发 /link,**同时掌握两边**本身就是证明。
     * EN: fetch a linking code. The app cannot attach a chat identity by itself — it
     * has no way to prove it controls a Telegram account — so the user carries the
     * code over and sends /link there; holding both sides IS the proof.
     */
    fun requestLinkCode() {
        if (!configured()) return
        viewModelScope.launch {
            actionBusy = true
            try {
                val res = api.createLinkCode(baseUrl, apiKey)
                linkCode = res.code
                linkCodeTtl = res.ttlMinutes
                linkUrl = res.linkUrl
                linkPlatforms = res.platforms
            } catch (e: Exception) {
                snack = Snack(friendly(e))
            } finally {
                actionBusy = false
            }
        }
    }

    fun unlinkIdentity(id: Long) {
        if (!configured()) return
        viewModelScope.launch {
            actionBusy = true
            try {
                api.deleteIdentity(baseUrl, apiKey, id)
                refreshIdentities()
                snack = Snack(Lang.t("Channel unlinked", "已解除关联"))
            } catch (e: Exception) {
                // 服务端拒绝解除最后一个渠道时会给出面向用户的说明,直接展示。
                snack = Snack(friendly(e))
            } finally {
                actionBusy = false
            }
        }
    }

    // 删除账号的确认框状态。
    var deleteAccountPending by mutableStateOf(false)

    /**
     * 删除账号及全部数据。**不做乐观更新** —— 与完成/删除任务不同,这个操作不可撤销,
     * 必须等服务端确认成功后才清本地状态。乐观地先清本地、失败再回滚,会让用户
     * 在"以为删掉了"和"其实还在"之间无从判断。
     * EN: delete the account and all its data. Deliberately NOT optimistic, unlike
     * completing or deleting a task: this is irreversible, so local state is only
     * cleared after the server confirms. Clearing first and rolling back on failure
     * would leave the user unable to tell "deleted" from "still there".
     */
    fun deleteAccount(confirmUsername: String) {
        if (!configured()) return
        viewModelScope.launch {
            actionBusy = true
            try {
                api.deleteAccount(baseUrl, apiKey, confirmUsername.trim())
                // 服务端已确认删除:清空本地凭据、撤掉闹钟、回到登录前状态。
                wipeAccountState(keepSetupDone = false)
                deleteAccountPending = false
                resetTo(Screen.Chat)
                snack = Snack(Lang.t("Account deleted", "账号已删除"))
            } catch (e: Exception) {
                snack = Snack(friendly(e))
            } finally {
                actionBusy = false
            }
        }
    }

    /**
     * 设备时区与账号时区不一致时,设备这一侧的时区名;一致或未知时为 null。
     *
     * 为什么要提示而不是自动改:账号时区决定**提醒在什么时刻响**,改它会平移这个账号下所有
     * 循环提醒的触发时刻 —— 包括在其它设备和 Telegram 上看到的。出差三天就自动把"每天 8 点
     * 起立"改成另一个时区的 8 点,回国后又改回去,是在用户没要求的情况下反复改动他的日程。
     * 所以只提示 + 给一键切换,由用户决定这次移动是不是"我搬过去了"。
     *
     * 时区在登录时上报过一次,之后从不复查,所以这个不一致以前**完全无声** —— 界面按账号时区
     * 渲染,而用户按本地时钟生活,两者相差几小时时看起来只是"提醒时间莫名不对"。
     *
     * EN: the device's zone when it differs from the account's, else null. Prompting rather than
     * auto-switching because the account zone decides WHEN reminders fire, so changing it shifts
     * every recurring reminder on the account — including as seen on other devices and in
     * Telegram. Silently turning "stand up at 8am daily" into another zone's 8am for a three-day
     * trip, then back again, is repeatedly rewriting someone's schedule unasked. So it offers a
     * one-tap switch and lets the user say whether this move means "I live here now".
     *
     * The zone is reported once at login and never rechecked, so this mismatch used to be
     * entirely silent: the UI renders in the account zone while the user lives by the local
     * clock, and a few hours' difference just looks like reminder times being inexplicably off.
     */
    val deviceTimezone: String?
        get() {
            val device = java.util.TimeZone.getDefault().id
            return if (device.isNotBlank() && device != timezone) device else null
        }

    /** 把账号时区切到设备当前时区。 */
    fun adoptDeviceTimezone() {
        val device = deviceTimezone ?: return
        if (!configured()) return
        viewModelScope.launch {
            actionBusy = true
            try {
                api.setTimezone(baseUrl, apiKey, device)
                timezone = device
                Prefs.put(ctx, Prefs.KEY_TZ, device)
                refreshTasks() // 提醒时刻随之变化,本地闹钟要重挂
                snack = Snack(Lang.t("Timezone set to $device", "时区已设为 $device"))
            } catch (e: Exception) {
                snack = Snack(friendly(e))
            } finally {
                actionBusy = false
            }
        }
    }

    suspend fun refreshMe() {
        if (!configured()) return
        try {
            val me = api.me(baseUrl, apiKey)
            accountDisabled = me.user.isDisabled
            if (me.timezone.isNotBlank() && me.timezone != timezone) {
                timezone = me.timezone
                Prefs.put(ctx, Prefs.KEY_TZ, timezone)
            }
        } catch (_: Exception) {
        }
    }

    /**
     * 启动时的刷新。
     *
     * `refreshMe()` 以前只在登录成功后跑过一次,于是两件事一直不生效:账号时区**永远**停在
     * 登录那一刻(在 Telegram 用 /tz 改过、或者账号时区被改过,App 依旧按旧时区渲染所有
     * 时间,直到重新登录),而"账号已被停用"的横幅根本到不了 —— 已登录的用户打开 App 时
     * 没有任何地方会去问服务端这件事。
     *
     * EN: the launch refresh. refreshMe() previously ran only once, after a successful login,
     * which left two things permanently broken: the account timezone froze at the moment of
     * login (change it with /tz in Telegram and the app still renders every time in the old
     * zone until you log in again), and the "account disabled" banner was unreachable, since
     * nothing asked the server about it when an already-logged-in user opened the app.
     */
    fun onAppStart() {
        if (!configured()) return
        viewModelScope.launch { refreshMe() }
        refreshTasks()
    }

    /**
     * 回到前台时的刷新。
     *
     * 这是"我刚在 Telegram 里跟它聊完,打开 App 却看不到"的正解。以前只有切到聊天页时的
     * 那一次 `LaunchedEffect(Unit)` 会拉取,所以**停在聊天页不动就永远不会更新** —— 而这
     * 恰好是从 Telegram 切回来时最常见的状态。
     *
     * 为什么不是下拉刷新:聊天列表是 reverseLayout,屏幕顶端是**最旧**的一端。在那里下拉去
     * 取**最新**消息方向是反的,而且那条边已经绑了"加载更早历史"的分页 —— 两个手势会打架。
     * 主流聊天 App 都没有下拉刷新,原因就是最新内容在底部。所以刷新做成"回到前台自动"加上
     * 菜单里一个明确的入口,而不是硬塞一个方向相反的手势。
     *
     * EN: the foreground refresh. This is the real answer to "I just talked to it in Telegram
     * and the app doesn't show it". Only the one-shot LaunchedEffect on opening the chat tab
     * used to fetch, so sitting on the chat screen never updated — which is exactly the state
     * you are in when switching back from Telegram.
     *
     * Why not pull-to-refresh: the chat list is reverseLayout, so the top of the screen is the
     * OLDEST end. Pulling there to fetch the NEWEST messages is backwards, and that edge is
     * already bound to load-older pagination — the two gestures would fight. No mainstream
     * chat app has pull-to-refresh, precisely because the newest content sits at the bottom.
     * So refresh is automatic on returning to the foreground plus an explicit menu entry,
     * rather than a gesture forced in against its own direction.
     */
    fun onAppResume() {
        if (!configured()) return
        viewModelScope.launch { refreshMe() }
        refreshMessages()
        refreshTasks()
        // 已完成页只在**用户正停在它上面**时刷新。
        //
        // 必须刷:DoneScreen 的 `LaunchedEffect(Unit)` 只在进入组合时跑一次,所以用户停在已完成页、
        // 去 Telegram 勾掉一条任务或记一笔日志、再切回来 —— 这一页会一直是旧的,直到他切个标签页
        // 再切回来。这正是 onAppResume 当初被加出来要解决的那种失效,而已完成页被漏掉了。
        //
        // 又必须带条件:refreshDone 是**两个**请求(已完成任务 + 日志各一页)。每次回到前台都发,
        // 而用户九成时间并不在看这一页,那是拿真实流量换一个看不见的更新。不在这一页时不用刷,
        // 因为下次导航过去时 LaunchedEffect 自然会跑。
        //
        // EN: refresh the Done screen only while the user is actually ON it. It must refresh at all,
        // because DoneScreen's `LaunchedEffect(Unit)` runs once on entering composition — so sitting on
        // Done, ticking a task off in Telegram or logging an entry there, then switching back leaves
        // this page stale until the user changes tabs and comes back. That is precisely the staleness
        // onAppResume was added for, and Done was left out of it. And it must be conditional, because
        // refreshDone is TWO requests (a page of completed tasks and a page of journal entries): firing
        // them on every foreground, while the user is not looking at this page most of the time, spends
        // real bandwidth on an invisible update. Off the page there is no need — navigating there later
        // runs the LaunchedEffect anyway.
        if (screen == Screen.Done) refreshDone()
    }

    fun refreshAll() {
        if (!configured()) return
        viewModelScope.launch {
            refreshMe()
            refreshTasks()
            refreshMessages()
            refreshDone()
        }
    }

    // --- 待办 ---
    fun refreshTasks() {
        if (!configured()) return
        viewModelScope.launch {
            loadingTasks = true
            try {
                tasks = api.listTasks(baseUrl, apiKey, status = "open").tasks
                TaskCache.markSynced(ctx) // 只有真的同步成功才动这个时间戳
                tasksOffline = false
                // 每次拿到最新任务就重建本地闹钟。本地闹钟是提醒的主通道 ——
                // 离线、无 GMS、FCM 故障时它是唯一能准点响的路径,推送只是补充。
                // EN: rebuild the local alarms from every fresh task list. Local
                // alarms are the primary reminder path — the only one that fires
                // on time offline, without GMS, or during an FCM outage.
                org.shuttlelab.secretary.push.ReminderAlarms.sync(ctx, tasks)
                markSynced()
            } catch (e: Exception) {
                // 拉取失败:退回本地快照并进入离线只读态。快照为空时(从未同步过)不谈"离线
                // 数据",那只是一个还没有内容的账号。
                // EN: the fetch failed — fall back to the snapshot and go read-only. With an
                // empty snapshot (never synced) there is no "offline data" to speak of, just
                // an account with nothing in it yet.
                val cached = TaskCache.load(ctx)
                if (cached.isNotEmpty()) {
                    tasks = cached
                    tasksOffline = true
                } else {
                    snack = Snack(friendly(e))
                }
                markSyncFailed()
            } finally {
                loadingTasks = false
            }
        }
    }

    /**
     * 让服务端立刻发一条测试推送,端到端验证"服务端 → FCM → 这台手机"。
     * 提醒没到达的原因有好几种、现象却一样,能单独把推送这一环拎出来触发才分得清。
     * EN: have the server send a test push right now to verify server → FCM →
     * this handset end to end. Several causes look identical from the outside;
     * triggering just the push separates the delivery path from the rest.
     */
    fun sendTestPush() {
        if (!configured()) return
        viewModelScope.launch {
            actionBusy = true
            try {
                api.testPush(baseUrl, apiKey)
                snack = Snack(Lang.t("Push sent — watch the shade", "推送已发出 —— 看通知栏"))
            } catch (e: Exception) {
                snack = Snack(friendly(e))
            } finally {
                actionBusy = false
            }
        }
    }

    /** 通知深链:按 id 拉取任务并打开编辑页。 */
    /**
     * 点击提醒通知后落到哪里。
     *
     * 落在**待办列表**,而不是那条任务的编辑页。提醒刚响,用户点进来想做的是"看看这事、处理掉它",
     * 不是"改它的时间" —— 而编辑页是一个要退出来才能看到别的东西的整屏页面,还把最常见的意图
     * (勾掉它)藏在了后面。
     *
     * 顺带去掉了一次网络往返。原来要先 `api.getTask` 拿到任务才能打开编辑页,于是:点通知之后界面
     * 什么都不动、等请求回来才跳;而**离线时**这个请求会失败,把用户甩回待办列表并弹一条错误 ——
     * 一次点击换来一条报错,而他要的东西(那条任务)其实就在本地快照里。现在直接跳,不问服务端。
     *
     * 任务本身不需要额外定位:待办列表按提醒时间排序,刚响过的那条就在最前面。
     *
     * EN: where tapping a reminder notification lands — the TODO LIST, not that task's editor. The
     * reminder just fired, so the intent is "look at this / deal with it", not "change its schedule",
     * and the editor is a full-screen page you must back out of that also buries the commonest action
     * (ticking it off) behind itself.
     *
     * It also drops a network round trip. Opening the editor first needed api.getTask, so tapping the
     * notification did nothing visible until the request returned — and OFFLINE that request fails,
     * bouncing the user back to the todo list with an error: one tap, one error message, for something
     * that was in the local snapshot all along. It now navigates straight there without asking the
     * server. The task needs no extra locating: the list is ordered by reminder time, so the one that
     * just fired sits at the top.
     */
    fun openTaskById(@Suppress("UNUSED_PARAMETER") id: Long) {
        resetTo(Screen.Todo)
    }

    // 完成任务的入口是聊天(如「完成上厕所」);列表不再放勾选框。

    // 完成任务(待办页「已完成」按钮)→ 移入已完成列表。
    /**
     * 完成任务。**先本地移除再发请求** —— 之前是等 `complete` + `refreshTasks` +
     * `refreshDone` 三次串行网络往返全部结束,那一项才从列表消失,期间 `actionBusy`
     * 还把列表里所有按钮置灰,点下去像卡住一样。网络本来就在 IO 线程,卡顿感不是掉帧,
     * 而是界面在等服务端。
     *
     * 失败就把它放回去并提示 —— 乐观更新的前提是可回滚,不能让本地和服务端悄悄不一致。
     *
     * EN: complete a task, removing it from the list BEFORE the request. It used to
     * wait out three sequential round trips (complete + refreshTasks + refreshDone)
     * before the row disappeared, with actionBusy greying out every button in the
     * list meanwhile — which felt like a freeze. The work was always off the UI
     * thread; the lag was the UI waiting on the server. On failure the row goes
     * back and the user is told: an optimistic update is only sound if it can roll
     * back, never if it can silently diverge from the server.
     */
    fun completeTask(task: TaskDto) {
        if (!configured()) return
        val before = tasks
        tasks = tasks.filterNot { it.id == task.id }
        // 本地闹钟也立刻撤掉:任务已完成,不该再响。
        org.shuttlelab.secretary.push.ReminderAlarms.forget(ctx, task.id)
        viewModelScope.launch {
            try {
                val res = api.completeTask(baseUrl, apiKey, task.id)
                if (res.recurring) {
                    // 循环任务完成的是**本次**,任务本身没有离开待办 —— 所以把乐观移除的那一行放回去,
                    // 并带上服务端算出的下一次时间。不放回去,一条明天还要提醒的任务会从列表里消失,
                    // 而用户完全有理由以为自己刚刚把这个习惯取消了。
                    //
                    // 这里也**不提供撤销**:没有任何东西被撤掉。任务还在,只是换了下次时间,而这一次
                    // 已经记进日志了 —— 撤销要同时回滚排程和删掉那条日志,而用户看到的是"它还在列表里",
                    // 一个撤销按钮只会让人以为刚才发生了别的事。
                    //
                    // EN: completing a recurring task completes THIS OCCURRENCE; the task itself never
                    // left the todo list — so the optimistically-removed row goes back, carrying the
                    // next time the server computed. Without that, a task due again tomorrow vanishes
                    // from the list and the user has every reason to think they just cancelled the habit.
                    // No Undo is offered either, because nothing was undone: the task is still there
                    // with a new time and the occurrence is already in the journal. An undo would have
                    // to roll back both, and what the user SEES is a row still on the list — an Undo
                    // button there only suggests something else happened.
                    val advanced = task.copy(remindNextAt = res.remindNextAt, reminded = false)
                    tasks = (tasks + advanced).sortedBy { it.remindNextAt.ifBlank { "9" } }
                    org.shuttlelab.secretary.push.ReminderAlarms.sync(ctx, tasks)
                    snack = Snack(
                        "✓ " + Lang.t(
                            "Done for now — next ${Times.format(res.remindNextAt, timezone)}",
                            "本次已完成 —— 下次 ${Times.format(res.remindNextAt, timezone)}",
                        ),
                    )
                    // 日志里多了这一次的记录,已完成页要跟着更新。
                    // EN: the occurrence was recorded in the journal, so the Done screen must catch up.
                    refreshDone()
                    return@launch
                }
                // 撤销只在服务端确认之后提供。放在请求前会让用户撤销一个也许根本没成功的
                // 操作,两个请求还会互相赛跑。
                // EN: Undo is offered only after the server confirms. Before that, the user
                // would be undoing something that may never have happened, and the two
                // requests would race each other.
                snack = Snack(
                    text = "✓ " + Lang.t("Moved to Done", "已移入已完成"),
                    actionLabel = Lang.t("Undo", "撤销"),
                    action = { reopenTask(task) },
                )
                refreshDone()
            } catch (e: Exception) {
                tasks = before
                org.shuttlelab.secretary.push.ReminderAlarms.sync(ctx, before)
                snack = Snack(friendly(e))
            }
        }
    }

    /**
     * 撤销「完成」。提醒时间由本地这份任务副本交回服务端 —— 服务端在完成时清掉了它,
     * 行本身已经不知道原本何时到期,而乐观移除的这一份恰好还留着。
     * EN: undo a completion. The reminder time is handed back from this local copy of the
     * task: the server cleared it on completion so the row no longer knows when it was
     * due, and the copy removed optimistically is exactly what still does.
     */
    private fun reopenTask(task: TaskDto) {
        if (!configured()) return
        viewModelScope.launch {
            actionBusy = true
            try {
                api.reopenTask(baseUrl, apiKey, task.id, task.remindNextAt)
                refreshTasks() // 重建本地闹钟:恢复的提醒必须重新挂上
                refreshDone()
            } catch (e: Exception) {
                snack = Snack(friendly(e))
            } finally {
                actionBusy = false
            }
        }
    }

    /**
     * 删除任务。与 [completeTask] 同理:先本地移除,失败回滚。
     *
     * **安全网在前面,不在后面。** 这里刻意**没有**撤销 —— 待办页的左滑和编辑页的删除按钮都会先弹一个
     * 点名任务的确认框,而确认过之后"删了就是删了"才是诚实的行为。原来的做法是反的:删除毫无阻拦,靠事后
     * 一条带「撤销」的提示条兜底 —— 而那条提示条实际上**没人看见**,因为它要等服务端往返返回**之后**才
     * 出现(在那之前那一行已经凭空消失、毫无反馈),而且它的位置只避开了系统导航栏、没避开 App 自己的
     * 底部标签栏,于是被画在标签栏上面。一个看不见的撤销不是安全网。
     * 顺带一提:那个撤销本来也不是真的还原,它是按原内容**重建**一条任务、拿到的是新 id。
     *
     * EN: delete a task. Like [completeTask], the row goes locally first and rolls back on failure.
     * THE SAFETY NET SITS IN FRONT, NOT BEHIND. There is deliberately no Undo: both the todo list's
     * left-swipe and the editor's delete button now raise a confirmation naming the task, and once you
     * have said yes, "deleted is deleted" is the honest behaviour. It used to be the other way round —
     * nothing stopped the delete and an after-the-fact snackbar carrying "Undo" was the net — except
     * nobody ever saw that snackbar: it was emitted only AFTER the server round trip returned (before
     * which the row had simply vanished with no feedback), and it cleared only the system navigation
     * bar, not the app's own bottom tab bar, so it was drawn on top of the tabs. An invisible undo is
     * not a safety net. Worth noting it was never a true undo either: it RECREATED the task from its
     * content, yielding a new id.
     */
    fun deleteTask(task: TaskDto, fromDone: Boolean) {
        if (!configured()) return
        val beforeTasks = tasks
        val beforeDone = doneTasks
        if (fromDone) {
            doneTasks = doneTasks.filterNot { it.id == task.id }
        } else {
            tasks = tasks.filterNot { it.id == task.id }
            org.shuttlelab.secretary.push.ReminderAlarms.forget(ctx, task.id)
            // 从编辑页删除:立刻关闭编辑器回待办列表,不等网络。
            // EN: deleted from the editor — close it and return to Todo at once,
            // without waiting for the network.
            if (editingTask?.id == task.id) {
                editingTask = null
                resetTo(Screen.Todo)
            }
        }
        viewModelScope.launch {
            try {
                api.deleteTask(baseUrl, apiKey, task.id)
                // 成功提示保留,只是不再带动作按钮。确认框settle的是**意图**,这条提示报的是**结果** ——
                // 两者不是同一件事:行是乐观移除的,在 api.deleteTask 返回之前就已经不见了。去掉这条提示,
                // "删成功了"和"还在飞、几秒后会静默回滚"在界面上就长得一模一样。
                // EN: the success message stays, just without an action button. The dialog settles INTENT;
                // this reports OUTCOME, and they are not the same fact — the row is removed optimistically,
                // before api.deleteTask returns. Drop it and a successful delete looks identical to one
                // still in flight that will silently roll the row back seconds later.
                snack = Snack(Lang.t("Deleted", "已删除"))
            } catch (e: Exception) {
                if (fromDone) {
                    doneTasks = beforeDone
                } else {
                    tasks = beforeTasks
                    org.shuttlelab.secretary.push.ReminderAlarms.sync(ctx, beforeTasks)
                }
                snack = Snack(friendly(e))
            }
        }
    }



    /** 新建任务:清空编辑目标后进入编辑页。 */
    fun newTask() {
        editingTask = null
        navigate(Screen.TaskEdit)
    }

    // --- 已完成 ---
    /**
     * 已完成列表的分页大小。归档只会越长,不能一次全拉。
     * EN: page size for the Done list. An archive only grows; it cannot be fetched whole.
     */
    private val donePageSize = 50

    var hasMoreDone by mutableStateOf(false)
    var loadingOlderDone by mutableStateOf(false)

    /** 已完成列表的搜索词(纯本地过滤已加载的部分)。 */
    var doneQuery by mutableStateOf("")

    /**
     * 拉取「我做过什么」这一页的两个来源。
     *
     * 两个请求**并发**发出并一起等,而不是串起来:它们互不依赖,串行只是把两次网络延迟相加,
     * 而这一页在两份数据都到之前无论如何都排不出正确的时间线。
     *
     * 日志失败**不算这一页失败**:已完成任务是主要内容,而日志在这个产品里是可选的用法。
     * 只有日志那一半挂了就整页报错、连已完成列表都不显示,是让次要来源决定主要功能的可用性。
     *
     * EN: fetch both sources for the "what I did" screen. The two requests go out CONCURRENTLY and are
     * awaited together rather than chained: they do not depend on each other, so serialising them only
     * adds one network latency to the other, and the screen cannot order its timeline correctly until
     * both have arrived anyway. A journal failure does NOT fail the page — completed tasks are the main
     * content and journalling is an optional way to use this product, so letting the secondary source
     * decide whether the primary one renders would be the wrong dependency.
     */
    fun refreshDone() {
        if (!configured()) return
        viewModelScope.launch {
            loadingDone = true
            try {
                val tasksJob = async { api.listTasks(baseUrl, apiKey, status = "done", limit = donePageSize) }
                val journalJob = async {
                    runCatching { api.listJournal(baseUrl, apiKey, limit = donePageSize) }
                }
                val page = tasksJob.await()
                doneTasks = page.tasks
                hasMoreDone = page.tasks.size >= donePageSize
                journalJob.await().onSuccess { jp ->
                    journal = jp.entries
                    hasMoreJournal = jp.entries.size >= donePageSize
                }
                markSynced()
            } catch (e: Exception) {
                snack = Snack(friendly(e))
                markSyncFailed()
            } finally {
                loadingDone = false
            }
        }
    }

    /**
     * 再加载一页更早的已完成任务。
     *
     * 以前这个列表写死取 50 条、也没有"还有更多"的任何提示 —— 第 51 条之后的历史在 App 里
     * 根本不存在,而且**看起来和"就这么多"完全一样**。
     * EN: load another page of older completed tasks. This list used to fetch a hard-coded 50
     * with no indication that more existed — anything past the 51st was simply absent from the
     * app, and looked exactly like "that's all there is".
     */
    fun loadOlderDone() {
        if (!configured() || loadingOlderDone || !hasMoreArchive) return
        viewModelScope.launch {
            loadingOlderDone = true
            try {
                // 两个来源**齐步**各推进一页,而不是先把一个拉完再拉另一个。
                //
                // 时间线是按时刻合并的,所以它只在"两边都已经加载到某个时刻之前"的那一段是完整的。
                // 如果先把已完成任务翻到一年前、日志还停在最近三天,中间那一大段就会缺掉所有日志 ——
                // 而界面上完全看不出缺了东西,它看起来就像那段时间没记过日志。齐步推进让两边的水位
                // 始终挨在一起,某一边先到底了(hasMore=false),另一边继续,那时合并结果又是完整的。
                //
                // EN: advance both sources by one page in LOCKSTEP rather than exhausting one first.
                // The timeline is merged by timestamp, so it is only complete down to the point BOTH
                // sources have reached. Paging tasks back a year while the journal stops at the last
                // three days would silently drop every journal entry in between — and nothing on screen
                // would show that anything is missing; it would simply look like a period with no
                // entries. Lockstep keeps the two watermarks together, and once one side runs out
                // (hasMore=false) the other continues with the merge complete again.
                val tasksJob = if (hasMoreDone) async {
                    api.listTasks(
                        baseUrl, apiKey, status = "done",
                        limit = donePageSize, offset = doneTasks.size,
                    )
                } else null
                val journalJob = if (hasMoreJournal) async {
                    runCatching { api.listJournal(baseUrl, apiKey, limit = donePageSize, offset = journal.size) }
                } else null

                tasksJob?.await()?.let { page ->
                    if (page.tasks.isNotEmpty()) doneTasks = doneTasks + page.tasks
                    hasMoreDone = page.tasks.size >= donePageSize
                }
                journalJob?.await()?.onSuccess { jp ->
                    if (jp.entries.isNotEmpty()) journal = journal + jp.entries
                    hasMoreJournal = jp.entries.size >= donePageSize
                }
            } catch (e: Exception) {
                snack = Snack(friendly(e))
            } finally {
                loadingOlderDone = false
            }
        }
    }

    /** 归档两个来源里还有没有更早的内容。分页尾部与搜索时的自动续拉都看这个。 */
    val hasMoreArchive: Boolean get() = hasMoreDone || hasMoreJournal

    // 清空已完成的确认框状态。
    var clearDonePending by mutableStateOf(false)

    /**
     * 清空整个已完成归档。
     *
     * **不做乐观更新**,和删除账号同理:这一下抹掉的可能是几百条记录,而且没有撤销 —— 撤销
     * 意味着重建几百条任务、每条都换新 id,那已经不是"撤销"了。所以必须等服务端确认,并把
     * 真实删除条数告诉用户,而不是先清空界面再祈祷。
     *
     * EN: clear the whole Done archive. Deliberately NOT optimistic, for the same reason as
     * deleting an account: this wipes potentially hundreds of rows and there is no undo —
     * undoing would mean recreating hundreds of tasks each under a new id, which is not an undo
     * any more. So it waits for the server and reports the real count, rather than emptying the
     * screen and hoping.
     */
    fun clearDone() {
        if (!configured()) return
        viewModelScope.launch {
            actionBusy = true
            try {
                val res = api.deleteCompletedTasks(baseUrl, apiKey)
                // 只清已完成任务。日志**不动** —— 它的保留期是一年而不是一周,用户在这一页按的
                // 是「清空已完成」,把他一年的记录一起抹掉是这句话没有承诺的事。
                // EN: completed tasks only. The journal is untouched — it is kept for a year rather
                // than a week, and the button says "clear completed"; taking a year of records with it
                // is not something that sentence promised.
                doneTasks = emptyList()
                hasMoreDone = false
                doneQuery = ""
                clearDonePending = false
                snack = Snack(
                    Lang.t("Cleared ${res.deleted} completed tasks", "已清空 ${res.deleted} 条已完成任务"),
                )
                markSynced()
            } catch (e: Exception) {
                snack = Snack(friendly(e))
            } finally {
                actionBusy = false
            }
        }
    }

    // --- 日志 ---
    /**
     * 「我做过什么」这一页的筛选。
     *
     * 三档而不是两个独立页面:用户来这一页问的是一个问题 ——「我做了什么」—— 而完成一条待办和
     * 记一笔日志都是对它的回答。默认合在一起按时间排,想只看某一类再切。
     */
    enum class DoneFilter { All, Tasks, Journal }

    var doneFilter by mutableStateOf(DoneFilter.All)

    /** 时间线上的一项:一条已完成任务,或一条日志。 */
    sealed interface DoneItem {
        /** 排序与分组用的时刻(RFC3339 UTC)。 */
        val at: String

        /** LazyColumn 的 key。两张表的 id 各自从 1 开始,必须带类型前缀才不会撞。 */
        val key: String

        data class Task(val task: TaskDto) : DoneItem {
            override val at get() = task.completedAt
            override val key get() = "t${task.id}"
        }

        data class Entry(val entry: JournalDto) : DoneItem {
            override val at get() = entry.occurredAt
            override val key get() = "j${entry.id}"
        }
    }

    /**
     * 已完成任务与日志合成的一条时间线,新→旧。
     *
     * 排序键刻意取"事情发生的时刻"而不是"记录建立的时刻":日志的 occurredAt 可以回填,所以
     * 今天补记的"上周三做完了 X"必须落在上周三,而不是插在今天的最前面 —— 否则这条时间线就
     * 不是时间线,而是"我什么时候输入的"。
     *
     * EN: completed tasks and journal entries merged into one newest-first timeline. The sort key is
     * deliberately when-it-happened rather than when-it-was-recorded: a journal entry's occurredAt is
     * backdatable, so "finished X last Wednesday" logged today has to land on last Wednesday and not
     * at the top of today — otherwise this is not a timeline, it is a list of when things were typed.
     */
    val doneTimeline: List<DoneItem>
        get() {
            val items = buildList {
                if (doneFilter != DoneFilter.Journal) addAll(doneTasks.map { DoneItem.Task(it) })
                if (doneFilter != DoneFilter.Tasks) addAll(journal.map { DoneItem.Entry(it) })
            }
            val q = doneQuery.trim()
            val filtered = if (q.isEmpty()) items else items.filter {
                when (it) {
                    is DoneItem.Task -> it.task.content.contains(q, ignoreCase = true)
                    is DoneItem.Entry ->
                        it.entry.content.contains(q, ignoreCase = true) ||
                            it.entry.tags.any { tag -> tag.contains(q, ignoreCase = true) }
                }
            }
            return filtered.sortedByDescending { it.at }
        }

    /** 日志里现有的全部标签,给筛选与编辑时的建议用。 */
    val journalTags: List<String>
        get() = journal.flatMap { it.tags }.distinct().sorted()

    var hasMoreJournal by mutableStateOf(false)
        private set

    /**
     * 记一笔日志。
     *
     * App 里保留手动入口,即使聊天也能记 —— 两者的成本不同:说一句话要一次服务端 agent 往返
     * (等待、token 花费,以及模型有可能把话改写错),而"我做了这件事"这种最直接的记录不需要
     * 任何理解。**occurredAt 可以回填**正是这个入口存在的第二个理由:补记昨天的事,靠聊天说
     * 「昨天下午我做了X」要模型解析出准确时刻,而这里直接选。
     *
     * EN: record a journal entry. A manual path is kept even though chat can do it, because the two
     * cost different things: a sentence costs a server-side agent round trip — latency, tokens, and a
     * chance the model rewords it wrong — while "I did this" needs no interpretation at all. The
     * backdatable occurredAt is the second reason this entry point exists: logging yesterday's work
     * through chat asks the model to resolve an exact instant, whereas here it is simply picked.
     */
    fun addJournal(content: String, tags: List<String>, occurredAtUtc: String? = null) {
        if (!configured()) return
        val text = content.trim()
        if (text.isEmpty()) return
        viewModelScope.launch {
            actionBusy = true
            try {
                val created = api.createJournal(
                    baseUrl, apiKey,
                    JournalForm(content = text, tags = tags, occurredAt = occurredAtUtc),
                )
                journal = (journal + created).sortedByDescending { it.occurredAt }
                snack = Snack(Lang.t("Logged", "已记录"))
            } catch (e: Exception) {
                snack = Snack(friendly(e))
            } finally {
                actionBusy = false
            }
        }
    }

    /**
     * 修改一条日志的正文或标签。
     *
     * 已完成任务在这一页不能改,日志可以 —— 这不是不一致,而是来源不同:一条已完成任务的正文
     * 是用户当初自己写下的待办,改它等于篡改历史记录;而一条日志往往是模型**转述**用户说的话,
     * 转述有可能措辞不准,而且没有"原文"留在别处可以对照。所以日志需要一个改字的地方。
     *
     * EN: edit a journal entry's text or tags. Completed tasks are not editable on this screen and
     * journal entries are — not an inconsistency but a difference in provenance: a completed task's
     * text is the todo the user wrote themselves, so editing it would be rewriting the record,
     * whereas a journal entry is usually the model's PARAPHRASE of what the user said, which can be
     * worded wrong and has no original kept anywhere to compare against.
     */
    fun saveJournal(entry: JournalDto, content: String, tags: List<String>) {
        if (!configured()) return
        val text = content.trim()
        if (text.isEmpty()) return
        val before = journal
        journal = journal.map {
            if (it.id == entry.id) it.copy(content = text, tags = tags) else it
        }
        viewModelScope.launch {
            try {
                api.updateJournal(baseUrl, apiKey, entry.id, JournalForm(content = text, tags = tags))
            } catch (e: Exception) {
                journal = before
                snack = Snack(friendly(e))
            }
        }
    }

    /** 删除一条日志。与删除任务同理:先本地移除,失败回滚,并给一个撤销。 */
    fun deleteJournal(entry: JournalDto) {
        if (!configured()) return
        val before = journal
        journal = journal.filterNot { it.id == entry.id }
        viewModelScope.launch {
            try {
                api.deleteJournal(baseUrl, apiKey, entry.id)
                snack = Snack(
                    text = Lang.t("Deleted", "已删除"),
                    actionLabel = Lang.t("Undo", "撤销"),
                    action = { restoreJournal(entry) },
                )
            } catch (e: Exception) {
                journal = before
                snack = Snack(friendly(e))
            }
        }
    }

    /**
     * 撤销删除日志:按原内容、原标签、**原发生时刻**重建。
     *
     * 这是**重建**而不是复活,拿到的是新 id。而它之所以还能作为撤销存在(任务的删除撤销已经去掉了),
     * 是因为日志这边的还原是**完整**的:occurredAt 可以显式写回,所以恢复出来的条目落在时间线上的
     * **原位置**,而不是"现在"。如果这里不回传 occurredAt,撤销一次删除会把一条三个月前的记录搬到
     * 今天 —— 那不是撤销。任务那边没有这样一个可回填的字段,所以它改用"删除前确认"而不是事后撤销。
     *
     * EN: this RECREATES rather than resurrects, so the id is new. It survives as an undo (task deletion's
     * undo was removed) because the restore here is FAITHFUL: occurredAt can be written back explicitly,
     * putting the entry back at its original place on the timeline instead of at "now". Without passing
     * occurredAt, undoing a delete would move a three-month-old record to today, which is not an undo.
     * A task has no equivalent backdatable field, which is why that path asks before deleting instead of
     * offering an undo afterwards.
     */
    private fun restoreJournal(entry: JournalDto) {
        addJournal(entry.content, entry.tags, entry.occurredAt.ifBlank { null })
    }

    // --- 聊天 ---
    // 分页:默认加载最近 CHAT_PAGE_SIZE 条,上滑到顶自动加载更早的。
    // EN: paginated — loads the newest CHAT_PAGE_SIZE messages, scrolling up
    // loads older ones.
    var hasMoreMessages by mutableStateOf(false)
    var loadingOlder by mutableStateOf(false)

    fun refreshMessages() {
        if (!configured()) return
        viewModelScope.launch {
            try {
                val page = api.listMessages(baseUrl, apiKey, limit = CHAT_PAGE_SIZE)
                // 服务端按 id 倒序返回(最新在前),反转成最新的在列表末尾,
                // 界面从下往上是最新消息。
                // EN: server returns newest-first; reverse so the newest sits at
                // the bottom of the list.
                messages = page.messages.reversed()
                hasMoreMessages = page.messages.size >= CHAT_PAGE_SIZE
                ChatCache.markSynced(ctx)
                messagesOffline = false
                markSynced()
            } catch (e: Exception) {
                // 与待办同理:退回快照并进入离线只读。快照为空时不谈"离线数据" —— 那只是一段还没有
                // 开始的对话,而不是一份看不到的对话。
                // EN: as with tasks — fall back to the snapshot and go read-only. With an empty
                // snapshot there is no "offline data" to speak of, just a conversation that has not
                // started rather than one being withheld.
                if (messagesState.isNotEmpty()) {
                    messagesOffline = true
                } else {
                    snack = Snack(friendly(e))
                }
                markSyncFailed()
            }
        }
    }

    /** 加载更早的历史,追加到列表头部。 */
    fun loadOlderMessages() {
        if (!configured() || loadingOlder || !hasMoreMessages) return
        viewModelScope.launch {
            loadingOlder = true
            try {
                val page = api.listMessages(baseUrl, apiKey, limit = CHAT_PAGE_SIZE, offset = messages.size)
                val older = page.messages.reversed()
                if (older.isNotEmpty()) messages = older + messages
                hasMoreMessages = page.messages.size >= CHAT_PAGE_SIZE
            } catch (e: Exception) {
                snack = Snack(friendly(e))
            } finally {
                loadingOlder = false
            }
        }
    }

    fun sendChat(text: String) {
        if (!configured()) return
        val t = text.trim()
        if (t.isEmpty() || chatBusy) return
        viewModelScope.launch {
            chatBusy = true
            // 先乐观上屏用户消息,服务端持久化后再全量刷新,顺序自然正确。
            // 乐观消息必须带唯一负 id:列表用 id 作 key,两个默认 id=0 会触发
            // LazyColumn 重复 key 崩溃。
            // EN: optimistic bubbles need unique negative ids — the list keys
            // by id and two default-0 rows crash LazyColumn.
            messages = messages + MessageDto(id = nextTempId--, role = "user", content = t)
            try {
                val reply = api.chat(baseUrl, apiKey, t).reply
                // 空回复不上屏 —— 否则界面上多一个永远空白的气泡。服务端侧也已经把
                // 无正文的 assistant 行(工具调用轮)从历史里滤掉了,两边保持一致。
                // EN: don't render a blank reply — it would leave a permanently empty
                // bubble. The server likewise filters content-less assistant rows
                // (the tool-call round) out of history; keep both sides consistent.
                if (reply.isNotBlank()) {
                    messages = messages + MessageDto(id = nextTempId--, role = "assistant", content = reply)
                }
                refreshTasks() // 聊天可能顺手建了任务/改状态
            } catch (e: Exception) {
                messages = messages + MessageDto(id = nextTempId--, role = "assistant", content = "⚠ " + friendly(e))
            } finally {
                chatBusy = false
            }
        }
    }

    private var nextTempId = -1L // 乐观消息的临时 id(负数,与真实 id 不冲突)

    /** 清空聊天历史(服务端永久删除)。 */
    fun clearChat() {
        if (!configured()) return
        viewModelScope.launch {
            actionBusy = true
            try {
                api.clearMessages(baseUrl, apiKey)
                messages = emptyList()
                snack = Snack(Lang.t("Chat history cleared", "聊天记录已清空"))
                markSynced()
            } catch (e: Exception) {
                snack = Snack(friendly(e))
                markSyncFailed()
                snack = Snack(friendly(e))
            } finally {
                actionBusy = false
            }
        }
    }

    // 顶栏清空按钮 → 聊天页弹确认框。
    var clearChatPending by mutableStateOf(false)

    // --- 新建 / 编辑任务 ---
    fun saveTask(form: TaskForm, editId: Long?) {
        if (!configured()) return
        viewModelScope.launch {
            actionBusy = true
            try {
                if (editId == null) {
                    api.createTask(baseUrl, apiKey, form)
                } else {
                    api.updateTask(baseUrl, apiKey, editId, form)
                }
                editingTask = null
                resetTo(Screen.Todo)
                refreshTasks()
                snack = Snack(Lang.t("Saved", "已保存"))
            } catch (e: Exception) {
                snack = Snack(friendly(e))
            } finally {
                actionBusy = false
            }
        }
    }

    private fun friendly(e: Exception): String = when (e) {
        // 服务端的错误消息本身已经是双语的(它不知道客户端选了哪种语言),所以原样展示;
        // 而**我们自己**的兜底文案必须走 Lang.t —— 否则一条"网络错误 / network error"会和它上下
        // 那些单语提示并排出现,看起来像半成品。
        // EN: the server's own error text is already bilingual (it cannot know which language the
        // client selected), so it is shown as-is. But OUR fallbacks must go through Lang.t, or a
        // "network error / 网络错误" sits beside single-language messages and reads as unfinished.
        is ApiException -> e.message ?: Lang.t("Server error", "服务器错误")
        else -> Lang.t("Network error", "网络错误")
    }
}
