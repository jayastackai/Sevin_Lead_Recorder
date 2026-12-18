package org.fossify.voicerecorder.helpers

import org.json.JSONArray
import org.json.JSONObject

/** One day of the trend. [score] is null on days without scored calls. */
data class DayPoint(val date: String, val score: Double?, val calls: Int, val good: Int, val bad: Int)

/** One line of the scorecard: an agent or a team. */
data class DashRow(val name: String, val sub: String, val calls: Int, val score: Double?)

/** Everything the dashboard shows, read from the platform's answers. */
data class DashboardData(
    val totalCalls: Int,
    val completedCalls: Int,
    val failedCalls: Int,
    val avgScore: Double?,
    val avgDurationSeconds: Double,
    val flags: Int,
    val flagRate: Int,
    val target: Double,
    val trend: List<DayPoint>,
    val rows: List<DashRow>
) {
    val good get() = trend.sumOf { it.good }
    val bad get() = trend.sumOf { it.bad }
    val hasQuality get() = good + bad > 0
}

/** Turns the platform's dashboard answers into [DashboardData]. */
object DashboardParser {
    private const val DEFAULT_TARGET = 40.0

    /** The admin overview: totals, a daily trend with scores and a list of teams. */
    fun fromAdmin(data: JSONObject): DashboardData {
        val trend = parseTrend(data.optJSONArray("dailyTrend"))
        val rows = parseRows(data.optJSONArray("teams"), "team", "leader", "totalCalls")
        return DashboardData(
            totalCalls = data.optInt("totalCalls"),
            completedCalls = data.optInt("completedCalls"),
            failedCalls = data.optInt("failedCallsCount"),
            avgScore = data.optDouble("avgScore", 0.0).takeIf { it > 0 },
            avgDurationSeconds = data.optDouble("avgDuration", 0.0),
            flags = data.optInt("complianceBreaches"),
            flagRate = data.optInt("complianceRate"),
            target = data.optDouble("goodCallThreshold", DEFAULT_TARGET).takeIf { it > 0 } ?: DEFAULT_TARGET,
            trend = trend,
            rows = rows
        )
    }

    /** The manager's call analytics and agent list. Scores are not part of the call analytics. */
    fun fromManager(analytics: JSONObject, agents: JSONArray?): DashboardData {
        val trend = parseTrend(analytics.optJSONArray("trend"))
        val rows = parseRows(agents, "name", "team", "completedCalls")
        val scores = rows.mapNotNull { it.score }
        return DashboardData(
            totalCalls = analytics.optInt("totalCalls"),
            completedCalls = analytics.optInt("completedCalls"),
            failedCalls = analytics.optInt("failedCallsCount"),
            avgScore = if (scores.isEmpty()) null else scores.average(),
            avgDurationSeconds = analytics.optDouble("avgDuration", 0.0),
            flags = 0,
            flagRate = 0,
            target = DEFAULT_TARGET,
            trend = trend,
            rows = rows
        )
    }

    private fun parseTrend(array: JSONArray?): List<DayPoint> = (0 until (array?.length() ?: 0)).mapNotNull { index ->
        val item = array?.optJSONObject(index) ?: return@mapNotNull null
        DayPoint(
            date = item.stringOrEmpty("date"),
            score = item.optDouble("score", 0.0).takeIf { it > 0 },
            calls = item.optInt("totalCalls", item.optInt("calls")),
            good = item.optInt("goodCalls"),
            bad = item.optInt("badCalls")
        )
    }

    private fun parseRows(array: JSONArray?, nameKey: String, subKey: String, callsKey: String): List<DashRow> =
        (0 until (array?.length() ?: 0)).mapNotNull { index ->
            val item = array?.optJSONObject(index) ?: return@mapNotNull null
            DashRow(
                name = item.stringOrEmpty(nameKey),
                sub = item.stringOrEmpty(subKey),
                calls = item.optInt(callsKey),
                score = item.optDouble("avgScore", 0.0).takeIf { it > 0 }
            )
        }
}
