package com.example.piliplus.feature.settings

internal enum class BarSettingKind(val key: String, val title: String, val labels: List<String>) {
    HOME_TABS("tabBarSort", "首页标签页", listOf("直播", "推荐", "热门", "分区", "番剧", "影视")),
    NAVIGATION("navBarSort", "Navbar", listOf("首页", "动态", "我的"));

    companion object {
        fun fromKey(key: String): BarSettingKind? = entries.firstOrNull { it.key == key }
    }
}

internal data class BarSettingItem(val index: Int, val label: String, val enabled: Boolean)

internal data class BarSettingState(
    val items: List<BarSettingItem>,
    val loading: Boolean = false,
    val saving: Boolean = false,
    val error: String? = null,
) {
    val enabledIndices: List<Int> get() = items.filter { it.enabled }.map { it.index }

    fun toggle(index: Int): BarSettingState = copy(items = items.map {
        if (it.index == index) it.copy(enabled = !it.enabled) else it
    })

    fun move(from: Int, to: Int): BarSettingState {
        if (from !in items.indices || to !in items.indices || from == to) return this
        return copy(items = items.toMutableList().apply { add(to, removeAt(from)) }.toList())
    }

    companion object {
        fun load(kind: BarSettingKind, cached: List<Int>?): BarSettingState {
            val order = cached?.filter { it in kind.labels.indices }?.distinct()
            val indices = order.orEmpty() + kind.labels.indices.filter { it !in order.orEmpty() }
            return BarSettingState(indices.map { index ->
                BarSettingItem(index, kind.labels[index], order == null || index in order)
            })
        }
    }
}
