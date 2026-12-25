package dev.semanti.scan

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import dev.semanti.scan.ui.MainActivity
import dev.semanti.scan.ui.Ui
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 막 깔고 처음 켰을 때. 권한을 하나도 주지 않은 채 시작해서, 다른 검사보다 먼저 돌아요 */
@RunWith(AndroidJUnit4::class)
class FirstRunTest : Hand() {
    override fun ready() { Configurator.getInstance().waitForIdleTimeout = 0; Configurator.getInstance().waitForSelectorTimeout = 0 }
    private fun system(id: String) = By.res("com.android.permissioncontroller", id)
    /** 권한 창이 뜨는 대로 눌러요. 몇 번 떴는지 */
    private fun answer(vararg ids: String): Int { var n = 0; while (true) { spot(By.res("android", "aerr_wait"), 0)?.let { hit(it) }   // 느린 에뮬레이터의 런처가 띄우는 '응답 없음' 창
        val p = ids.firstNotNullOfOrNull { spot(system(it), if (n == 0) 4000 else 900) } ?: return n; hit(p); n++; Thread.sleep(900); if (n > 6) return n } }

    /** 거절해도 데모 차량과 화면은 다 쓸 수 있고, 통신 연결에서 까닭을 알려 주고, 거기서 허용하면 바로 목록이 나와요 */
    @Test fun denyThenAllow() {
        inst.targetContext.startActivity(Intent(inst.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        // 안내를 읽기 전에는 권한을 묻지 않고, 뒤로 가기로 넘어갈 수도 없어요
        until("처음 안내", 40_000) { d.findObject(By.res("android", "aerr_wait"))?.click(); has("시작하기 전에") }; see("생성형 AI"); assertTrue("안내보다 권한을 먼저 물어요", spot(system("permission_deny_button"), 0) == null)
        d.pressBack(); Thread.sleep(700); assertTrue("뒤로 가기로 안내가 닫혀요", has("시작하기 전에")); see("기기 권한은 모두 선택"); tap("확인했어요")
        // 권한보다 쓰는 방식을 먼저 물어요
        until("쓰는 방식 고르기", 10_000) { has("어떻게 쓰실 거예요?") }; assertTrue("쓰는 방식보다 권한을 먼저 물어요", spot(system("permission_deny_button"), 0) == null); see("일반인용"); d.pressBack(); Thread.sleep(700); see("어떻게 쓰실 거예요?"); tap("전문가용")
        val asked = answer("permission_deny_button", "permission_deny_and_dont_ask_again_button"); assertTrue("처음 켤 때 권한을 묻지 않아요", asked > 0)
        until("첫 화면", 40_000) { d.findObject(By.res("android", "aerr_wait"))?.click(); has("고장코드 검색") }; see("아직 진단기를 고르지 않았어요"); key("통신 연결"); until("권한 없이 데모 차량", 30_000) { AppGraph.conn.value.connected }
        ui { Ui.openSettings("link") }; tap("블루투스"); see("블루투스 권한이 없어서"); tap("권한 허용"); assertTrue("다시 허용할 길이 없어요", answer("permission_allow_button") > 0); until("허용하면 바로 바뀌기", 8000) { !has("블루투스 권한이 없어서") }
        assertTrue("목록도 까닭도 안 보여요", has("페어링한 진단기가 없어요") || has("블루투스가 꺼져 있어요") || has("이 기기에는 블루투스가 없어요") || has("페어링한 기기")); tap("데모 차량")
        inst.targetContext.startActivity(Intent(inst.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); until("다시 켜기", 20_000) { has("통신 연결") }; assertTrue("안내가 또 떠요", !has("시작하기 전에"))
    }
}
