package com.zzupocket.app.ui.focus

import com.zzupocket.app.domain.Phase

/**
 * 点标签 chip 时该走哪个动作（B2）。
 *
 * 背景：计时区有两个能"选科目"的入口——计时中的「换科目」按钮（走
 * [FocusViewModel.changeSubject]，当前段当秒封口、新段无缝接上）和一直可见
 * 的标签 chip 区（原走 `toggleTag`，只改"下一段用什么"，对正在跑的段**毫无
 * 作用**）。两个入口语义相反，用户点 chip 静默无效。
 *
 * 这里选定的方案是**统一到 changeSubject**（而不是计时中藏起 chip）：换科目
 * 是学习记录的高频动作（D8 也是唯一明确支持的中途改分类方式），把它藏起来
 * 反而要多点一次「换科目」再选；chip 本来就摆在那儿，点它就该有用。因此计时
 * 中 chip 的行为与「换科目」按钮完全一致，只是入口更顺手。
 *
 * 这些是纯判定，抽出来是为了能单测（Compose 的点击回调不好断言）：
 *  - 空闲：没有可换的段，chip 只是"下一段用哪个科目"→ [PICK_ONLY]；
 *  - 休息中（4.7）：引擎 `changeSubject` 直接忽略，chip 置灰，判定也返回
 *    [IGNORED]——两处口径一致，不会出现"能点但没反应"；
 *  - 计时中点了当前正在用的科目：段封口再开一段同科目只会切出一堆碎片 →
 *    [IGNORED]（连 UI 的 toggle 也不做，免得把预选值改坏）；
 *  - 其余情况才是真的换科目 → [CHANGE_SUBJECT]。
 */
enum class TagChipAction {
    /** 仅更新"下一段用哪个科目"（空闲态，不改任何已发生的段） */
    PICK_ONLY,

    /** 换科目：当前专注段当秒封口，新科目无缝接上，计时不停 */
    CHANGE_SUBJECT,

    /** 什么也不做（休息中 / 点了当前正在用的科目） */
    IGNORED,
}

/**
 * 界面该把哪个科目显示成"当前选中"。
 *
 * 计时中的专注段以**快照**为准（从课表直接开、通知栏换科目都可能没经过预选值
 * [preselected]）；其余情况（空闲 / 休息）用预选值。计时盘副标题与 chip 选中态
 * 必须同源，否则出现"副标题写着新科目、chip 还高亮旧科目"。
 */
fun currentSubjectName(
    idle: Boolean,
    phase: Phase,
    snapshotTagName: String,
    preselected: String,
): String = if (!idle && !phase.isBreak) snapshotTagName else preselected

/**
 * 没有科目时该用哪个名字。
 *
 * 项目里到处在用「未分类」兜底（统计分组、详情行、CSV），但**作为新一段的默认值**
 * 它不合适：用户反馈"开始的时候是未分类，还得手动改一次"。学习记录最高频的分类
 * 就是自习（也是 `ensureDefaultTags()` 种下四个默认标签之一），所以新段/继续一段
 * 都默认落「自习」；「未分类」只留给**已经存在的老记录**在展示时兜底。
 */
const val DEFAULT_SUBJECT = "自习"

/** 起始科目：沿用上次用过的，没有就落到 [DEFAULT_SUBJECT] */
fun defaultSubjectName(lastUsed: String?): String =
    lastUsed?.trim().orEmpty().ifBlank { DEFAULT_SUBJECT }

/**
 * 「继续这条」时新一段用什么科目：沿用原记录的科目，空则落到 [DEFAULT_SUBJECT]。
 *
 * 老记录（A1 之前）可能没有科目，直接沿用会把"未分类"一路传下去。
 */
fun continueSubjectName(recordTagName: String?): String =
    recordTagName?.trim().orEmpty().ifBlank { DEFAULT_SUBJECT }

/**
 * @param idle 计时器是否空闲
 * @param phase 当前段相位（空闲时恒为 FOCUS，见 `idleTimerSnapshot`）
 * @param currentTagName 当前段（计时中）或预选（空闲）的科目名
 * @param tapped 被点的 chip 上的科目名
 */
fun tagChipAction(
    idle: Boolean,
    phase: Phase,
    currentTagName: String,
    tapped: String,
): TagChipAction {
    if (idle) return TagChipAction.PICK_ONLY
    if (phase.isBreak) return TagChipAction.IGNORED
    if (tapped.isBlank() || tapped == currentTagName) return TagChipAction.IGNORED
    return TagChipAction.CHANGE_SUBJECT
}
