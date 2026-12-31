package com.chunlei.radio.data

import java.text.Collator
import java.util.Locale

/**
 * 首页电台列表排序（首页各芯片列表共用一套排序模式）：
 *  - [DEFAULT]：保持原有顺序（本地＝本市台在前、省台在后；本省/央广等按目录原有顺序；收藏/历史/自定义分组按加入顺序）
 *  - [NAME_ASC] / [NAME_DESC]：按台名排序（中文按拼音、英文按字母，使用 `Locale.CHINA` Collator；同名按 id 兜底）
 *  - [MANUAL]：按用户手动顺序 [manualOrder]（越靠前越优先；未收录的电台排在其后并保持传入顺序）
 *
 * 手动顺序是整库共享的一份电台 id 顺序：首页各芯片列表取各自可见子集投影后按此顺序显示；
 * 在某个芯片列表里上/下移时，只调整可见项的相对次序并回填到全局顺序的原有槽位，不影响未显示电台之间的相对顺序。
 */
object StationSort {
    const val DEFAULT = "default"
    const val NAME_ASC = "nameAsc"
    const val NAME_DESC = "nameDesc"
    const val MANUAL = "manual"

    /** 手动顺序持久化上限（防超大集撑爆状态 JSON；首页/常规列表规模远小于此） */
    const val MAX_MANUAL_ORDER = 8000

    val MODES: List<String> = listOf(DEFAULT, NAME_ASC, NAME_DESC, MANUAL)

    /** 校验排序模式，未知值回退默认顺序 */
    fun normalize(mode: String): String = if (mode in MODES) mode else DEFAULT

    fun label(mode: String): String = when (normalize(mode)) {
        NAME_ASC -> "名称正序"
        NAME_DESC -> "名称倒序"
        MANUAL -> "手动排序"
        else -> "默认顺序"
    }

    fun desc(mode: String): String = when (normalize(mode)) {
        NAME_ASC -> "按台名排序（中文按拼音、英文按字母）A→Z"
        NAME_DESC -> "按台名倒序 Z→A"
        MANUAL -> "自由排列：在下方用 ↑ ↓ 调整，顺序自动保存"
        else -> "保持原有顺序：本地=本市台在前、省台在后；收藏/历史/分组按加入顺序"
    }

    /** 清理手动顺序：去空、去重、按上限截断 */
    fun sanitize(ids: List<String>): List<String> {
        val out = ArrayList<String>(minOf(ids.size, MAX_MANUAL_ORDER))
        val seen = HashSet<String>()
        for (id in ids) {
            if (id.isBlank() || !seen.add(id)) continue
            out.add(id)
            if (out.size >= MAX_MANUAL_ORDER) break
        }
        return out
    }

    /** 排序入口：按模式返回新列表；default 原样返回（不改顺序） */
    fun apply(list: List<Station>, mode: String, manualOrder: List<String>): List<Station> =
        when (normalize(mode)) {
            NAME_ASC -> {
                val cmp = nameComparator()
                list.sortedWith(cmp)
            }
            NAME_DESC -> {
                val cmp = nameComparator().reversed()
                list.sortedWith(cmp)
            }
            MANUAL -> {
                if (manualOrder.isEmpty()) list
                else {
                    val rank = HashMap<String, Int>(manualOrder.size * 2 + 2)
                    manualOrder.forEachIndexed { i, id -> if (id !in rank) rank[id] = i }
                    val missing = Int.MAX_VALUE
                    list.sortedWith(Comparator { a, b ->
                        (rank[a.id] ?: missing).compareTo(rank[b.id] ?: missing)
                    })
                }
            }
            else -> list
        }

    /** 台名比较器：中文拼音/英文按 Collator；同名用 id 保证确定顺序（Collator 非线程安全，每次排序新建） */
    private fun nameComparator(): Comparator<Station> {
        val collator = Collator.getInstance(Locale.CHINA)
        return Comparator { a, b ->
            val byName = collator.compare(a.name.trim(), b.name.trim())
            if (byName != 0) byName else a.id.compareTo(b.id)
        }
    }

    /**
     * 在当前可见列表 [visibleIds] 内把 [id] 上/下移 [delta] 位，返回新的全局手动顺序。
     *  - 只影响 [visibleIds] 集合内的项；其余项留在全局顺序的原有槽位；
     *  - 尚未收录进手动顺序的可见项先按 [visibleIds] 原顺序排在已收录项之后；
     *  - 边界/无效操作返回原 [manualOrder]（调用方可据此判断是否写盘）。
     */
    fun move(manualOrder: List<String>, visibleIds: List<String>, id: String, delta: Int): List<String> {
        if (delta == 0) return manualOrder
        val vis = sanitize(visibleIds)
        if (id !in vis) return manualOrder
        val order = sanitize(manualOrder)
        val rank = HashMap<String, Int>(order.size * 2 + 2)
        order.forEachIndexed { i, s -> if (s !in rank) rank[s] = i }
        val missing = Int.MAX_VALUE
        // 当前可见顺序：已收录项按手动顺序，未收录项保持 visibleIds 原顺序（稳定排序）
        val cur = vis.sortedWith(Comparator { a, b -> (rank[a] ?: missing).compareTo(rank[b] ?: missing) })
        val i = cur.indexOf(id)
        val target = i + delta
        if (i < 0 || target !in cur.indices) return manualOrder
        val next = cur.toMutableList()
        val tmp = next[i]
        next[i] = next[target]
        next[target] = tmp
        // 回填全局顺序：可见项按 next 顺序占用原槽位，其余项位置不变；剩余可见项追加在末尾
        val visSet = vis.toHashSet()
        val out = ArrayList<String>(order.size + next.size)
        var vi = 0
        for (o in order) {
            if (o in visSet) {
                if (vi < next.size) {
                    out.add(next[vi])
                    vi++
                }
            } else {
                out.add(o)
            }
        }
        while (vi < next.size) {
            out.add(next[vi])
            vi++
        }
        return out
    }
}
