package com.zzupocket.app.data.repo

import com.zzupocket.app.data.lib.LibClient
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 图书馆预约记录的**分页/去重纯逻辑**（不碰网络、不碰数据库，可直接单测）。
 *
 * H5 的列表是 `page` 从 1 开始、每页 `limit` 条、滚动加载到 `total` 为止；
 * 这里定义"一页之后还要不要继续、算不算拿全"的规则，以及按记录 id 去重。
 */
internal object LibRecordPaging {

    /** 最多翻多少页（防服务端异常导致无限请求；100 页 = 1 万条/来源）。 */
    const val MAX_PAGES = 100

    /** 一页之后的翻页状态。 */
    data class PagingState(val continuePaging: Boolean, val complete: Boolean)

    /**
     * 一页之后的翻页决策。
     *
     * @param page 当前页号（从 1 开始）
     * @param result 服务端返回的这一页
     * @param got 去重后累计拿到的条数
     * @param before 这一页之前累计拿到的条数
     */
    fun pageState(page: Int, result: LibClient.Page, got: Int, before: Int): PagingState {
        val reachedTotal = result.total <= 0 || got >= result.total
        return when {
            result.items.isEmpty() -> PagingState(continuePaging = false, complete = reachedTotal)
            result.lastPage != null && page >= result.lastPage -> PagingState(continuePaging = false, complete = true)
            result.total > 0 && got >= result.total -> PagingState(continuePaging = false, complete = true)
            got == before -> PagingState(continuePaging = false, complete = reachedTotal)
            page >= MAX_PAGES -> PagingState(continuePaging = false, complete = false)
            else -> PagingState(continuePaging = true, complete = false)
        }
    }

    /** 一条原始记录的唯一键：优先 `id`，没有 id 就退回整段 JSON。 */
    fun recordKey(item: JsonObject): String =
        (item["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: item.toString()

    /** 按 id 去重，保留第一次出现的条目（顺序不变）。 */
    fun dedupe(items: List<JsonObject>): List<JsonObject> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<JsonObject>()
        items.forEach { item ->
            if (seen.add(recordKey(item))) out += item
        }
        return out
    }
}
