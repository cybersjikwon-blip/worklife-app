package kr.worklife.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import kotlin.random.Random

/** 로또 6/45 — 번호 생성·당첨 확인·QR 해석·통계 (화면과 분리해서 테스트 가능) */
data class LottoDraw(val round: Int, val date: LocalDate, val nums: List<Int>, val bonus: Int, val firstPrize: Long = 0, val firstWinners: Int = 0)

data class LottoOptions(
    val fixed: Set<Int> = emptySet(),     // 꼭 넣을 번호 (최대 5개)
    val exclude: Set<Int> = emptySet(),   // 뺄 번호
    val balanceOddEven: Boolean = false,  // 홀짝 2:4 ~ 4:2
    val sumRange: Boolean = false,        // 합계 100~175 (역대 당첨의 약 70%)
    val maxConsecutive: Int = 0,          // 연속번호 최대 개수 (0 = 제한 없음, 2 = 2연속까지만)
    val avoidLastDraw: Boolean = false,   // 지난 회차 당첨번호 빼기
    val hotCount: Int = -1,               // 핫 번호(최근 많이 나온 15개) 몇 개 (-1 = 상관없음)
    val coldCount: Int = -1,              // 콜드 번호(최근 적게 나온 15개) 몇 개
    val zones: List<Int> = List(5) { -1 }, // 번호대별 개수 [1~9, 10번대, 20번대, 30번대, 40번대] (-1 = 상관없음)
    val statWindow: Int = 50,             // 핫·콜드 기준: 최근 n회
    val realistic: Boolean = false,       // 실전형: 실제 추첨처럼 생기고 남들과 덜 겹치는 조합 (당첨 확률을 높이진 않음)
)

object Lotto {
    val FIRST_DRAW: LocalDate = LocalDate.of(2002, 12, 7)
    private val DRAW_TIME: LocalTime = LocalTime.of(20, 45)

    /** 그 시각 기준 '이미 추첨이 끝난' 최신 회차 */
    fun latestRound(now: LocalDateTime = LocalDateTime.now()): Int {
        var sat = now.toLocalDate()
        while (sat.dayOfWeek != DayOfWeek.SATURDAY) sat = sat.minusDays(1)
        if (now.toLocalDate() == sat && now.toLocalTime().isBefore(DRAW_TIME)) sat = sat.minusWeeks(1)
        return (ChronoUnit.WEEKS.between(FIRST_DRAW, sat) + 1).toInt()
    }

    /** 이번에 살 회차 (다음 추첨) */
    fun nextRound(now: LocalDateTime = LocalDateTime.now()) = latestRound(now) + 1
    fun dateOf(round: Int): LocalDate = FIRST_DRAW.plusWeeks((round - 1).toLong())

    /** 조건에 맞는 한 게임. 조건이 너무 빡빡하면 조건을 하나씩 풀어서라도 반드시 결과를 냄 */
    fun zoneOf(n: Int) = if (n < 10) 0 else n / 10

    /** 최근 window회 기준 핫(많이 나온 15개)·콜드(적게 나온 15개) */
    fun hotCold(draws: List<LottoDraw>, window: Int = 50): Pair<Set<Int>, Set<Int>> {
        if (draws.isEmpty()) return emptySet<Int>() to emptySet()
        val st = stats(draws, window)
        val order = (1..45).sortedWith(compareByDescending<Int> { st.freq[it] }.thenBy { it })
        return order.take(15).toSet() to order.takeLast(15).toSet()
    }

    fun generate(o: LottoOptions, last: LottoDraw? = null, rnd: Random = Random.Default, hot: Set<Int> = emptySet(), cold: Set<Int> = emptySet()): List<Int> {
        hotSet = hot; coldSet = cold
        return generate0(o, last, rnd)
    }

    @Volatile private var hotSet: Set<Int> = emptySet()
    @Volatile private var coldSet: Set<Int> = emptySet()

    private fun generate0(o: LottoOptions, last: LottoDraw?, rnd: Random): List<Int> {
        val fixed = o.fixed.filter { it in 1..45 }.take(5).toSet()
        val banned = (o.exclude + (if (o.avoidLastDraw && last != null) last.nums else emptyList())) - fixed
        val pool = (1..45).filter { it !in banned && it !in fixed }
        if (pool.size + fixed.size < 6) return ((1..45).filter { it !in fixed }.shuffled(rnd).take(6 - fixed.size) + fixed).sorted()
        // 조건이 빡빡하면 덜 중요한 것부터 하나씩 풀어서라도 결과를 냄 (합계 → 연속 → 홀짝 → 번호대 → 핫·콜드)
        val relax = listOf(o, o.copy(sumRange = false), o.copy(sumRange = false, maxConsecutive = 0),
            o.copy(sumRange = false, maxConsecutive = 0, balanceOddEven = false),
            o.copy(sumRange = false, maxConsecutive = 0, balanceOddEven = false, zones = List(5) { -1 }, realistic = false))
        for (oo in relax) repeat(if (oo === o) 6000 else 1500) {
            val pick = (pool.shuffled(rnd).take(6 - fixed.size) + fixed).sorted()
            if (ok(pick, oo)) return pick
        }
        return (pool.shuffled(rnd).take(6 - fixed.size) + fixed).sorted()
    }

    fun ok(p: List<Int>, o: LottoOptions): Boolean {
        if (o.balanceOddEven) { val odd = p.count { it % 2 == 1 }; if (odd < 2 || odd > 4) return false }
        if (o.sumRange) { val s = p.sum(); if (s < 100 || s > 175) return false }
        if (o.maxConsecutive > 0 && longestRun(p) > o.maxConsecutive) return false
        if (o.hotCount >= 0 && hotSet.isNotEmpty() && p.count { it in hotSet } != o.hotCount) return false
        if (o.coldCount >= 0 && coldSet.isNotEmpty() && p.count { it in coldSet } != o.coldCount) return false
        for (z in 0..4) { val want = o.zones.getOrElse(z) { -1 }; if (want >= 0 && p.count { zoneOf(it) == z } != want) return false }
        if (o.realistic && !looksReal(p)) return false
        return true
    }

    /**
     * 실전형 조합인지: 실제 추첨에서 흔한 모양이면서, 사람들이 많이 고르는 '예쁜' 조합은 피함.
     *  당첨 확률을 올리는 게 아니라, 당첨 시 같은 번호를 적게 겹쳐 당첨금을 덜 나누게 하려는 것.
     */
    fun looksReal(p: List<Int>): Boolean {
        if (p.size != 6) return true
        val s = p.sum(); if (s < 100 || s > 175) return false            // 합계가 치우친 조합 제외 (역대 당첨 대부분이 이 구간)
        val odd = p.count { it % 2 == 1 }; if (odd < 2 || odd > 4) return false  // 홀짝 쏠림 제외
        if (longestRun(p) > 2) return false                               // 3연속 이상 제외
        if (p.count { it >= 32 } < 2) return false                        // 생일(1~31)에 몰린 번호 제외
        if ((0..4).any { z -> p.count { zoneOf(it) == z } >= 4 }) return false   // 한 번호대에 4개 이상 몰림 제외
        if (p.last() - p.first() < 20) return false                       // 너무 좁은 구간에 몰린 것 제외
        val gaps = p.zipWithNext { a, b -> b - a }
        if (gaps.distinct().size == 1) return false                       // 등차수열(규칙적) 제외
        if (p.all { it % 5 == 0 } || p.all { it % 3 == 0 }) return false  // 전부 5의 배수·3의 배수 같은 조합 제외
        return true
    }

    fun longestRun(p: List<Int>): Int {
        var best = 1; var cur = 1
        for (i in 1 until p.size) { if (p[i] == p[i - 1] + 1) { cur++; best = maxOf(best, cur) } else cur = 1 }
        return best
    }

    /** 등수: 1~5, 0 = 낙첨 */
    fun rank(game: List<Int>, d: LottoDraw): Int {
        val m = game.count { it in d.nums }
        return when {
            m == 6 -> 1
            m == 5 && d.bonus in game -> 2
            m == 5 -> 3
            m == 4 -> 4
            m == 3 -> 5
            else -> 0
        }
    }

    fun rankLabel(r: Int) = if (r == 0) "낙첨" else "${r}등"

    /** 공 색 (동행복권 기준): 1~10 노랑, 11~20 파랑, 21~30 빨강, 31~40 회색, 41~45 초록 */
    fun ballColor(n: Int): Long = when (n) {
        in 1..10 -> 0xFFFBC400; in 11..20 -> 0xFF69C8F2; in 21..30 -> 0xFFFF7272; in 31..40 -> 0xFFAAAAAA; else -> 0xFFB0D840
    }

    /**
     * 로또 용지 QR: "http://m.dhlottery.co.kr/?v=1190q031117263845q0102...m..."
     * v= 뒤 4자리 회차, 이후 [q/m/n/s/...] 구분자 + 2자리×6 게임 반복 (뒤에 붙는 일련번호는 무시)
     */
    fun parseQr(text: String): Pair<Int, List<List<Int>>>? {
        val v = Regex("""[?&]v=(\d{3,4})((?:[a-z]\d{12})+)""").find(text) ?: return null
        val round = v.groupValues[1].toInt()
        val games = Regex("""[a-z](\d{12})""").findAll(v.groupValues[2]).mapNotNull { g ->
            val n = g.groupValues[1].chunked(2).map { it.toInt() }
            if (n.all { it in 1..45 } && n.toSet().size == 6) n.sorted() else null
        }.toList()
        return if (games.isEmpty()) null else round to games
    }

    /** 동행복권 회차 조회 응답(JSON) 해석. 실패면 null */
    fun parseDrawJson(js: String): LottoDraw? = runCatching {
        if (!js.contains("\"returnValue\":\"success\"")) return null
        fun num(k: String) = Regex("\"$k\"\\s*:\\s*\"?(\\d+)").find(js)!!.groupValues[1]
        val nums = (1..6).map { num("drwtNo$it").toInt() }.sorted()
        LottoDraw(num("drwNo").toInt(), LocalDate.parse(Regex("\"drwNoDate\"\\s*:\\s*\"([\\d-]+)\"").find(js)!!.groupValues[1]),
            nums, num("bnusNo").toInt(), runCatching { num("firstWinamnt").toLong() }.getOrDefault(0), runCatching { num("firstPrzwnerCo").toInt() }.getOrDefault(0))
    }.getOrNull()

    /**
     * 2025 개편 사이트 응답: /lt645/selectPstLt645Info.do?srchLtEpsd=all (또는 회차 번호)
     * {"data":{"list":[{"ltEpsd":1190,"ltRflYmd":"20250927","tm1WnNo":3,…,"tm6WnNo":45,"bnsWnNo":9,"rnk1WnAmt":…,"rnk1WnNope":…},…]}}
     * 필드가 숫자든 문자열이든, 순서가 어떻든 읽음
     */
    fun parseNewList(js: String): List<LottoDraw> =
        Regex("""\{[^{}]*"ltEpsd"[^{}]*\}""").findAll(js).mapNotNull { m ->
            val o = m.value
            fun f(k: String) = Regex("\"$k\"\\s*:\\s*\"?(\\d+)").find(o)?.groupValues?.get(1)
            runCatching {
                val nums = (1..6).map { f("tm${it}WnNo")!!.toInt() }
                val ymd = f("ltRflYmd")!!
                if (nums.any { it !in 1..45 } || nums.toSet().size != 6) null
                else LottoDraw(f("ltEpsd")!!.toInt(), LocalDate.of(ymd.take(4).toInt(), ymd.substring(4, 6).toInt(), ymd.substring(6, 8).toInt()),
                    nums.sorted(), f("bnsWnNo")!!.toInt(), f("rnk1WnAmt")?.toLongOrNull() ?: 0,
                    (f("rnk1WnNope") ?: f("rnk1WnCnt") ?: f("rnk1WinnerCnt"))?.toIntOrNull() ?: 0)
            }.getOrNull()
        }.toList()

    data class Stats(val count: Int, val freq: IntArray, val lastSeen: IntArray, val hot: List<Int>, val cold: List<Int>, val longGap: List<Int>,
                     val oddAvg: Double, val sumAvg: Double)

    /** 최근 n회 통계: 번호별 출현 수, 마지막 출현 회차, 많이/적게 나온 번호, 오래 안 나온 번호 */
    fun stats(draws: List<LottoDraw>, lastN: Int = 100): Stats {
        val ds = draws.sortedByDescending { it.round }.take(lastN)
        val freq = IntArray(46); val last = IntArray(46)
        for (d in ds) for (n in d.nums) { freq[n]++; if (last[n] == 0) last[n] = d.round }
        val latest = ds.firstOrNull()?.round ?: 0
        val nums = (1..45).toList()
        return Stats(ds.size, freq, last,
            nums.sortedWith(compareByDescending<Int> { freq[it] }.thenBy { it }).take(6),
            nums.sortedWith(compareBy<Int> { freq[it] }.thenBy { it }).take(6),
            nums.sortedByDescending { if (last[it] == 0) Int.MAX_VALUE else latest - last[it] }.take(6),
            if (ds.isEmpty()) 0.0 else ds.map { d -> d.nums.count { it % 2 == 1 } }.average(),
            if (ds.isEmpty()) 0.0 else ds.map { it.nums.sum() }.average())
    }
}
