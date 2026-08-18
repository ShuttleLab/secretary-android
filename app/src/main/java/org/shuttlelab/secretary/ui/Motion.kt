package org.shuttlelab.secretary.ui

import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * 动效的共同参数,以及"用户要求关闭动画"时的退让。
 *
 * 为什么集中在一处:动效要有说服力,靠的是**一致**。时长和曲线散落在各个页面里,每处随手
 * 写一个 300、一个 easeInOut,合起来就是一堆彼此不搭的运动 —— 那比没有动效更显得廉价。
 *
 * EN: shared motion parameters, plus the concession for "the user asked for no animations".
 * They live in one place because what makes motion convincing is CONSISTENCY: durations and
 * curves scattered across screens, each with a hand-picked 300 and easeInOut, add up to a
 * pile of movements that do not match — which reads cheaper than having no motion at all.
 */
object Motion {
    /**
     * 页面切换时长。M3 的建议区间是 200–500ms,导航这一档取偏短的一端 —— 用户在页面之间
     * 是**赶路**,不是在欣赏转场;每一次多出来的 100ms 都会在第二十次点击时变成烦躁。
     * EN: page-transition duration. M3 suggests 200–500ms and navigation takes the short end:
     * moving between pages is people getting somewhere, not admiring a transition, and every
     * extra 100ms turns into irritation by the twentieth tap.
     */
    const val PAGE = 260

    /** 元素进出、淡入淡出等小尺度动效。 */
    const val ELEMENT = 180

    /**
     * 标准减速曲线:进场快、收尾缓,是 M3 里"某物到位"的默认表达。
     * EN: the standard decelerate curve — quick in, easing out; M3's default for
     * "something arrives".
     */
    val Emphasized: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)

    /** 退场曲线:起步就快,因为离开的东西不需要被看清。 */
    val Accelerate: Easing = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)

    fun <T> pageSpec() = tween<T>(durationMillis = PAGE, easing = Emphasized)
    fun <T> exitSpec() = tween<T>(durationMillis = PAGE, easing = Accelerate)
    fun <T> elementSpec() = tween<T>(durationMillis = ELEMENT, easing = Emphasized)
}

/**
 * 系统里是否关掉了动画。
 *
 * 这不是可选的讲究。开发者选项里的「动画时长缩放」设为「关闭」,以及无障碍设置里的「移除
 * 动画」,都会把 `ANIMATOR_DURATION_SCALE` 置为 0 —— 有前庭功能障碍的人靠这个开关避免头晕
 * 目眩,而 Compose **不会**替我们遵守它:自己写的 tween 照样按写死的时长跑完。所以这里读
 * 一次系统值,把它接回我们的动效里。
 *
 * 只在组合时读一次:改这个设置要去系统设置页,回来时 Activity 已经重建,不需要监听。
 *
 * EN: whether the system has animations turned off. This is not an optional nicety.
 * "Animation duration scale: off" in developer options and "Remove animations" in
 * accessibility both set ANIMATOR_DURATION_SCALE to 0 — people with vestibular disorders
 * rely on that switch to avoid being made dizzy — and Compose does NOT honour it for us: a
 * hand-written tween still runs its hard-coded duration. So the system value is read once and
 * fed back into our motion. Read once per composition is enough: changing it means a trip to
 * system settings, and the activity is recreated on the way back.
 */
@Composable
fun rememberReduceMotion(): Boolean {
    val ctx = LocalContext.current
    return remember {
        Settings.Global.getFloat(
            ctx.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }
}
