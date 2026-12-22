package com.zzupocket.app.ui.nav

/**
 * 导航路由的**唯一来源**。
 *
 * 为什么要单独立一个：桌面小组件点进来时要指定"落到哪一页"（点电量去电费页、点余额去校园卡页），
 * 而那些路由字符串原本是 `AppNav.kt` 里的 private 常量。如果组件那边自己写一遍字面量，
 * 两边迟早会写歪（改名时只改一处、另一处静默失效）。所以放在这里，两边都引它。
 */
object AppRoutes {

    /** 底部导航的 tab（前两格与最后一格固定） */
    const val TODAY = "today"
    const val SCHEDULE = "schedule"
    const val CAMPUS = "campus"

    /**
     * 底栏第三格的两个候选 tab（「设置 → 显示与界面 → 底栏第三格」三选一）。
     *
     * 默认 [FOCUS]；选 [NEWS] 时资讯雷达进底栏；选「隐藏」时两个都不在底栏。
     * 不在底栏时仍可从首页功能宫格进入（见下面的 *_FROM_MORE 路由）。
     */
    const val FOCUS = "focus"
    const val NEWS = "news_radar"

    /**
     * 「设置」页原来的固定入口：与上面的 tab **共用页面**，但作为普通子页压栈。
     *
     * 为什么不用 tab 路由本身：底栏选中态是按当前路由算的，push 同名 tab 路由会让
     * 底栏亮起第三格（或凭空出现）；用独立路由则底栏保持隐藏，返回直接回到首页。
     */
    const val FOCUS_FROM_MORE = "focus_from_more"
    const val NEWS_FROM_MORE = "news_radar_from_more"

    /** 从首页功能宫格进入的子页（不是 tab，进去之后底部导航栏会隐藏） */
    const val ELECTRICITY = "electricity"
    const val CARD = "campus_card"

    /**
     * 小组件带过来的路由 extra。
     *
     * MainActivity 读到它之后会**把它从 Intent 里删掉**：不删的话，转屏、切深色模式
     * 这类 Activity 重建会再次执行跳转，用户正看着明细时会被莫名弹回去。
     */
    const val EXTRA_ROUTE = "com.zzupocket.app.extra.ROUTE"
}
