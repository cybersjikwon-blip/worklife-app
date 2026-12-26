package kr.worklife.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kr.worklife.R
import kr.worklife.bg.*
import kr.worklife.data.Repo
import java.time.YearMonth

class MainActivity : ComponentActivity() {
    /** 데이터가 바뀌면 +1 → 화면 전체 다시 읽기 */
    val version = mutableIntStateOf(0)
    /** 현재 탭 — 실행·재실행 시 항상 홈(0) */
    val tab = mutableIntStateOf(0)
    private val ready = mutableStateOf(false)
    private var stoppedAt = 0L
    private var forcedTabAt = 0L // 알림·공유로 특정 탭을 열 때 (다시 시작될 때 홈으로 돌리지 않게)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Notif.init(this)
        tab.intValue = 0
        handleShare(intent)
        handleOpen(intent)
        setContent {
            WorkTheme {
                if (!ready.value) SplashScreen()
                else AppRoot(version.intValue, tab.intValue, { tab.intValue = it }) { version.intValue++ }
            }
        }
        // 로딩 화면 약 1초: 그동안 실제 준비 작업(지난 날 정리·오늘 판정·예약)을 백그라운드에서 처리
        val t0 = System.currentTimeMillis()
        Thread {
            runCatching { prepare() }
            val wait = 1100 - (System.currentTimeMillis() - t0)
            if (wait > 0) Thread.sleep(wait)
            runOnUiThread { ready.value = true; afterReady() }
        }.start()
    }

    private fun prepare() {
        runCatching { Engine.reevaluateOnUpgrade(this, Updater.currentCode(this)) }
        Engine.settlePast(this)
        Engine.checkToday(this)
        Scheduler.scheduleAll(this)
        Geo.register(this)
        CardIngest.rebind(this) // 카드 알림 연결 다시 요청
        runCatching { TravelMode.scheduleAll(this); TravelMode.showOngoing(this) } // 여행 중이면 알림 바로가기 유지
        runCatching { Cloud.autoBackup(this) } // 로그인돼 있으면 하루 1번 서버 백업
        runCatching { Voice.warmUp(this) } // 퇴근 음성 켜져 있으면 TTS 미리 데우기 (알림음으로 빠지지 않게)
    }

    private fun afterReady() {
        runCatching { Scheduler.ensure(this) }
        runCatching { Updater.autoCheck(this, notify = false) { runOnUiThread { version.intValue++ } } }
        runCatching { Widgets.updateAll(this) }
        // 앱을 열면 감시 중인 시간이면 즉시 위치 1회 확인 → 홈에 바로 반영
        runCatching { Tracker.oneShot(this) { runOnUiThread { version.intValue++ } } }
        version.intValue++
    }

    override fun onResume() {
        super.onResume()
        if (ready.value) sync()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        tab.intValue = 0 // 아이콘·알림으로 다시 열면 홈
        handleShare(intent)
        handleOpen(intent)
    }

    /** 알림에서 '눌러서 메모' → 카드 탭 + 그 결제 메모 창 */
    private fun handleOpen(i: Intent?) {
        val t = i?.getIntExtra("openTab", -1) ?: -1
        if (t < 0) return
        CardShare.memoTx = i?.getLongExtra("memoTx", -1L) ?: -1L
        i?.getStringExtra("openApp")?.let { TravelNav.pendingApp.value = it }
        i?.getStringExtra("travelAction")?.let { TravelNav.action = it }
        tab.intValue = t; forcedTabAt = System.currentTimeMillis()
        version.intValue++
    }

    /** 문자앱 [공유] → 카드 탭으로 */
    @Suppress("DEPRECATION")
    private fun handleShare(i: Intent?) {
        if (i == null || (i.action != Intent.ACTION_SEND && i.action != Intent.ACTION_SEND_MULTIPLE)) return
        val imgs = mutableListOf<android.net.Uri>()
        if (i.type?.startsWith("image/") == true) {
            runCatching { (i.getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) as? android.net.Uri)?.let { imgs += it } }
            runCatching { i.getParcelableArrayListExtra<android.os.Parcelable>(Intent.EXTRA_STREAM)?.forEach { (it as? android.net.Uri)?.let { u -> imgs += u } } }
            if (imgs.isEmpty()) runCatching { i.clipData?.let { c -> for (k in 0 until c.itemCount) c.getItemAt(k).uri?.let { imgs += it } } }
        }
        val t = i.getStringExtra(Intent.EXTRA_TEXT)
        if (imgs.isEmpty() && t.isNullOrBlank()) return
        if (imgs.isNotEmpty()) CardShare.putImages(imgs) else CardShare.put(t!!)
        tab.intValue = 3; forcedTabAt = System.currentTimeMillis()
        version.intValue++
    }

    override fun onStop() {
        super.onStop()
        runCatching { Widgets.updateAll(this) }
        stoppedAt = System.currentTimeMillis()
    }

    override fun onRestart() {
        super.onRestart()
        // 1분 이상 다른 앱에 있다가 돌아오면 홈 (권한 설정 화면 잠깐 다녀온 건 유지)
        if (System.currentTimeMillis() - stoppedAt > 60_000 && System.currentTimeMillis() - forcedTabAt > 3_000) tab.intValue = 0
    }

    /** 앱이 보일 때마다: 지난 날 마감 → 오늘 판정 → 알람·지오펜스 재등록 → 필요하면 감지 시작 */
    fun sync() {
        runCatching { prepare() }
        afterReady()
    }
}

@Composable
fun SplashScreen() {
    var go by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { go = true }
    val scale by animateFloatAsState(if (go) 1f else 0.7f, tween(600, easing = FastOutSlowInEasing), label = "s")
    val fade by animateFloatAsState(if (go) 1f else 0f, tween(500), label = "a")
    val prog by animateFloatAsState(if (go) 1f else 0f, tween(1000, easing = FastOutSlowInEasing), label = "p")
    Box(Modifier.fillMaxSize().background(Color(0xFF3E91FF))) {
        Column(Modifier.align(Alignment.Center).alpha(fade), horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(R.drawable.ic_launcher_fg), contentDescription = null, modifier = Modifier.size(160.dp).scale(scale))
            Text("슬기로운 직장생활", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text("오늘도 수고 많으셨습니다", color = Color.White.copy(alpha = .8f), fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp))
        }
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 72.dp).width(180.dp).height(6.dp)
            .clip(RoundedCornerShape(3.dp)).background(Color.White.copy(alpha = .25f))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(prog).clip(RoundedCornerShape(3.dp)).background(Color.White))
        }
    }
}

@Composable
fun AppRoot(version: Int, tab: Int, setTab: (Int) -> Unit, bump: () -> Unit) {
    var month by remember { mutableStateOf(YearMonth.now()) }
    var openApp by remember { mutableStateOf<String?>(null) } // '앱' 탭에서 열린 미니앱
    // 알림(여행 [기록]/[경비]/[사진])에서 미니앱 바로 열기
    val pendingApp = TravelNav.pendingApp.value
    LaunchedEffect(pendingApp) { if (pendingApp != null) { openApp = pendingApp; TravelNav.pendingApp.value = null } }
    val tabs = listOf("홈" to Icons.Filled.Home, "근무기록" to Icons.Filled.DateRange,
        "급여" to Icons.Filled.List, "카드" to Icons.Filled.ShoppingCart, "앱" to Icons.Filled.Star, "설정" to Icons.Filled.Settings)
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val showCard = remember(version) { Repo.get(ctx).showCardTab }
    // 카드 탭을 끈 상태에서 그 탭에 있으면 홈으로 돌리기
    LaunchedEffect(showCard, tab) { if (!showCard && tab == 3) setTab(0) }
    // 뒤로가기 상태: 홈에서 한 번 누르면 '대기', 대기 중 한 번 더 누르면 종료 (메시지 없음)
    var armed by remember { mutableStateOf(false) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                tabs.forEachIndexed { i, (label, icon) ->
                    // 카드 탭(index 3)은 설정에서 끄면 숨김 (인덱스는 그대로 유지)
                    if (i == 3 && !showCard) return@forEachIndexed
                    NavigationBarItem(selected = tab == i, onClick = { armed = false; setTab(i) },
                        icon = { Icon(icon, label) }, label = { Text(label, fontSize = 11.sp, maxLines = 1) })
                }
            }
        },
    ) { pad ->
        val m = Modifier.padding(pad)
        when (tab) {
            0 -> HomeScreen(version, bump, m, goSettings = { armed = false; setTab(5) }, goRecords = { armed = false; setTab(1) },
                goFun = { armed = false; openApp = "lunch"; setTab(4) }, goPay = { armed = false; setTab(2) }, goCard = { armed = false; setTab(3) })
            1 -> RecordsScreen(version, bump, month, { month = it }, m)
            2 -> PayScreen(version, bump, month, { month = it }, m)
            3 -> CardScreen(version, bump, m)
            4 -> AppsScreen(m, openApp) { openApp = it }
            else -> SettingsScreen(version, bump, m)
        }
    }
    UpdateDialogHost(bump)

    // 뒤로가기: 다른 메뉴에서는 1번 → 홈, 홈에서는 안내 후 2초 안에 한 번 더 → 종료
    val act = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    // 홈에서 뒤로 1번 → 안내 표시, 2초 안에 한 번 더 → 종료 (스마트스토어 앱처럼)
    var armedAt by remember { mutableLongStateOf(0L) }
    var toast by remember { mutableStateOf<android.widget.Toast?>(null) }
    BackHandler(enabled = true) {
        val nowMs = System.currentTimeMillis()
        when {
            tab == 4 && openApp != null -> { if (AppBack.handler?.invoke() != true) openApp = null } // 미니앱 안쪽 → 미니앱 → 앱 목록
            armed && nowMs - armedAt <= 2000 && tab == 0 -> { toast?.cancel(); act?.finish() }
            else -> {
                if (tab != 0) setTab(0) // 다른 메뉴 → 홈으로 가면서 안내 (2초 안에 한 번 더 누르면 종료)
                armed = true; armedAt = nowMs
                toast?.cancel()
                toast = act?.let { android.widget.Toast.makeText(it, "'뒤로' 버튼을 한번 더 누르시면 종료됩니다.", android.widget.Toast.LENGTH_SHORT) }
                toast?.show()
            }
        }
    }
}
