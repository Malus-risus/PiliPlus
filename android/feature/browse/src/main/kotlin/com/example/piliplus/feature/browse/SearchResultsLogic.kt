package com.example.piliplus.feature.browse

import java.time.LocalDate
import java.time.ZoneId

internal val videoPubTimes = listOf("不限", "最近一天", "最近一周", "最近半年")
internal val userOrderValues = listOf("" to "0", "fans" to "0", "fans" to "1", "level" to "0", "level" to "1")

internal fun searchTabFilters(index: Int): Map<String, String> = mapOf(
    "type" to searchTabs[index].first,
    "initialized" to "false",
    "order" to "", "duration" to "0", "tids" to "0",
    "user_type" to "0", "order_sort" to "0", "category_id" to "0",
    "pubtime_begin_s" to "", "pubtime_end_s" to "",
)

internal data class SearchResultFilters(
    val values: Map<String, String>,
    val pubTime: Int? = 0,
    val begin: LocalDate = LocalDate.now().withDayOfMonth(1),
    val end: LocalDate = LocalDate.now(),
    val customBegin: Boolean = false,
    val customEnd: Boolean = false,
) {
    fun change(options: Map<String, String>) = copy(values = values + options + ("initialized" to "true"))

    fun publication(index: Int, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): SearchResultFilters {
        require(index in videoPubTimes.indices)
        val range = if (index == 0) mapOf("pubtime_begin_s" to "", "pubtime_end_s" to "")
            else searchDateRange(today.minusDays(when (index) { 1 -> 0L; 2 -> 6L; else -> 179L }), today, zone)
        return change(range).copy(pubTime = index)
    }

    fun date(first: Boolean, date: LocalDate, today: LocalDate,
        zone: ZoneId = ZoneId.systemDefault()): SearchResultFilters {
        val start = if (first) date else begin
        val finish = if (first) end else date
        require(!start.isBefore(LocalDate.of(2009, 6, 26)) && !finish.isAfter(today) && !start.isAfter(finish))
        return change(searchDateRange(start, finish, zone)).copy(
            pubTime = null, begin = start, end = finish,
            customBegin = customBegin || first, customEnd = customEnd || !first)
    }
}
