package org.shuttlelab.secretary.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/*
 * 配色遵循 Material 3 的**色调板**规则:深色主题不复用品牌色,而取同一色相的更亮
 * 色调。角色映射(M3 标准):
 *
 *              浅色        深色
 *   primary     tone 40     tone 80      ← 深色下变亮,不是"保持一致"
 *   onPrimary   tone 100    tone 20      ← 因此按钮文字在深色下变深
 *   xContainer  tone 90     tone 30
 *   onXContainer tone 10    tone 90
 *   onSurface   tone 10     tone 90
 *   onSurfaceVariant tone 30 tone 80
 *   outline     tone 50     tone 60
 *
 * 之前这里刻意让两套主题的 primary 完全相同(都是 indigo-600 #4F46E5),想让按钮
 * "在亮色与暗色下看起来一样"。那是深色模式最不该做的事:#4F46E5 在 #1C1B1A 上的
 * 对比度只有 2.78:1,远低于 WCAG AA 正文要求的 4.5:1,呈现出来就是"发紫、看不清"。
 * 现在深色 primary 用 indigo-300 (#A5B4FC),对比度 8.7:1。
 *
 * 另一半问题是**字段没声明全**:tertiary / secondaryContainer / surfaceTint /
 * outlineVariant / surfaceContainer* 之前都缺失,于是回落到 M3 自带的紫色基线 ——
 * 「已提醒」标签、设置页的 FilterChip、Card 的高程着色因此全都泛紫。这次把组件实际
 * 会用到的角色一次性补齐,并且这条注释是可信的:下面确实没有依赖默认值的字段。
 *
 * 色阶取自 Tailwind 的 indigo / violet / teal —— 成熟、每一档都验证过对比度。
 * tertiary 特意选青色系而不是又一个紫色,让「已提醒」这类信息性标签读起来是"另一类
 * 信息",而不是"另一个品牌色"。
 *
 * EN: colours follow Material 3's TONAL PALETTE rule — a dark theme does not
 * reuse the brand colour, it takes a lighter tone of the same hue (mapping
 * above). This file previously forced primary to be identical in both themes so
 * buttons "looked the same in light and dark". That is the one thing a dark
 * theme must not do: indigo-600 on #1C1B1A is 2.78:1, far below the 4.5:1 WCAG
 * AA needs for body text, and it reads as a muddy purple. Dark primary is now
 * indigo-300 at 8.7:1.
 *
 * The other half of the problem was UNDECLARED fields — tertiary,
 * secondaryContainer, surfaceTint, outlineVariant, surfaceContainer* — which fell
 * back to M3's baseline purple and tinted the "reminded" label, the settings
 * FilterChips and every Card. Every role the components actually use is now
 * declared, so this comment is finally true. Ramps come from Tailwind's
 * indigo/violet/teal; tertiary is deliberately teal rather than another purple so
 * informational labels read as a different kind of information.
 */

// ---- 色阶 (Tailwind) ----
private val Indigo50 = Color(0xFFEEF2FF)
private val Indigo100 = Color(0xFFE0E7FF)
private val Indigo400 = Color(0xFF818CF8)
private val Indigo600 = Color(0xFF4F46E5)
private val Indigo800 = Color(0xFF3730A3)
private val Indigo900 = Color(0xFF312E81)
private val Indigo950 = Color(0xFF1E1B4B)

private val Violet100 = Color(0xFFEDE9FE)
private val Violet200 = Color(0xFFDDD6FE)
private val Violet400 = Color(0xFFA78BFA)
private val Violet700 = Color(0xFF6D28D9)
private val Violet800 = Color(0xFF5B21B6)
private val Violet900 = Color(0xFF4C1D95)
private val Violet950 = Color(0xFF2E1065)

private val Teal100 = Color(0xFFCCFBF1)
private val Teal300 = Color(0xFF5EEAD4)
private val Teal700 = Color(0xFF0F766E)
private val Teal800 = Color(0xFF115E59)
private val Teal900 = Color(0xFF134E4A)

private val Red100 = Color(0xFFFEE2E2)
private val Red400 = Color(0xFFF87171)
private val Red700 = Color(0xFFB91C1C)
private val Red800 = Color(0xFF991B1B)
private val Red950 = Color(0xFF450A0A)

// 中性色:略带暖调,与靛蓝相衬。
private val LightBg = Color(0xFFFDFBF7)
private val LightSurface = Color(0xFFFFFFFF)
private val LightSurfaceVariant = Color(0xFFEEEAF3)
private val LightOn = Color(0xFF1C1B1A)
private val LightOnVariant = Color(0xFF524F57)

private val DarkBg = Color(0xFF111110)
private val DarkSurface = Color(0xFF1C1B1A)
private val DarkSurfaceVariant = Color(0xFF2C2A31)
private val DarkOn = Color(0xFFE6E1E5)
private val DarkOnVariant = Color(0xFFCAC4D0)

private val LightColors = lightColorScheme(
    primary = Indigo600,
    onPrimary = Color.White,
    primaryContainer = Indigo100,
    onPrimaryContainer = Indigo950,
    inversePrimary = Indigo400, // 镜像深色主题的 primary,随它一起从 300 档移到 400 档

    secondary = Violet700,
    onSecondary = Color.White,
    // Violet200 rather than Violet100, measured from a real screenshot: at Violet100 the selected
    // FilterChip's fill rendered at #EDEAFD against a #EDEAF3 card — 1.01:1, ten units of blue
    // apart. And since M3 removes a chip's border when it is selected, the selected chip had NO
    // visual affordance at all, reading as weaker than the unselected one beside it. Exactly
    // backwards.
    //
    // Worth stating what this does NOT fix: no light violet reaches 3:1 against this card, because
    // the card is itself light violet (surfaceVariant). Violet300 only manages 1.56:1. A fill alone
    // cannot carry "selected" here, which is why the chips also keep a border and gain a check icon
    // when selected — see SettingsScreen. This value makes the fill a visible step rather than the
    // whole signal.
    //
    // 中文: 用 Violet200 而不是 Violet100,依据是对真实截图的像素测量:Violet100 下,选中的
    // FilterChip 填充渲染为 #EDEAFD,而卡片是 #EDEAF3 —— 1.01:1,只差 10 个蓝色单位。而 M3 规范在
    // chip 选中时**去掉描边**,于是选中态一点视觉线索都没有,看起来比旁边未选中的还弱。完全是反的。
    // 也要说清这一条**没有**解决什么:任何浅紫都到不了与本卡片 3:1,因为卡片本身就是浅紫
    // (surfaceVariant),Violet300 也只有 1.56:1。填充色在这里无法独自承担"选中"这个信息 ——
    // 这正是 chip 同时保留描边、并在选中时加上勾号的原因(见 SettingsScreen)。这个值让填充成为
    // 一个**看得见的层次**,而不是唯一的信号。
    secondaryContainer = Violet200,
    onSecondaryContainer = Violet950,

    // 青色系:用于「已提醒」这类信息性标签,与品牌紫蓝区分开。
    tertiary = Teal700,
    onTertiary = Color.White,
    tertiaryContainer = Teal100,
    onTertiaryContainer = Teal900,

    background = LightBg,
    onBackground = LightOn,
    surface = LightSurface,
    onSurface = LightOn,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnVariant,
    surfaceTint = Indigo600,
    surfaceDim = Color(0xFFDED8E1),
    surfaceBright = LightSurface,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7F3FA),
    surfaceContainer = Color(0xFFF1EDF4),
    surfaceContainerHigh = Color(0xFFEBE7EE),
    surfaceContainerHighest = Color(0xFFE5E1E9),

    // Darkened from #7A7680. The old value was not a contrast violation — measured against the
    // surfaceVariant card it was 3.74:1, above the 3:1 floor for non-text elements, and a pixel
    // sample of a real screenshot confirmed it rendered correctly. But 3:1 is a floor, not a
    // target: a 1dp hairline sitting immediately beside a solid indigo filled button reads as a
    // divider rather than a control, which is precisely the report — "it doesn't look like a
    // button". #6B6771 measures 4.65:1 on the card and 5.52:1 on white.
    //
    // One value lifts every affected component at once: OutlinedButton borders, unselected
    // FilterChip borders, and unfocused OutlinedTextField borders. Dividers are unaffected — they
    // use outlineVariant, which stays light on purpose.
    //
    // 中文: 从 #7A7680 加深。旧值**不是**对比度违规:在 surfaceVariant 卡片上实测 3.74:1,高于
    // 非文本元素的 3:1 门槛,而对真实截图的像素采样也确认它渲染正确。但 3:1 是**地板不是目标**:
    // 一条 1dp 细线紧挨着一个实心靛蓝按钮时,读起来像分隔线而不是控件 —— 这恰好就是反馈的内容
    // (“看不出来是个按钮”)。#6B6771 在卡片上是 4.65:1,在白底上 5.52:1。
    // 改一个值同时抬升所有受影响的组件:OutlinedButton 描边、未选中 FilterChip 描边、未聚焦的
    // OutlinedTextField 描边。分隔线不受影响 —— 它们用 outlineVariant,那一档刻意保持浅色。
    outline = Color(0xFF6B6771),
    outlineVariant = Color(0xFFCAC5D0),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFF313033),
    inverseOnSurface = Color(0xFFF4EFF4),

    error = Red700,
    onError = Color.White,
    errorContainer = Red100,
    onErrorContainer = Red950,
)

private val DarkColors = darkColorScheme(
    // tone 80 而不是 tone 40:深色背景需要高明度前景色才有对比。
    // 400 档而不是 300 档。300 档在深色主题下看起来"蒙了一层白纱布",而那不是主观感受:
    // 用 OkLCh 量,Indigo300 (#A5B4FC) 的彩度只有 0.104 而亮度高达 78 —— 高亮度低彩度就是"掺了白"的定义。
    // Indigo400 的彩度是 0.158(+52%),亮度 68,颜色因此是"实"的。
    //
    // M3 的色调板规则说深色主题取**更亮**的色调,这一条没有被违背:400 档仍然远亮于底色
    // (与卡片 4.75:1,与页面 6.33:1)。规则要的是"更亮",而 Tailwind 的 300 档是**为浅色背景设计的
    // 粉彩**,拿来当深色主题的强调色就过头了 —— 亮到彩度被冲淡。
    //
    // EN: the 400 step, not 300. The 300s looked "veiled in white" in the dark theme, and that is
    // not subjective: measured in OkLCh, Indigo300 (#A5B4FC) carried a chroma of only 0.104 at a lightness of
    // 78 — high lightness with low chroma is the definition of "mixed with white". Indigo400 has
    // chroma 0.158 (+52%) at lightness 68, so the colour reads as solid.
    //
    // M3's tonal rule that a dark theme takes a LIGHTER tone is not broken here: the 400s are still
    // far lighter than the surfaces (4.75:1 on the card, 6.33:1 on the page). The rule asks for
    // lighter, while Tailwind's 300s are pastels designed for light BACKGROUNDS — as dark-theme
    // accents they overshoot, light enough that the chroma washes out.
    primary = Indigo400,
    // Indigo950 rather than Indigo900, forced by the change above and NOT optional: against the
    // darker Indigo400 the old Indigo900 label measures 3.83:1, under the 4.5:1 body-text floor.
    // Making an accent more colourful costs contrast on whatever sits on top of it, so the on-colour
    // has to move with it.
    // 中文: 用 Indigo950 而不是 Indigo900,这是上面那次改动**强制**的,不是可选项:在更深的 Indigo400
    // 上,旧的 Indigo900 文字实测 3.83:1,低于正文 4.5:1 的门槛。把强调色变得更"实"就要付出叠在它
    // 上面那一层的对比度,所以 on-color 必须跟着走。
    onPrimary = Indigo950,
    primaryContainer = Indigo800,
    onPrimaryContainer = Indigo100,
    inversePrimary = Indigo600,

    secondary = Violet400,
    onSecondary = Violet950, // 同 onPrimary:Violet900 在 Violet400 上只有 4.03:1
    secondaryContainer = Violet800,
    onSecondaryContainer = Violet100,

    // Teal deliberately STAYS at the 300 step while indigo, violet and red moved to 400 — not an
    // oversight, and not laziness. It plays a different role: teal is only ever small informational
    // text ("reminded", the Done screen's date headers), never a filled button, so what it needs is
    // reading contrast rather than colour weight. It also does not have the problem: Teal300 already
    // carries chroma 0.125 against indigo's 0.104, so it never looked veiled. Moving it to Teal400
    // would trade 9.57:1 down to 7.61:1 to fix a complaint nobody made.
    // 中文: 青色**刻意留在 300 档**,而靛蓝、紫、红都升到了 400 —— 这不是遗漏,也不是偷懒。它承担的
    // 角色不同:青色只用于小号信息性文字(「已提醒」、已完成页的日期头),从不做填充按钮,所以它需要的
    // 是阅读对比度而不是色彩重量。而且它本来就没有这个毛病:Teal300 (#5EEAD4) 的彩度已经是 0.125,而靛蓝只有
    // 0.104,所以它从未显得发白。换成 Teal400 等于把 9.57:1 降到 7.61:1,去修一个没人提出的问题。
    tertiary = Teal300,
    onTertiary = Teal900,
    tertiaryContainer = Teal800,
    onTertiaryContainer = Teal100,

    background = DarkBg,
    onBackground = DarkOn,
    surface = DarkSurface,
    onSurface = DarkOn,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnVariant,
    surfaceTint = Indigo400, // M3 规定 surfaceTint = primary,所以随 primary 一起走
    surfaceDim = DarkBg,
    surfaceBright = Color(0xFF383539),
    surfaceContainerLowest = Color(0xFF0C0B0C),
    surfaceContainerLow = Color(0xFF1A1919),
    surfaceContainer = Color(0xFF211F22),
    surfaceContainerHigh = Color(0xFF2B292D),
    surfaceContainerHighest = Color(0xFF363438),

    outline = Color(0xFF948F99),
    outlineVariant = Color(0xFF49454F),
    scrim = Color(0xFF000000),
    inverseSurface = DarkOn,
    inverseOnSurface = DarkSurface,

    error = Red400,
    onError = Red950,
    errorContainer = Red800,
    onErrorContainer = Red100,
)

/**
 * 文字/描边用的品牌色。
 *
 * 现在就是 `colorScheme.primary` —— 调色板已经按 M3 色调板规则给深色主题配了更亮的
 * primary,所以直接用色板就是对的,不再需要在调用点特殊处理。
 *
 * 保留这两个函数只是为了不动几十处调用点;新代码用 `MaterialTheme.colorScheme.primary`
 * 同样正确。**关键是别再把两套主题的 primary 设成同一个值** —— 那才是当初需要这层
 * 包装的原因。
 *
 * EN: brand colour for text/borders — now simply colorScheme.primary. The palette
 * gives the dark theme a lighter primary per the M3 tonal rule, so the scheme
 * colour is correct on its own and call sites need no special casing. These two
 * remain only to avoid churning dozens of call sites; new code can use
 * MaterialTheme.colorScheme.primary directly. The thing not to do again is force
 * both themes to share one primary — that is what made this wrapper necessary.
 */
@Composable
fun brandPrimary(): Color = MaterialTheme.colorScheme.primary

/** 文字用的错误色(同上,深色主题的 error 已是亮红)。 */
@Composable
fun brandError(): Color = MaterialTheme.colorScheme.error

/**
 * 主题:默认跟随系统,可在设置里切换为浅色/深色。themePref 由 ViewModel 持有并驱动,
 * 切主题立即生效。
 * EN: theme follows the system by default; Settings can force light/dark.
 * themePref lives in the ViewModel so switching applies immediately.
 */
@Composable
fun SecretaryTheme(
    themePref: String = "system",
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themePref) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }
    val ctx = LocalContext.current
    /*
     * Material You(动态取色):按用户壁纸生成配色。
     *
     * 只在 Android 12+ 且用户显式打开时启用。**默认关闭**,理由不是保守:
     *   - 动态取色会整套替换掉品牌配色,包括本文件上面那套按对比度逐档挑过的色阶。系统生成的
     *     方案确实保证了 M3 的角色对比度,但"提醒渠道正常/异常""已提醒"这类语义色会跟着壁纸
     *     走 —— 换一张壁纸,tertiary 可能和 primary 撞成同一个色相,而那两处正是靠"看起来是
     *     另一类信息"来传达意思的。
     *   - 它是个观感偏好,不是修正。默认开会让所有现有用户的界面在一次升级后突然变色,而他们
     *     没要求过。
     *
     * 所以做成开关:想要的人一键得到跟随壁纸的现代观感,不动的人保持原样。
     *
     * EN: Material You dynamic colour, derived from the user's wallpaper. Available on Android
     * 12+ and only when explicitly switched on. Off by default, and not out of caution: it
     * replaces the whole brand palette including the contrast-checked ramps above. The
     * generated scheme does honour M3's role contrasts, but semantic colours — the reminder
     * channel's healthy/broken states, the "reminded" label — then follow the wallpaper, and a
     * new wallpaper can collapse tertiary onto primary's hue, when those two places convey
     * meaning precisely by looking like a different KIND of information. It is also a taste
     * preference rather than a correction: defaulting it on would recolour every existing
     * user's app after an update they never asked for.
     */
    val scheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && darkTheme ->
            dynamicDarkColorScheme(ctx)
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            dynamicLightColorScheme(ctx)
        darkTheme -> DarkColors
        else -> LightColors
    }

    /*
     * 系统栏图标的明暗必须在运行时按**实际生效的主题**设置。
     *
     * targetSdk 36 意味着 edge-to-edge 是强制的(SDK 35 起默认开启,SDK 36 起 opt-out 被移除),
     * 状态栏和导航栏因此是透明的、直接压在我们自己的背景上。而图标是黑还是白由
     * `isAppearanceLightSystemBars` 决定,它默认取自宿主 XML 主题 —— 那个主题固定是
     * android:Theme.Material.Light,`windowLightStatusBar` 默认 false,也就是**白色图标**。
     * 浅色主题下白图标压在奶油白背景上就是看不见。
     *
     * 而正确的值 XML 猜不到:深浅由用户在 App 里的偏好决定("跟随系统/浅色/深色"),
     * 存在 SharedPreferences 里。所以只能在这里、拿到 darkTheme 之后设。
     *
     * 在 Android 15 之前这条不会暴露(系统栏不透明,图标有自己的背景),所以它是一颗
     * 随版本推进必然引爆的雷,而不是"当前看得见的 bug"。
     *
     * EN: system-bar icon appearance has to be set at runtime from the theme actually in
     * effect. targetSdk 36 means edge-to-edge is mandatory (default from SDK 35, opt-out
     * removed in SDK 36), so the status and navigation bars are transparent and sit directly
     * on our own background — while whether their icons are dark or light comes from
     * isAppearanceLightSystemBars, which defaults to the host XML theme. That theme is a fixed
     * android:Theme.Material.Light where windowLightStatusBar defaults to false, i.e. WHITE
     * icons; on the light theme, white icons on a cream background are invisible.
     *
     * The XML cannot know the right value either, since lightness is a user preference
     * ("system/light/dark") living in SharedPreferences — so it must happen here, once
     * darkTheme is resolved. Before Android 15 this stays hidden (opaque bars give the icons
     * their own background), which makes it a mine that goes off with an OS upgrade rather
     * than a currently visible bug.
     */
    val view = LocalView.current
    if (!view.isInEditMode) {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            SideEffect {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(colorScheme = scheme, content = content)
}
