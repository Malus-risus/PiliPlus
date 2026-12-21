package com.example.piliplus.feature.browse

/**
 * UI/data boundary. A source must advertise only actions it actually implements.
 * The unfinished adapter fails visibly and supplies no sample content.
 */
interface BrowseDataSource {
    val capabilities: Set<String> get() = emptySet()
    suspend fun load(request: BrowseRequest): BrowsePage
    suspend fun perform(action: BrowseAction): BrowseActionResult =
        throw UnsupportedOperationException("此操作尚未迁移")
    companion object {
        val Unavailable: BrowseDataSource = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage =
                throw UnsupportedOperationException("浏览数据源尚未完成；当前页面不提供示例数据")
        }
    }
}

data class BrowseRequest(
    val route: String,
    val arguments: Map<String, String>,
    val filters: Map<String, String>,
    val page: Int,
    val cursor: Map<String, String>,
    val currentMid: Long?,
)

data class BrowseAction(
    val name: String,
    val route: String,
    val arguments: Map<String, String>,
    val item: BrowseItem? = null,
    val values: Map<String, String> = emptyMap(),
    val currentMid: Long? = null,
)

data class BrowseActionResult(
    val message: String,
    val refresh: Boolean = true,
    val navigation: Pair<String, Map<String, String>>? = null,
)
