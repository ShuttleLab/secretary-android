package org.shuttlelab.secretary.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

/**
 * 触感反馈的统一入口。
 *
 * 为什么值得单独一层:震动的**语义**必须一致,否则它比没有更糟。同一种震动既表示"完成了"
 * 又表示"删掉了",用户就学不到任何东西,只感觉手机在乱抖。这里把 App 里会发生的事收成三类,
 * 各自映射到平台语义最贴的那一档:
 *
 *   [tap]       一次普通点击 —— 用 VirtualKey,即输入法按键的那一档。
 *   [select]    在互斥选项间移动 —— 切 tab、选 chip。SegmentTick,比 tap 更轻。
 *   [confirm]   事情成了 —— 完成任务、保存、发送、撤销生效。用 Confirm。
 *   [toggle]    开关翻转 —— 按状态给 ToggleOn / ToggleOff。这是最接近"输入法打字反馈"的一类:
 *               动作离散、频繁、后果轻,而手指底下**确实**发生了一次状态变化。
 *   [threshold] 越过了一个门槛 —— 滑动到了松手就会执行的位置。用 GestureThresholdActivate,
 *               并且**在松手之前**给:它的作用是让用户知道"现在放手就会执行",不是事后通报。
 *   [warn]      破坏性动作已执行 —— 删除。用 LongPress(一记较重的钝响)。
 *               这里刻意**不用** Reject:Reject 表达的是"操作被拒绝/失败",而删除是成功了的,
 *               只是后果重。用错这一档会让用户以为删除没生效。
 *
 * 关于覆盖范围:最初这里只在"状态确实变了"的地方震,刻意不覆盖普通点击和切页,理由是怕它变成噪音。
 * 后来按明确要求扩展到了普通点击与切 tab。**分级仍然保留**,而这正是扩展之后它不至于变成噪音的原因:
 * 普通点击是最轻的 VirtualKey,切 tab/选 chip 是更轻的 SegmentTick,而删除仍然是明显更重的一记 ——
 * 于是"点了一下"和"删掉了"在手感上依然区分得开。若所有动作共用同一种震动,那才是用户学会忽略它、
 * 连删除也一起忽略的时候。
 *
 * 两层开关都真实生效:系统的「触感反馈」总开关由 `performHapticFeedback` 自己遵守(关掉系统开关,
 * 这里的调用就什么也不做);而 App 内这个开关的意义在于,你可能想留着输入法的打字震动,却觉得 App
 * 里的太多 —— 系统开关做不到这种区分。
 *
 * 用的是 Compose UI 1.8 起才有的这套语义化档位(1.7 只有 LongPress / TextHandleMove 两档,
 * 那时只能把三种含义硬塞进两种震动)。映射集中在这里,将来要调整只改这一个文件。
 *
 * EN: one place for haptics. It deserves a layer because the MEANING of a buzz must be
 * consistent, or it is worse than silence: if the same vibration says both "completed" and
 * "deleted", the user learns nothing and just feels a phone twitching. Three categories, each
 * mapped to the closest platform semantic — confirm (it worked: a task completed, an undo took
 * effect), threshold (a swipe reached the point where letting go acts, delivered BEFORE the
 * finger lifts, since its whole job is "release now and it happens" rather than reporting after
 * the fact), and warn (a destructive action ran).
 *
 * warn deliberately avoids Reject: Reject means "refused or failed", whereas a delete
 * succeeded — it is merely consequential. Using it would suggest the delete did not take.
 *
 * Deliberately NOT done: a buzz on every tap. A keyboard's typing feedback works because each
 * keypress is discrete, frequent and inconsequential, with the finger landing on a key. Spreading
 * that across every button and every navigation produces noise — people learn to ignore it, and then
 * ignore the vibrations that DO matter, like a delete. So haptics fire where state actually changed,
 * never on navigation.
 *
 * Two switches, both real: the system's own touch-feedback toggle is honoured by
 * performHapticFeedback itself, so turning it off already silences these calls. The in-app switch
 * exists because you may want to keep the keyboard's typing buzz while finding an app's action
 * haptics excessive — a distinction the system switch cannot express.
 *
 * These semantic levels exist from Compose UI 1.8; on 1.7 there were only LongPress and
 * TextHandleMove, forcing three meanings into two vibrations. The mapping lives here alone.
 */
class Haptics(private val feedback: HapticFeedback, private val enabled: Boolean) {
    /**
     * 一次普通点击。用 VirtualKey —— 那正是输入法按键用的那一档,也就是"打字反馈"的那个手感。
     * EN: an ordinary tap, on VirtualKey — the level a soft keyboard uses for a keypress, i.e.
     * exactly the "typing feedback" sensation.
     */
    fun tap() = perform(HapticFeedbackType.VirtualKey)

    /**
     * 在一组互斥选项之间移动 —— 切 tab、选中一个 chip。SegmentTick 比 VirtualKey 更轻,
     * 因为它表达的是"移到了另一格",不是"按下了一个键"。
     * EN: moving between mutually exclusive options — a tab switch, selecting a chip. SegmentTick
     * is lighter than VirtualKey because it means "moved to another segment", not "pressed a key".
     */
    fun select() = perform(HapticFeedbackType.SegmentTick)

    fun confirm() = perform(HapticFeedbackType.Confirm)

    fun toggle(on: Boolean) =
        perform(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)

    fun threshold() = perform(HapticFeedbackType.GestureThresholdActivate)

    fun warn() = perform(HapticFeedbackType.LongPress)

    /**
     * 把一个 onClick 包成"先轻震一下再执行"。
     *
     * 存在的理由是调用点的数量:普通点击要覆盖到几十处按钮,而每处写两行
     * (`haptics.tap()` 再 `实际动作`)既啰嗦,也让"忘记加"变成常态。包装器让它变成一处改动,
     * 而且读起来仍然是 `onClick = haptics.clicking { ... }`,一眼看得出有反馈。
     *
     * EN: wraps an onClick so it buzzes lightly first. The reason is the number of call sites:
     * ordinary taps span dozens of buttons, and writing two lines at each (`haptics.tap()` then the
     * action) is both noisy and makes forgetting the norm. The wrapper turns it into one edit per
     * site while still reading as `onClick = haptics.clicking { ... }`, so the feedback is visible
     * at a glance.
     */
    fun clicking(action: () -> Unit): () -> Unit = { tap(); action() }

    /** 同 [clicking],但用 [select] 的轻档 —— 给 tab 与 chip。 */
    fun selecting(action: () -> Unit): () -> Unit = { select(); action() }

    private fun perform(type: HapticFeedbackType) {
        if (enabled) feedback.performHapticFeedback(type)
    }
}

/**
 * 取当前的触感反馈句柄。开关关闭时,返回的句柄所有方法都是空操作 —— 让"开关生效"只发生在**一处**,
 * 而不是在每个调用点写 `if (vm.hapticsEnabled)`:那种写法漏掉一处就是一个关不掉的震动,而且是静默的。
 * EN: the current haptics handle. With the switch off every method is a no-op, so honouring the
 * setting happens in ONE place rather than as an `if (vm.hapticsEnabled)` at each call site — where a
 * single omission is a buzz that cannot be turned off, and a silent one at that.
 */
@Composable
fun rememberHaptics(vm: SecretaryViewModel): Haptics {
    val feedback = LocalHapticFeedback.current
    val enabled = vm.hapticsEnabled
    return remember(feedback, enabled) { Haptics(feedback, enabled) }
}
