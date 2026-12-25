package dev.semanti.scan.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import kotlinx.coroutines.flow.MutableStateFlow

/** 처음 켰을 때 한 번 보여 주는 안내. 권한은 이걸 읽은 다음에 물어봐요 */
object FirstNotice {
    /** 안내가 크게 바뀌면 올려요(이미 본 사람에게도 한 번 더 보여요) */
    private const val EDITION = "1"
    val seen = MutableStateFlow(false)
    fun load() { seen.value = AppGraph.settings.noticeSeen == EDITION }
    fun done() { AppGraph.settings.noticeSeen = EDITION; seen.value = true }

    /** 이 안드로이드가 실제로 묻는 권한만 적어요 */
    private val asks = listOfNotNull(
        if (Build.VERSION.SDK_INT >= 31) "주변 기기: 블루투스 진단기를 찾고 연결해요" else "위치: 블루투스 LE 진단기를 찾아요. 위치를 저장하지 않아요",
        if (Build.VERSION.SDK_INT >= 33) "알림: 시운전 감시와 Claude 연결이 켜져 있는 것을 알려요" else null,
        "마이크: 소리 진단과 말로 묻기. 쓸 때 물어봐요")
    internal val lines = listOf(
        "생성형 AI 가 쓴 글이 나와요" to "AI 소견과 AI 답은 생성형 인공지능이 써요. 소리로 읽어 주는 답도 그래요. 틀릴 수 있으니 부품을 바꾸기 전에 값과 부품을 직접 확인하세요.",
        "운전하면서 보지 마세요" to "달리는 동안에는 앱이 화면을 가려요. 값은 계속 읽고, 멈추면 다시 보여요.",
        "24V 차에는 24V 용 진단기만 꽂으세요" to "대형 트럭, 버스, 건설기계에 12V 진단기를 꽂으면 타 버려요.",
        "차 기록은 이 기기에만 남아요" to "차량번호, 차대번호, 진단 기록은 만든 사람에게 오지 않아요. 밖으로 나가는 때는 환경설정 › 앱 정보 › 개인정보에 모두 적어 뒀어요.",
        "기기 권한은 모두 선택이에요" to asks.joinToString("\n") + "\n허용하지 않아도 그 기능만 못 쓰고 나머지는 돼요.")
}

@Composable
fun FirstNoticeDialog(activity: MainActivity) {
    val seen by FirstNotice.seen.collectAsStateWithLifecycle(); if (seen) return
    AlertDialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false), title = { Text("시작하기 전에") },
        text = { val more = rememberScrollState(); Column { Column(Modifier.weight(1f, fill = false).verticalScroll(more), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            FirstNotice.lines.forEach { (t, d) -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface); Text(d, style = MaterialTheme.typography.bodyMedium) } }
        }; if (more.canScrollForward) HorizontalDivider() } },   // 아래에 더 있으면 선으로 알려요
        confirmButton = { Button(onClick = { FirstNotice.done(); if (Ui.mode.value != null) activity.askPermissions() }) { Text("확인했어요") } })
}

/** 정비지침서 사이트를 AI 에게 처음 보여 주기 전에 한 번: 누구의 글이고 어디로 가는지 */
@Composable
fun ManualAiAsk(onClose: () -> Unit, onYes: () -> Unit) = AlertDialog(onDismissRequest = onClose, title = { Text("이 사이트를 AI 에게 보여 줄까요?") },
    text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("정비지침서는 제조사의 저작물이에요. 현대·기아 사이트의 약관은 개인 학습이 아닌 용도로 쓰거나, 허락 없이 복제하거나 다른 사람에게 주는 것을 막고 있어요. 영업에 쓰려면 제조사의 허락을 먼저 받으세요.")
        Text("Claude 를 쓰면 지금 화면의 글이 Anthropic(미국)으로 가요. 기기 안 AI 는 이 기기 안에서만 읽어요. 앱은 읽은 글을 저장하지 않아요.")
    } }, confirmButton = { Button(onClick = onYes) { Text("확인했어요, 보여 주기") } }, dismissButton = { TextButton(onClick = onClose) { Text("취소") } })

/** 개인정보: 어디에 남고 언제 밖으로 나가는지. 나가는 곳을 더하면 여기도 고쳐요 */
@Composable
fun PrivacyPage() {
    TableHead { HeadCell("이 기기에만 남는 것", Modifier.weight(1f)) }
    listOf("차량 기록" to "차량번호, 차대번호, 주행거리, 메모, 그 차의 평소 센서값",
        "진단과 정비 기록" to "고장코드 검색, AI 진단, 정비 기록, 시운전 감시, 센서 녹화",
        "소리와 진동" to "분석한 숫자만 남겨요. 녹음한 소리는 저장하지 않아요",
        "넣은 PDF" to "기기 안에서만 찾아요",
        "현장 기록" to "차와 주고받은 통신이에요. '기록 보내기'로 직접 보낼 때만 나가고, 그때도 차대번호 뒤 6자리는 가려요",
        "테슬라 읽기 전용 열쇠" to "이 기기의 보안 저장소로 잠가 둬요. 차에 등록한 열쇠는 차 화면의 '제어 › 잠금'에서 지워야 완전히 끊겨요",
        "API 키와 연결 비밀값" to "이 기기의 앱 저장소에만 있어요").forEachIndexed { i, (k, v) -> Fact(i, k, v) }
    Note("각 화면에서 골라 지울 수 있고, 앱을 지우면 모두 지워져요. 구글 백업에도 올리지 않아요. 만든 사람에게는 아무것도 오지 않고, 광고와 이용 통계도 없어요.")
    TableHead { HeadCell("밖으로 나가는 때", Modifier.weight(1f)) }
    listOf("Claude API 에 물을 때" to "질문, 고른 사진, 차에서 읽은 값, 차종과 연식, 차대번호 앞 11자리가 Anthropic(미국)으로 가요",
        "Claude 앱과 이어 둔 동안" to "Claude 가 시킨 일의 결과와 연결 상태가 내 Cloudflare 계정을 거쳐 Anthropic(미국)으로 가요",
        "집 컴퓨터 AI 에 물을 때" to "질문, 사진, 읽은 값이 적어 넣은 주소의 컴퓨터로 가요",
        "말로 물을 때" to "기기 안에서 못 알아듣는 기기는 말소리가 그 기기의 음성 서비스(보통 구글)로 가요. 처음에 한 번 물어봐요",
        "차대번호로 차종을 찾을 때" to "차대번호 앞 11자리가 미국 도로교통안전국(NHTSA)으로 가요",
        "리콜과 회보를 볼 때" to "차종과 연식, 고장코드가 여는 사이트로 가요",
        "자료를 받을 때" to "확장 센서 자료는 고른 차종 이름이 GitHub 로, AI 모델은 고른 모델 이름이 Hugging Face 로 가요",
        "새 버전을 확인할 때" to "하루 한 번 GitHub 에 물어봐요. 환경설정 › 업데이트에서 끌 수 있어요",
        "정비지침서 사이트를 열 때" to "그 사이트에 직접 넣은 것이 그 사이트로 가요").forEachIndexed { i, (k, v) -> Fact(i, k, v) }
    Note("AI 로 보내는 글에서는 차대번호 뒤 6자리, 차량번호, 전화번호, 이메일을 가려요. 사진은 가리지 않으니 번호판과 얼굴이 안 나오게 찍으세요. 접속한 곳은 이 기기의 인터넷 주소(IP)를 볼 수 있고, 받은 것을 얼마나 두는지는 그곳의 방침을 따라요.")
    Note("정비소에서 쓰면 손님의 차량번호와 차대번호는 그 정비소가 맡은 개인정보예요. 필요 없어지면 차량 기록에서 지우세요.")
}

@Composable
private fun Fact(i: Int, k: String, v: String) = TableRow(i, minHeight = 56.dp) { Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
    Text(k, style = MaterialTheme.typography.bodyLarge); Text(v, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
