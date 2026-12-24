package com.zzupocket.app.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween

/**
 * 动效底座（2026-12-24）：全 App 的动画时长与曲线只在这里写一份。
 *
 * 原则沿用「动画克制」（功能与工具清单 C4）：工具型 App 不做入场/飞入类动效，
 * 只保留四类——折叠展开的高度过渡、计时环平滑、页面转场、骨架屏呼吸。
 * 此前散在页面里的 120/140/160/170/180ms 收敛为三档；新增动效一律引用这里的 token，
 * 不再写魔法数（与样式字面量「只减不增」同一纪律）。
 */
object AppMotion {

    /** 快：小控件反馈（箭头/图标微动、返回手势收尾）。 */
    const val FAST = 120

    /** 常规：折叠/展开高度过渡、页面转场、列表块淡入淡出。 */
    const val NORMAL = 200

    /** 强调：大块内容（资讯详情进出场、骨架呼吸）。骨架呼吸属循环动画，用 [BREATH]。 */
    const val EMPHASIZED = 300

    /** 骨架屏呼吸节奏（循环、往复）；与内容转场无关，单独一档。 */
    const val BREATH = 800

    /**
     * 返回手势取消时的弹回 spring：稍带过冲、较快稳定。
     * 只用于手势进度回弹这一处（资讯详情），不作为通用曲线。
     */
    val BackSpring: androidx.compose.animation.core.SpringSpec<Float> =
        androidx.compose.animation.core.spring(dampingRatio = 0.85f, stiffness = 420f)

    /** 标准曲线：M3 emphasized 风格的减速曲线，进出场均可用。 */
    val Easing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /**
     * 常规过渡的通用 spec（duration + easing 一起取，避免每处再拼）。
     * [FiniteAnimationSpec] 覆盖 `animateContentSize`（要求有限时长）与 tween 两大场景。
     */
    fun <T> normal(): androidx.compose.animation.core.FiniteAnimationSpec<T> = tween(NORMAL, easing = Easing)

    /** 快速反馈的通用 spec。 */
    fun <T> fast(): androidx.compose.animation.core.FiniteAnimationSpec<T> = tween(FAST, easing = Easing)

    /** 强调过渡的通用 spec。 */
    fun <T> emphasized(): androidx.compose.animation.core.FiniteAnimationSpec<T> = tween(EMPHASIZED, easing = Easing)

    /**
     * 页面转场的淡入/淡出 spec（NavHost 全局）：原默认 ~700ms 太拖沓，收敛到 [NORMAL]。
     * 只做 crossfade，不做滑动——工具型 App 的页面切换不该有方向感强的位移。
     */
    fun navFade(): androidx.compose.animation.core.FiniteAnimationSpec<Float> = tween(NORMAL, easing = Easing)
}
