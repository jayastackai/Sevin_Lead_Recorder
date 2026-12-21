package org.fossify.voicerecorder.helpers

import org.json.JSONArray
import java.time.LocalDate
import org.json.JSONObject

/** One day of the trend. [score] is null on days without scored calls. */
data class DayPoint(val date: String, val score: Double?, val calls: Int, val good: Int, val bad: Int)

/** One line of the scorecard: an agent. [score] and [flags] are null when the platform did not report them. */
data class DashRow(
    val name: String,
    val sub: String,
    val calls: Int,
    val score: Double?,
    val flags: Int?,
    val id: Long? = null
)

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
    private const val DATE_KEY_LENGTH = 10
    private const val PERCENT = 100

    /**
     * The agent's dashboard worked out from the agent's own calls between [start] and [end]. The platform's agent
     * dashboard needs the organisation's agent goal settings, which may not be set up, so the app counts itself.
     * A call is good at [DEFAULT_TARGET]% or more and needs coaching below it.
     */
    fun fromAgentCalls(calls: JSONArray?, start: LocalDate, end: LocalDate): DashboardData {
        val items = (0 until (calls?.length() ?: 0)).mapNotNull { calls?.optJSONObject(it) }
        val completed = items.filter { it.stringOrEmpty("status").equals("COMPLETED", ignoreCase = true) }
        val failed = items.count { it.stringOrEmpty("status").equals("FAILED", ignoreCase = true) }
        val scores = items.mapNotNull { scoreOf(it) }
        val durations = completed.map { it.optInt("durationSeconds") }.filter { it > 0 }
        val flags = items.count { it.stringOrEmpty("compliance").equals("flagged", ignoreCase = true) }
        val byDay = items.groupBy { it.stringOrEmpty("date").take(DATE_KEY_LENGTH) }
        val trend = generateSequence(start) { it.plusDays(1) }.takeWhile { !it.isAfter(end) }.map { day ->
            val dayCalls = byDay[day.toString()].orEmpty()
            val dayScores = dayCalls.mapNotNull { scoreOf(it) }
            DayPoint(
                date = day.toString(),
                score = if (dayScores.isEmpty()) null else dayScores.average(),
                calls = dayCalls.size,
                good = dayScores.count { it >= DEFAULT_TARGET },
                bad = dayScores.count { it < DEFAULT_TARGET }
            )
        }.toList()
        return DashboardData(
            totalCalls = items.size,
            completedCalls = completed.size,
            failedCalls = failed,
            avgScore = if (scores.isEmpty()) null else scores.average(),
            avgDurationSeconds = if (durations.isEmpty()) 0.0 else durations.average(),
            flags = flags,
            flagRate = if (completed.isEmpty()) 0 else flags * PERCENT / completed.size,
            target = DEFAULT_TARGET,
            trend = trend,
            rows = emptyList()
        )
    }

    private fun scoreOf(call: JSONObject): Double? =
        if (call.isNull("score")) null else call.optDouble("score", 0.0).takeIf { it > 0 }

    /** The agent's own dashboard: totals in "computed" and one row per day in "charts.daily". */
    fun fromAgent(data: JSONObject): DashboardData {
        val computed = data.optJSONObject("computed") ?: JSONObject()
        val daily = data.optJSONObject("charts")?.optJSONArray("daily")
        val trend = (0 until (daily?.length() ?: 0)).mapNotNull { index ->
            val day = daily?.optJSONObject(index) ?: return@mapNotNull null
            DayPoint(
                date = day.stringOrEmpty("date").take(DATE_KEY_LENGTH),
                score = day.optDouble("avgScore", 0.0).takeIf { it > 0 },
                calls = day.optInt("callCompleted") + day.optInt("callFailed"),
                good = day.optInt("goodCalls"),
                bad = day.optInt("badCalls")
            )
        }
        return DashboardData(
            totalCalls = computed.optInt("totalCalls"),
            completedCalls = computed.optInt("completedCalls"),
            failedCalls = computed.optInt("failedCalls"),
            avgScore = computed.optDouble("avgScore", 0.0).takeIf { it > 0 },
            avgDurationSeconds = computed.optDouble("avgCallDuration", 0.0),
            flags = computed.optInt("complianceBreaches"),
            flagRate = computed.optDouble("complianceBreachRate", 0.0).toInt(),
            target = computed.optDouble("goodCallThreshold", DEFAULT_TARGET).takeIf { it > 0 } ?: DEFAULT_TARGET,
            trend = trend,
            rows = emptyList()
        )
    }

    /** The admin overview: totals, a daily trend with scores and a list of teams. */
    fun fromAdmin(data: JSONObject): DashboardData {
        val trend = parseTrend(data.optJSONArray("dailyTrend"))
        val rows = adminAgentRows(data.optJSONArray("teams"))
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

    /** The admin overview lists the agents of every team. The platform sends no flag count per agent here. */
    private fun adminAgentRows(teams: JSONArray?): List<DashRow> =
        objects(teams).flatMap { team ->
            objects(team.optJSONArray("agents")).map { agent ->
                DashRow(
                    name = agent.stringOrEmpty("name"),
                    sub = team.stringOrEmpty("team"),
                    calls = agent.optInt("totalCalls"),
                    score = agent.optDouble("avgScore", 0.0).takeIf { it > 0 },
                    flags = null,
                    id = agent.optLong("id").takeIf { it > 0 }
                )
            }
        }.sortedByDescending { it.calls }

    private fun objects(array: JSONArray?): List<JSONObject> =
        (0 until (array?.length() ?: 0)).mapNotNull { array?.optJSONObject(it) }

    /** The manager's call analytics and agent rows. Scores are not part of the call analytics. */
    fun fromManager(analytics: JSONObject, rows: List<DashRow>): DashboardData {
        val trend = parseTrend(analytics.optJSONArray("trend"))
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

    /** Maps agent id to compliance flags from the analytics answer. Empty when the platform sent none. */
    fun flagsByAgent(analytics: JSONObject?): Map<Int, Int> {
        val array = analytics?.optJSONArray("agents") ?: return emptyMap()
        val flags = HashMap<Int, Int>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val id = item.optInt("agentId", item.optInt("id", -1))
            if (id >= 0 && item.has("complianceBreaches")) flags[id] = item.optInt("complianceBreaches")
        }
        return flags
    }

    /** One row per agent: name, team, calls, average score and flags. */
    fun agentRows(agents: JSONArray?, flags: Map<Int, Int>): List<DashRow> =
        (0 until (agents?.length() ?: 0)).mapNotNull { index ->
            val item = agents?.optJSONObject(index) ?: return@mapNotNull null
            DashRow(
                name = item.stringOrEmpty("name"),
                sub = item.stringOrEmpty("team"),
                calls = item.optInt("totalCalls", item.optInt("completedCalls")),
                score = item.optDouble("avgScore", 0.0).takeIf { it > 0 },
                flags = flags[item.optInt("id", item.optInt("agentId", -1))],
                id = item.optLong("agentId", item.optLong("id")).takeIf { it > 0 }
            )
        }
}
