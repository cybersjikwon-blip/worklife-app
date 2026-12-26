package kr.worklife.ui

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kr.worklife.bg.CardIngest
import kr.worklife.bg.Widgets
import kr.worklife.core.*
import kr.worklife.data.Repo
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth

private fun wonL(v: Long) = "%,d원".format(v)
private val CancelRed = Color(0xFFE5484D)

/** 카드 탭: BC카드 승인 문자·알림톡 합산, 카드별(최대 5개 — 카드마다 문자 번호) 합계 */
@Composable
fun CardScreen(version: Int, bump: () -> Unit, modifier: Modifier) {
    val ctx = LocalContext.current
    val repo = Repo.get(ctx)
    var tick by remember { mutableIntStateOf(0) }
    val refresh: () -> Unit = { tick++; runCatching { Widgets.updateAll(ctx) } }
    val today = LocalDate.now()
    val period = remember(version, tick) { repo.cardPeriod }
    val people = remember(version, tick) { repo.cardPeople }
    val bcOnly = remember(version, tick) { repo.cardBcOnly }
    val (from, to) = cardRange(period, today)
    // 카드마다 이용기간이 다를 수 있음 → 모든 기간을 덮어서 읽고, 카드별로 자기 기간만 합산
    val pRanges = remember(people, period, today) { people.map { personRange(it, period, today) } }
    val (spanFrom, spanTo) = remember(people, period, today) { cardSpan(period, people, today) }
    val txs = remember(version, tick, spanFrom, spanTo) { repo.cardTxs(spanFrom, spanTo) }
    val sm = remember(txs, people, bcOnly, pRanges) { summarizeCards(txs, people, from, to, bcOnly, pRanges) }
    fun inRange(t: CardTx, r: Pair<LocalDate, LocalDate>) = !t.ts.toLocalDate().isBefore(r.first) && !t.ts.toLocalDate().isAfter(r.second)

    var filter by remember { mutableIntStateOf(-2) } // -2 전체, -1 미지정, 0~4 카드
    var editTx by remember { mutableStateOf<CardTx?>(null) }
    var editPeople by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var assignCard by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var showN by remember { mutableIntStateOf(30) }

    var pasting by remember { mutableStateOf(false) }
    fun runImport(label: String, job: () -> Pair<Int, Int>) {
        if (busy) return
        busy = true; msg = "$label 읽는 중…"
        Thread {
            val r = runCatching { job() }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                busy = false
                msg = r.fold({ (found, added) ->
                    if (found == 0) "$label: 카드 승인 내역을 찾지 못했어요" else "$label: 결제 ${found}건 찾음 · 새로 ${added}건 추가" + (if (found > added) " (${found - added}건은 이미 있음)" else "")
                }, { "$label 읽기 실패: ${it.message ?: "알 수 없는 오류"}" })
                refresh()
            }
        }.start()
    }
    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runImport("파일") { CardIngest.importFile(ctx, uri) }
    }
    // 문자앱 [공유]로 들어온 글
    val imageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        if (uris.isNotEmpty()) runImport("캡처 ${uris.size}장") { kr.worklife.bg.CardOcr.importImages(ctx, uris) }
    }
    LaunchedEffect(version, txs) {
        val mid = CardShare.memoTx
        if (mid > 0) { txs.firstOrNull { it.id == mid }?.let { editTx = it }; CardShare.memoTx = -1L }
    }
    LaunchedEffect(version) {
        CardShare.take()?.let { t -> runImport("공유한 문자") { CardIngest.importText(ctx, t) } }
        CardShare.takeImages()?.let { l -> runImport("공유한 캡처 ${l.size}장") { kr.worklife.bg.CardOcr.importImages(ctx, l) } }
    }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        BigHeader("카드 사용액", cardRangeLabel(period, today))

        // ── 자동 합산: 알림 접근 (문자 권한 없이)
        val openAppInfo = { runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + ctx.packageName))) } }
        if (!CardIngest.hasNotiAccess(ctx)) SCard(color = MaterialTheme.colorScheme.primaryContainer) {
            Text("자동으로 합산하려면 '알림 접근'을 켜 주세요", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
            Text("BC카드 승인 문자·카드형 메시지·카카오 알림톡·페이북 알림이 올 때 카드 승인만 골라 합산해요. 다른 알림은 저장하지 않고, 폰 밖으로 나가지 않아요.\n" +
                "열린 화면에서 '슬기로운 직장생활'을 켜세요.", fontSize = 14.sp)
            Text("※ 회색으로 막혀 안 켜지면: [앱 정보] → 오른쪽 위 ⋮ → '제한된 설정 허용' 후 다시 켜기 (직접 설치한 앱이라 한 번 필요)",
                fontSize = 12.sp, color = OtOrange, modifier = Modifier.padding(top = 6.dp))
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { runCatching { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } }) { Text("알림 접근 켜기") }
                OutlinedButton(onClick = { openAppInfo() }) { Text("앱 정보") }
            }
        } else {
            // 연결 상태 + 최근 받은 카드 알림 기록 (합산이 안 될 때 원인 확인용)
            var open by remember { mutableStateOf(false) }
            val conn = CardIngest.connectedAt(ctx)
            var logDays by remember { mutableIntStateOf(1) }
            val log = remember(tick, version, logDays) { CardIngest.notiLog(ctx, logDays) }
            SCard(pad = 16.dp, onClick = { open = !open }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (conn > 0) "● 자동 합산 켜짐" else "● 알림 접근은 켜졌지만 아직 연결 전", fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        color = if (conn > 0) OkGreen else OtOrange, modifier = Modifier.weight(1f))
                    Text(if (open) "접기" else "알림 기록", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                }
                if (conn > 0) Text("마지막 연결 " + java.time.Instant.ofEpochMilli(conn).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime().let { "${it.monthValue}/${it.dayOfMonth} ${it.toLocalTime().hhmm()}" },
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .55f))
                if (open) {
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(logDays == 1, { logDays = 1 }, label = { Text("오늘") })
                        FilterChip(logDays == 7, { logDays = 7 }, label = { Text("최근 7일") })
                    }
                    if (log.isEmpty()) Text("아직 받은 카드 알림이 없어요. 승인 문자가 왔는데도 여기 안 보이면 [다시 연결]을 누르거나 알림 접근을 껐다 켜 주세요.", fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                    log.forEach { Text(it, fontSize = 11.sp, maxLines = 2, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .7f), modifier = Modifier.padding(top = 4.dp)) }
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { CardIngest.rebind(ctx); msg = "알림 연결을 다시 요청했어요"; tick++ }) { Text("다시 연결") }
                        OutlinedButton(onClick = { runCatching { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } }) { Text("알림 접근") }
                    }
                    Text("문자앱 알림을 꺼 두었거나 '알림에 내용 숨기기'가 켜져 있으면 읽을 수 없어요 (문자앱 알림은 켜 두세요).", fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = .55f), modifier = Modifier.padding(top = 6.dp))
                }
            }
        }

        // ── 기간: 언제부터 합산할지 (공통 / 카드마다 따로)
        SCard {
            CardTitle("언제부터 합산할까요?", trailing = { if (people.any { it.ownPeriod }) Tag("카드별 기간 있음", OkGreen) })
            // 카드 고르기: [공통] [내 BC] [법인 BC] … → 고른 카드의 기간을 아래에서 바꿈
            var sel by remember { mutableIntStateOf(-1) }
            if (sel >= people.size) sel = -1
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(sel == -1, { sel = -1 }, label = { Text("공통") })
                people.forEachIndexed { i, p -> FilterChip(sel == i, { sel = i }, label = { Text(p.name + if (p.ownPeriod) " •" else "") }) }
                if (people.isEmpty()) AssistChip(onClick = { editPeople = true }, label = { Text("+ 카드 등록") })
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            fun dLabel(d: LocalDate) = "${d.year % 100}.${d.monthValue}.${d.dayOfMonth}"
            if (sel == -1) {
                Text("등록 카드 중 따로 정하지 않은 카드·미지정 결제에 적용", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .55f))
                Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("month" to "이번 달", "last" to "지난 달", "cycle" to "카드 이용기간", "custom" to "직접 지정").forEach { (k, l) ->
                        FilterChip(period.mode == k, {
                            repo.cardPeriod = if (k == "custom" && period.customStart == null) period.copy(mode = k, customStart = from) else period.copy(mode = k)
                            refresh()
                        }, label = { Text(l) })
                    }
                }
                when (period.mode) {
                    "cycle" -> CycleRow(period.cycleStartDay, onDay = { d -> repo.cardPeriod = period.copy(cycleStartDay = d); refresh() })
                    "custom" -> Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { pickDate(ctx, period.customStart ?: from) { d -> repo.cardPeriod = period.copy(customStart = d); refresh() } },
                            Modifier.weight(1f)) { Text("📅 시작 ${dLabel(period.customStart ?: from)}") }
                        OutlinedButton(onClick = { pickDate(ctx, period.customEnd ?: today) { d -> repo.cardPeriod = period.copy(customEnd = d); refresh() } },
                            Modifier.weight(1f)) { Text(period.customEnd?.let { "📅 끝 ${dLabel(it)}" } ?: "📅 끝 오늘까지") }
                    }
                }
                if (period.mode == "custom" && period.customEnd != null)
                    TextButton(onClick = { repo.cardPeriod = period.copy(customEnd = null); refresh() }, contentPadding = PaddingValues(0.dp)) { Text("끝을 '오늘까지'로", fontSize = 13.sp) }
                Text("→ ${rangeText(from to to)} 합산", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
            } else {
                val p = people[sel]
                fun save(np: CardPerson) { repo.cardPeople = people.mapIndexed { j, q -> if (j == sel) np else q }; refresh() }
                val mode = when { p.start != null -> "custom"; p.cycleDay in 1..28 -> "cycle"; else -> "common" }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(mode == "common", { save(p.copy(cycleDay = 0, start = null)) }, label = { Text("공통 따름") })
                    FilterChip(mode == "cycle", { save(p.copy(cycleDay = if (p.cycleDay in 1..28) p.cycleDay else 1, start = null)) }, label = { Text("카드 이용기간") })
                    FilterChip(mode == "custom", { save(p.copy(start = p.start ?: from)) }, label = { Text("직접 지정") })
                }
                when (mode) {
                    "cycle" -> CycleRow(p.cycleDay, onDay = { d -> save(p.copy(cycleDay = d, start = null)) })
                    "custom" -> OutlinedButton(onClick = { pickDate(ctx, p.start ?: from) { d -> save(p.copy(start = d)) } }, Modifier.padding(top = 8.dp)) {
                        Text("📅 시작 ${dLabel(p.start ?: from)} ~ 오늘")
                    }
                    else -> Text("공통 기간(${rangeText(from to to)})을 따라요", fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                }
                Text("→ ${p.name}: ${rangeText(pRanges[sel])} 합산", fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
            }
            Text("카드 이용기간은 카드 명세서의 '이용기간' 시작일이에요(예: 매월 1일, 14일). 날짜를 누르면 달력에서 고를 수 있어요. 카드마다 다르면 위에서 카드를 골라 따로 정하세요.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .55f), modifier = Modifier.padding(top = 8.dp))
        }

        // ── 총합
        SCard(color = MaterialTheme.colorScheme.primaryContainer) {
            Text("지금까지 사용", fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
            Text(wonL(sm.total), fontSize = 34.sp, fontWeight = FontWeight.Bold)
            Text("${sm.count}건" + (if (sm.cancelTotal != 0L) " · 취소 ${wonL(-sm.cancelTotal)} 차감" else ""), fontSize = 14.sp)
            if (sm.foreignPending > 0) Text("해외 결제 ${sm.foreignPending}건은 원화 금액이 정해지지 않아 0원으로 들어가 있어요. 내역에서 눌러 금액을 넣어주세요.",
                fontSize = 12.sp, color = OtOrange, modifier = Modifier.padding(top = 6.dp))
        }

        // ── 사람별
        SCard {
            CardTitle("카드별 합계 (최대 ${CardPerson.MAX}개)", trailing = { TextButton(onClick = { editPeople = true }) { Text("카드 등록") } })
            if (people.isEmpty()) Text("[카드 등록]에서 카드마다 이름·문자 전화번호·끝자리를 넣으면 카드별로 나눠 합산해요. 5개 카드의 승인 문자가 이 폰으로 오게(또는 전달되게) 해 주세요.",
                fontSize = 14.sp)
            val totalAbs = sm.total.coerceAtLeast(1)
            people.forEachIndexed { i, p ->
                val (amt, n) = sm.perPerson.getOrElse(i) { 0L to 0 }
                PersonRow(p.name, listOfNotNull(rangeText(pRanges[i]) + (if (p.ownPeriod) "" else " (공통)"), p.phone.ifBlank { null },
                    p.cards.takeIf { it.isNotEmpty() }?.joinToString(", ", "끝자리 ")).joinToString(" · "),
                    amt, n, amt.toFloat() / totalAbs, filter == i) { filter = if (filter == i) -2 else i }
            }
            if (sm.unassigned.second > 0 || sm.unassigned.first != 0L)
                PersonRow("미지정", "어느 카드인지 아직 몰라요 — 내역을 눌러 지정", sm.unassigned.first, sm.unassigned.second,
                    sm.unassigned.first.toFloat() / totalAbs, filter == -1) { filter = if (filter == -1) -2 else -1 }
        }

        // ── 합산 안 한 다른 카드
        if (sm.otherCards.isNotEmpty()) SCard {
            CardTitle("합산하지 않은 다른 카드 문자")
            sm.otherCards.forEach { (card, amt) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("끝자리 $card", Modifier.weight(1f), fontSize = 14.sp)
                    Text(wonL(amt), fontSize = 14.sp)
                    TextButton(onClick = { assignCard = card }) { Text("포함") }
                }
            }
            Text("'BC' 표시가 없는 은행계 BC카드(예: 기업·농협 BC)면 [포함]을 눌러 등록한 카드에 연결하세요. 다음부터 자동으로 합산돼요.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .55f))
        }

        // ── 내역
        SCard {
            val title = when (filter) { -2 -> "사용 내역"; -1 -> "미지정 내역"; else -> "${people.getOrNull(filter)?.name ?: ""} 내역" }
            CardTitle(title, trailing = { if (filter != -2) TextButton(onClick = { filter = -2 }) { Text("전체 보기") } })
            // 보는 기간 (전체 보기일 때): 이번 달 / 지난 달 / 합산 기간 / 직접 지정 → 끝없이 나오지 않게
            var listMode by remember { mutableStateOf("month") }
            var listFrom by remember { mutableStateOf(today.withDayOfMonth(1)) }
            var listTo by remember { mutableStateOf(today) }
            var pickYm by remember { mutableStateOf(YearMonth.from(today)) }   // '달 선택'에서 고른 달
            val (lf, lt) = when (listMode) {
                "last" -> today.minusMonths(1).withDayOfMonth(1).let { it to it.plusMonths(1).minusDays(1) }
                "pick" -> pickYm.atDay(1) to pickYm.atEndOfMonth()
                "bymonth" -> today.minusMonths(11).withDayOfMonth(1) to today   // 최근 12개월 묶어 월별 집계
                "span" -> from to to
                "custom" -> (if (listTo.isBefore(listFrom)) listTo to listFrom else listFrom to listTo)
                else -> today.withDayOfMonth(1) to today
            }
            val listTxs = remember(version, tick, lf, lt) { repo.cardTxs(lf, lt) }
            if (filter == -2) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("month" to "이번 달", "last" to "지난 달", "pick" to "달 선택", "bymonth" to "월별", "span" to "합산 기간", "custom" to "직접 지정").forEach { (k, l) ->
                        FilterChip(listMode == k, { listMode = k; showN = 30 }, label = { Text(l) })
                    }
                }
                // '달 선택': ◀ 2026년 11월 ▶ (가운데를 누르면 달력에서 고르기)
                if (listMode == "pick") Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    OutlinedButton(onClick = { pickYm = pickYm.minusMonths(1) }, contentPadding = PaddingValues(horizontal = 12.dp)) { Text("◀") }
                    TextButton(onClick = { pickDate(ctx, pickYm.atDay(1)) { pickYm = YearMonth.from(it) } }, modifier = Modifier.weight(1f)) {
                        Text("${pickYm.year}년 ${pickYm.monthValue}월", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(onClick = { if (pickYm.isBefore(YearMonth.from(today))) pickYm = pickYm.plusMonths(1) },
                        enabled = pickYm.isBefore(YearMonth.from(today)), contentPadding = PaddingValues(horizontal = 12.dp)) { Text("▶") }
                }
                if (listMode == "custom") Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pickDate(ctx, listFrom) { listFrom = it } }, Modifier.weight(1f)) { Text("📅 ${listFrom.monthValue}/${listFrom.dayOfMonth}부터") }
                    OutlinedButton(onClick = { pickDate(ctx, listTo) { listTo = it } }, Modifier.weight(1f)) { Text("📅 ${listTo.monthValue}/${listTo.dayOfMonth}까지") }
                }
                if (listMode != "bymonth") Text("${lf.monthValue}/${lf.dayOfMonth} ~ ${lt.monthValue}/${lt.dayOfMonth} 내역", fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = .55f), modifier = Modifier.padding(vertical = 4.dp))
            }
            // 검색 (가맹점·메모) + 메모 안 한 2만원 이상만 보기
            var q by remember { mutableStateOf("") }
            var onlyNoMemo by remember { mutableStateOf(false) }
            val noMemo = txs.count { it.needsMemo && it.memo.isBlank() && !it.excluded }
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("🔍 가맹점·메모 검색 (예: 주유, 거래처)") })
            if (noMemo > 0 || onlyNoMemo) FilterChip(onlyNoMemo, { onlyNoMemo = !onlyNoMemo },
                label = { Text("✏️ 메모 안 한 2만원 이상 ${noMemo}건") }, modifier = Modifier.padding(top = 4.dp))
            val shown = (if (filter == -2) listTxs else txs).filter { t ->
                (q.isBlank() || t.merchant.contains(q.trim(), true) || t.memo.contains(q.trim(), true)) &&
                (!onlyNoMemo || (t.needsMemo && t.memo.isBlank() && !t.excluded)) &&
                when (filter) {
                    -2 -> true
                    -1 -> cardIncluded(t, people, bcOnly) && matchPerson(t, people) == -1 && inRange(t, from to to)
                    else -> cardIncluded(t, people, bcOnly) && matchPerson(t, people) == filter && inRange(t, pRanges.getOrElse(filter) { from to to })
                }
            }
            if (filter == -2 && listMode == "bymonth") {
                // 월별 집계: 최근 12개월, 합산 대상만 더해서 달별로 (누르면 그 달 상세로)
                val byMonth = shown.groupBy { YearMonth.from(it.ts) }.toSortedMap(compareByDescending { it })
                if (byMonth.isEmpty()) Text("최근 1년 승인 내역이 없어요.", fontSize = 14.sp)
                byMonth.forEach { (ym, l) ->
                    val inc = l.filter { cardIncluded(it, people, bcOnly) }
                    Row(Modifier.fillMaxWidth().clickable { listMode = "pick"; pickYm = ym; showN = 30 }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${ym.year}년 ${ym.monthValue}월", fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Column(horizontalAlignment = Alignment.End) {
                            Text(wonL(inc.sumOf { it.amount }), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text("${inc.size}건", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .55f))
                        }
                        Text("  ›", fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .4f))
                    }
                    HorizontalDivider()
                }
                val recent = byMonth.entries.take(6).toList().asReversed()
                if (recent.size >= 2) {
                    Spacer(Modifier.height(8.dp))
                    val maxV = recent.maxOf { (_, l) -> l.filter { cardIncluded(it, people, bcOnly) }.sumOf { t -> t.amount } }.coerceAtLeast(1)
                    Row(Modifier.fillMaxWidth().height(90.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                        recent.forEach { (ym, l) ->
                            val v = l.filter { cardIncluded(it, people, bcOnly) }.sumOf { t -> t.amount }
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                                Box(Modifier.fillMaxWidth(.7f).height((78 * v / maxV).toInt().coerceAtLeast(2).dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp)))
                                Text("${ym.monthValue}월", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f))
                            }
                        }
                    }
                }
            } else {
            if (shown.isEmpty()) Text(if (CardIngest.hasNotiAccess(ctx)) "이 기간 승인 내역이 없어요." else "알림 접근을 켜거나 아래에서 지난 내역을 불러오면 채워져요.", fontSize = 14.sp)
            var lastDay: LocalDate? = null
            val dayTotals = remember(shown) { shown.groupBy { it.ts.toLocalDate() }.mapValues { (_, l) -> l.filter { cardIncluded(it, people, bcOnly) }.let { it.size to it.sumOf { t -> t.amount } } } }
            shown.take(showN).forEach { t ->
                // 날짜별 묶음 머리줄
                val d = t.ts.toLocalDate()
                if (d != lastDay) {
                    lastDay = d
                    val (n, sum) = dayTotals[d] ?: (0 to 0L)
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp)) {
                        Text("${d.monthValue}월 ${d.dayOfMonth}일(${"월화수목금토일"[d.dayOfWeek.value - 1]})", fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text("${n}건 · ${wonL(sum)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f))
                    }
                    HorizontalDivider()
                }
                val inc = cardIncluded(t, people, bcOnly)
                val who = matchPerson(t, people).let { if (it >= 0) people[it].name else if (inc) "미지정" else "합산 제외" }
                Row(Modifier.fillMaxWidth().clickable { editTx = t }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t.merchant.ifBlank { "(가맹점 정보 없음)" }, fontSize = 15.sp, maxLines = 1,
                            color = if (inc) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = .4f))
                        Text(listOfNotNull("${t.ts.monthValue}/${t.ts.dayOfMonth} ${t.ts.toLocalTime().hhmm()}", who,
                            t.card.ifBlank { null }, if (t.installment > 0) "${t.installment}개월" else null,
                            t.foreign.ifBlank { null }, if (t.source == "noti") "알림톡" else if (t.source == "manual") "직접" else null,
                            if (t.excluded) "제외됨" else null).joinToString(" · "),
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .55f), maxLines = 1)
                        if (t.memo.isNotBlank()) Text("📝 ${t.memo}", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary, maxLines = 2)
                        else if (t.needsMemo && inc) Text("✏️ 어디에 쓰셨나요? 눌러서 메모", fontSize = 12.sp, color = OtOrange)
                    }
                    Text((if (t.isCancel) "−" else "") + wonL(kotlin.math.abs(t.amount)), fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        color = when { !inc -> MaterialTheme.colorScheme.onSurface.copy(alpha = .4f); t.isCancel -> CancelRed; else -> MaterialTheme.colorScheme.onSurface })
                }
            }
            if (shown.size > showN) TextButton(onClick = { showN += 30 }) { Text("더 보기 (${shown.size - showN}건)") }
            }
        }

        // ── 불러오기·설정
        SCard {
            CardTitle("불러오기 · 설정")
            Text("지난 내역 채우기 (알림 접근을 켜기 전 결제)", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f))
            Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = {
                    runCatching { imageLauncher.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                }, enabled = !busy) { Text("캡처 불러오기") }
                OutlinedButton(onClick = { pasting = true }, enabled = !busy) { Text("문자 붙여넣기") }
                OutlinedButton(onClick = {
                    runCatching { fileLauncher.launch(arrayOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                        "application/vnd.ms-excel", "text/csv", "text/comma-separated-values", "text/plain", "text/html", "*/*")) }
                }, enabled = !busy) { Text("이용내역 파일") }
                OutlinedButton(onClick = { adding = true }) { Text("직접 추가") }
            }
            Text("· 카드 모양 승인 문자(RCS)처럼 공유가 안 되면: 문자 화면을 캡처 → [캡처 불러오기] (여러 장 가능, 한 장에 여러 건도 OK). 갤러리에서 캡처를 [공유] → '카드 사용액에 추가'도 돼요\n" +
                "· 일반 문자는 길게 눌러 [공유] → '카드 사용액에 추가'\n" +
                "· BC카드 홈페이지/페이북의 이용내역을 엑셀(xlsx·xls)·CSV로 받아 [이용내역 파일]로 불러오면 한 번에 채워져요\n" +
                "· 이미 있는 결제는 다시 넣어도 1건으로 셉니다",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .55f), modifier = Modifier.padding(top = 6.dp))
            msg?.let { Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp)) }
            SwitchRow("BC카드만 합산", bcOnly) { repo.cardBcOnly = it; refresh() }
            var kw by remember(version) { mutableStateOf(repo.cardKeywords.joinToString(", ")) }
            Field("BC 구분 단어 (쉼표로)", kw, { kw = it; repo.cardKeywords = it.split(",").map { s -> s.trim() }.filter { s -> s.isNotEmpty() }; tick++ },
                hint = "문자에 이 단어가 있으면 BC카드로 봐요. 등록한 카드 끝자리·번호는 항상 합산")
            Text("큰 위젯 맨 아랫줄에 이 기간 사용액을 보여줄 수 있어요 (설정 > 위젯).", fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = .55f))
        }
        Spacer(Modifier.height(24.dp))
    }

    if (editPeople) PeopleDialog(people, onDismiss = { editPeople = false }) { repo.cardPeople = it; editPeople = false; refresh() }
    editTx?.let { t -> TxDialog(t, people, onDismiss = { editTx = null },
        onSave = { nt, alwaysCard ->
            repo.updateCardTx(nt)
            if (alwaysCard && nt.person >= 0 && nt.card.isNotBlank()) {
                repo.cardPeople = people.mapIndexed { i, p -> if (i == nt.person && p.cards.none { cardEq(it, nt.card) }) p.copy(cards = p.cards + nt.card) else p }
                repo.updateCardTx(nt.copy(person = -1)) // 카드로 자동 매칭되게
            }
            editTx = null; refresh()
        },
        onDelete = { repo.deleteCardTx(t.id); editTx = null; refresh() }) }
    if (pasting) PasteDialog(onDismiss = { pasting = false }) { t -> pasting = false; runImport("붙여넣은 문자") { CardIngest.importText(ctx, t) } }
    if (adding) AddTxDialog(people, onDismiss = { adding = false }) { repo.addCardTx(it); adding = false; refresh() }
    assignCard?.let { card -> AssignCardDialog(card, people, onDismiss = { assignCard = null }) { i, newName ->
        val list = if (i < 0) people + CardPerson(newName.ifBlank { "카드 ${people.size + 1}" }, cards = listOf(card))
            else people.mapIndexed { j, p -> if (j == i) p.copy(cards = p.cards + card) else p }
        repo.cardPeople = list; assignCard = null; refresh()
    } }
}

@Composable
private fun PersonRow(name: String, sub: String, amount: Long, count: Int, ratio: Float, selected: Boolean, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                if (sub.isNotBlank()) Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .55f), maxLines = 1)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(wonL(amount), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("${count}건", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .55f))
            }
        }
        LinearProgressIndicator(progress = { ratio.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
    }
}

/** 카드 등록: 최대 5개. 카드 이름 / 문자 전화번호 / 카드 끝자리(쉼표) / 문자 속 이름(예: 홍*동) — 하나라도 맞으면 그 카드 */
@Composable
private fun PeopleDialog(init: List<CardPerson>, onDismiss: () -> Unit, onSave: (List<CardPerson>) -> Unit) {
    val ctx = LocalContext.current
    val rows = remember { mutableStateListOf<Array<String>>().apply {
        init.forEach { add(arrayOf(it.name, it.phone, it.cards.joinToString(", "), it.nameHint,
            if (it.cycleDay in 1..28) it.cycleDay.toString() else "", it.start?.toString() ?: "")) }
        if (isEmpty()) add(arrayOf("카드 1", "", "", "", "", ""))
    } }
    var ver by remember { mutableIntStateOf(0) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("카드 등록 (최대 ${CardPerson.MAX}개)") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                key(ver) {
                    rows.forEachIndexed { i, r ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${i + 1}", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            TextButton(onClick = { rows.removeAt(i); ver++ }) { Text("삭제") }
                        }
                        var a by remember { mutableStateOf(r[0]) }; var b by remember { mutableStateOf(r[1]) }
                        var c by remember { mutableStateOf(r[2]) }; var d by remember { mutableStateOf(r[3]) }
                        Field("카드 이름", a, { a = it; r[0] = it }, hint = "예: 내 BC, 아내 BC, 법인 BC")
                        Field("문자 전화번호", b, { b = it; r[1] = it }, number = true, hint = "이 카드 승인 문자를 받는(전달해 주는) 폰 번호")
                        Field("카드 끝자리", c, { c = it; r[2] = it }, hint = "문자 속 (1234) 또는 1*2* 그대로 · 쉼표로 여러 개")
                        Field("문자 속 이름 (선택)", d, { d = it; r[3] = it }, hint = "예: 홍*동 — 끝자리·번호가 없을 때만 사용")
                        // 카드별 합산 시작: 이용기간 시작일(매월 n일) 또는 직접 시작일. 둘 다 비우면 공통 기간
                        var cy by remember { mutableStateOf(r[4]) }; var st by remember { mutableStateOf(r[5]) }
                        Field("이용기간 시작일 (매월 며칠)", cy, { v -> cy = v.filter { ch -> ch.isDigit() }.take(2); r[4] = cy }, number = true,
                            hint = "카드 명세서 '이용기간' 시작일 (1~28). 비우면 공통 기간")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(onClick = {
                                pickDate(ctx, st.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: LocalDate.now().withDayOfMonth(1)) { dd -> st = dd.toString(); r[5] = st }
                            }) { Text(if (st.isEmpty()) "직접 시작일 지정" else "시작 ${st}") }
                            if (st.isNotEmpty()) TextButton(onClick = { st = ""; r[5] = "" }) { Text("지우기") }
                        }
                        if (st.isNotEmpty()) Text("직접 시작일이 있으면 이용기간보다 우선해서 ${st} ~ 오늘을 합산해요", fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = .55f))
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    }
                }
                if (rows.size < CardPerson.MAX) TextButton(onClick = { rows.add(arrayOf("카드 ${rows.size + 1}", "", "", "", "", "")); ver++ }) { Text("+ 카드 추가") }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(rows.filter { it[0].isNotBlank() }.map { r ->
                    CardPerson(r[0].trim(), r[1].trim(), r[2].split(",", " ").map { it.trim() }.filter { it.isNotEmpty() }, r[3].trim(),
                        r[4].toIntOrNull()?.takeIf { it in 1..28 } ?: 0, r[5].takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() })
                })
            }) { Text("저장") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } })
}

/** 내역 수정: 금액(해외 결제 원화), 가맹점, 사람 지정, 합산 제외, 삭제 */
@Composable
private fun TxDialog(t: CardTx, people: List<CardPerson>, onDismiss: () -> Unit, onSave: (CardTx, Boolean) -> Unit, onDelete: () -> Unit) {
    var amt by remember { mutableStateOf(kotlin.math.abs(t.amount).toString()) }
    var merchant by remember { mutableStateOf(t.merchant) }
    var memo by remember { mutableStateOf(t.memo) }
    var person by remember { mutableIntStateOf(t.person) }
    var excluded by remember { mutableStateOf(t.excluded) }
    var always by remember { mutableStateOf(t.card.isNotBlank()) }
    var confirmDel by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text("${t.ts.monthValue}/${t.ts.dayOfMonth} ${t.ts.toLocalTime().hhmm()} " + if (t.isCancel) "취소" else "승인") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Field(if (t.foreign.isNotBlank()) "원화 금액 (${t.foreign})" else "금액(원)", amt, { amt = it.filter { c -> c.isDigit() } }, number = true)
                Field("가맹점", merchant, { merchant = it })
                // 메모: 나중에 "이거 어디에 썼더라?" 할 때 (2만원 이상은 맨 눈에 띄게)
                OutlinedTextField(memo, { memo = it.take(100) }, Modifier.fillMaxWidth().padding(top = 4.dp),
                    label = { Text(if (t.needsMemo) "📝 어디에 쓰셨나요? (2만원 이상)" else "📝 메모 (선택)") }, maxLines = 3)
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("식비", "회식", "거래처", "주유", "사무용품", "택배", "생활용품", "병원", "선물").forEach { w ->
                        AssistChip(onClick = { memo = if (memo.isBlank()) w else "$memo, $w" }, label = { Text(w, fontSize = 12.sp) })
                    }
                }
                Text("어느 카드?", fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(person == -1, { person = -1 }, label = { Text("자동") })
                    people.forEachIndexed { i, p -> FilterChip(person == i, { person = i }, label = { Text(p.name) }) }
                }
                if (person >= 0 && t.card.isNotBlank()) SwitchRow("끝자리 ${t.card}는 항상 이 카드로", always) { always = it }
                SwitchRow("합산에서 제외", excluded) { excluded = it }
                if (t.raw.isNotBlank()) Text(t.raw, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .5f),
                    modifier = Modifier.padding(top = 8.dp))
                TextButton(onClick = { if (confirmDel) onDelete() else confirmDel = true }, contentPadding = PaddingValues(0.dp)) {
                    Text(if (confirmDel) "한 번 더 누르면 삭제돼요" else "이 내역 삭제", color = CancelRed)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val v = amt.toLongOrNull() ?: kotlin.math.abs(t.amount)
                onSave(t.copy(amount = if (t.isCancel) -v else v, merchant = merchant.trim(), person = person, excluded = excluded, memo = memo.trim()), always && person >= 0)
            }) { Text("저장") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("닫기") } })
}

/** 직접 추가 (문자가 안 온 결제, 현금처럼 넣고 싶은 것) */
@Composable
private fun AddTxDialog(people: List<CardPerson>, onDismiss: () -> Unit, onAdd: (CardTx) -> Unit) {
    val ctx = LocalContext.current
    var date by remember { mutableStateOf(LocalDate.now()) }
    var time by remember { mutableStateOf(LocalTime.now().withSecond(0).withNano(0)) }
    var amt by remember { mutableStateOf("") }
    var merchant by remember { mutableStateOf("") }
    var person by remember { mutableIntStateOf(if (people.isNotEmpty()) 0 else -1) }
    var cancel by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("직접 추가") },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pickDate(ctx, date) { date = it } }, Modifier.weight(1f)) { Text("${date.monthValue}/${date.dayOfMonth}") }
                    OutlinedButton(onClick = { pickTime(ctx, time) { time = it } }, Modifier.weight(1f)) { Text(time.hhmm()) }
                }
                Field("금액(원)", amt, { amt = it.filter { c -> c.isDigit() } }, number = true)
                Field("가맹점·메모", merchant, { merchant = it })
                if (people.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    people.forEachIndexed { i, p -> FilterChip(person == i, { person = i }, label = { Text(p.name) }) }
                }
                SwitchRow("취소(환불)로 넣기", cancel) { cancel = it }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val v = amt.toLongOrNull() ?: return@TextButton
                onAdd(CardTx(ts = LocalDateTime.of(date, time), amount = if (cancel) -v else v, merchant = merchant.trim(),
                    isBc = true, source = "manual", raw = "직접 추가 ${System.currentTimeMillis()}", person = person))
            }, enabled = (amt.toLongOrNull() ?: 0) > 0) { Text("추가") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } })
}

/** 다른 카드 끝자리를 등록 카드에 연결 */
@Composable
private fun AssignCardDialog(card: String, people: List<CardPerson>, onDismiss: () -> Unit, onPick: (Int, String) -> Unit) {
    var newName by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("끝자리 $card 를 어느 카드로 합산할까요?") },
        text = {
            Column {
                people.forEachIndexed { i, p -> TextButton(onClick = { onPick(i, "") }) { Text(p.name) } }
                if (people.size < CardPerson.MAX) {
                    Field("새 카드 이름", newName, { newName = it })
                    TextButton(onClick = { onPick(-1, newName) }) { Text("새 카드로 등록") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("닫기") } })
}

/** 공유로 들어온 글을 카드 탭에 넘기는 통로 */
object CardShare {
    @Volatile private var pending: String? = null
    @Volatile private var images: List<android.net.Uri>? = null
    fun put(t: String) { pending = t }
    fun take(): String? = pending.also { pending = null }
    fun putImages(l: List<android.net.Uri>) { images = l }
    fun takeImages(): List<android.net.Uri>? = images.also { images = null }
    /** 알림 '눌러서 메모'로 들어온 결제 id */
    @Volatile var memoTx: Long = -1L
}

/** 승인 문자 여러 개를 한꺼번에 붙여넣기 */
@Composable
private fun PasteDialog(onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var t by remember { mutableStateOf("") }
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    AlertDialog(onDismissRequest = onDismiss, title = { Text("승인 문자 붙여넣기") },
        text = {
            Column {
                Text("문자앱에서 승인 문자를 복사해 붙여넣으세요. 여러 개를 한꺼번에 넣어도 하나씩 나눠서 읽어요.", fontSize = 13.sp)
                TextButton(onClick = { clip.getText()?.text?.let { t = if (t.isBlank()) it else t + "\n\n" + it } }, contentPadding = PaddingValues(0.dp)) { Text("클립보드에서 붙여넣기") }
                OutlinedTextField(t, { t = it }, Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 280.dp), placeholder = { Text("[Web발신]\nBC카드(1234)승인\n…") })
            }
        },
        confirmButton = { TextButton(onClick = { onOk(t) }, enabled = t.isNotBlank()) { Text("가져오기") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } })
}

/** 이용기간 시작일: [−] [📅 매월 14일] [+] — 가운데를 누르면 달력에서 날짜를 골라 그 '일'로 설정 */
@Composable
private fun CycleRow(day: Int, onDay: (Int) -> Unit) {
    val ctx = LocalContext.current
    val d = day.coerceIn(1, 28)
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("이용기간 시작", fontSize = 14.sp, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = { onDay(if (d <= 1) 28 else d - 1) }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("−") }
        OutlinedButton(onClick = {
            val today = LocalDate.now()
            pickDate(ctx, today.withDayOfMonth(d)) { picked -> onDay(picked.dayOfMonth.coerceIn(1, 28)) }
        }, Modifier.padding(horizontal = 6.dp)) { Text("📅 매월 ${d}일", fontWeight = FontWeight.Bold) }
        OutlinedButton(onClick = { onDay(d % 28 + 1) }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("+") }
    }
}
