package dev.semanti.scan.ui

import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.tools.ManualBrowser
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * AI 가 정비지침서 WebView 를 다루게 하는 다리. 화면(ManualBrowserScreen)이 열려 있을 때만 붙어 있어요.
 * 페이지에 자바스크립트 다리(addJavascriptInterface)는 붙이지 않고, 앱이 evaluateJavascript 로 읽고 누르기만 해요.
 */
object ManualController : ManualBrowser {
    @Volatile var web: WebView? = null
    @Volatile var hosts: Set<String> = emptySet()
    @Volatile var loading = false
    /** 사용자가 'AI 멈추기'를 누르면 true — 다시 켤 때까지 AI 동작을 거절해요 */
    val paused = MutableStateFlow(false)
    /** 화면에 보여 줄 마지막 AI 동작(시각, 설명) */
    val lastAction = MutableStateFlow<Pair<Long, String>?>(null)
    private val main = Handler(Looper.getMainLooper())

    private fun <T> onMain(timeoutS: Long = 10, block: (WebView, (T) -> Unit) -> Unit): T {
        if (dev.semanti.scan.AppGraph.settings.manualAi != "1") throw IllegalStateException("정비지침서 사이트를 AI 가 보는 기능이 꺼져 있어요. 사용자가 정비지침서 화면에서 'AI 정리'를 한 번 눌러 허락해야 해요")
        if (paused.value) throw IllegalStateException("사용자가 AI 탐색을 멈춰 뒀어요")
        val w = web ?: openScreenAndWait()
        val out = AtomicReference<T>(); val latch = CountDownLatch(1)
        main.post { runCatching { block(w) { out.set(it); latch.countDown() } }.onFailure { latch.countDown() } }
        if (!latch.await(timeoutS, TimeUnit.SECONDS)) throw IllegalStateException("브라우저가 응답하지 않아요")
        return out.get() ?: throw IllegalStateException("브라우저 동작 실패")
    }

    /** 브라우저 화면이 닫혀 있으면 도구 탭의 정비지침서 화면을 열고 붙을 때까지 기다려요 */
    private fun openScreenAndWait(): WebView {
        main.post { ManTab.tab = 0; Ui.openTool("manualweb:0") }   // PDF·수첩 칸을 보고 있어도 사이트 칸으로
        repeat(40) { Thread.sleep(200); web?.let { waitLoaded(); return it } }
        throw IllegalStateException("정비지침서 화면을 열지 못했어요")
    }

    private fun waitLoaded() {
        Thread.sleep(400)
        val until = System.currentTimeMillis() + 15000
        while (loading && System.currentTimeMillis() < until) Thread.sleep(200)
        Thread.sleep(500)
    }

    private fun note(s: String) { lastAction.value = System.currentTimeMillis() to s }

    private fun js(code: String): String = onMain { w, done -> w.evaluateJavascript(code) { done(it ?: "null") } }

    /** evaluateJavascript 는 문자열을 JSON 문자열로 한 번 더 감싸서 돌려줘요 */
    private fun parse(raw: String): Map<String, Any?> = runCatching { Json.parse((Json.parse(raw) as? String) ?: raw).obj() }.getOrElse { mapOf("error" to "읽기 실패") }

    // 메인 문서와 같은 출처의 프레임까지 훑어서 글과 누를 수 있는 것에 번호를 붙여요
    private const val READ_JS = """(function(){
      var els=[], parts=[];
      function vis(e){var r=e.getBoundingClientRect();return r.width>0&&r.height>0;}
      function txt(e){return ((e.innerText||e.value||e.title||e.alt||e.getAttribute('aria-label')||e.placeholder||'')+'').replace(/\s+/g,' ').trim().slice(0,80);}
      function walk(doc){
        try{ parts.push((doc.body?doc.body.innerText:'')); }catch(x){}
        var q=doc.querySelectorAll('a[href],button,input,textarea,select,[onclick],[role=button],[role=link]');
        for(var i=0;i<q.length&&els.length<200;i++){var e=q[i]; if(!vis(e))continue;
          var t=(e.tagName||'').toLowerCase(), ty=(e.type||'').toLowerCase(), k='button';
          if(t=='a'||e.getAttribute('role')=='link')k='link';
          if(t=='input'&&ty=='password')k='password'; else if((t=='input'&&(ty==''||ty=='text'||ty=='search'))||t=='textarea')k='input';
          else if(t=='input'&&(ty=='hidden'||ty=='checkbox'||ty=='radio'||ty=='file'))continue;
          if(t=='select')k='select';
          var label=txt(e); if(k=='input'||k=='password'){label=(e.placeholder||e.name||e.id||e.title||'')+'';}
          if(!label&&k!='input')continue;
          window.top.__sem=window.top.__sem||[]; var id=els.length; window.top.__sem[id]=e;
          els.push({id:id,text:label,kind:k});}
        var fr=doc.querySelectorAll('iframe,frame'); for(var j=0;j<fr.length;j++){try{walk(fr[j].contentDocument);}catch(x){}}
      }
      window.top.__sem=[]; walk(document);
      var all=parts.join('\n').replace(/\n{3,}/g,'\n\n');
      return JSON.stringify({title:document.title,url:location.href,text:all.slice(0,12000),truncated:all.length>12000,elements:els});
    })()"""

    override fun read(): Map<String, Any?> { note("화면 읽는 중"); return parse(js(READ_JS)) }

    override fun open(url: String): Map<String, Any?> {
        note("여는 중: $url")
        onMain<Boolean> { w, done -> loading = true; w.loadUrl(url, KO_HEADERS); done(true) }
        waitLoaded(); return read()
    }

    override fun click(id: Int): Map<String, Any?> {
        note("누르는 중 #$id")
        js("(function(){var e=(window.top.__sem||[])[$id]; if(!e)return 'none'; e.scrollIntoView({block:'center'}); e.click(); return 'ok';})()")
        waitLoaded(); return read()
    }

    override fun type(id: Int, text: String, submit: Boolean): Map<String, Any?> {
        note("검색어 입력: $text")
        val q = Json.stringify(text)
        js("""(function(){var e=(window.top.__sem||[])[$id]; if(!e)return 'none'; e.focus(); e.value=$q;
          e.dispatchEvent(new Event('input',{bubbles:true})); e.dispatchEvent(new Event('change',{bubbles:true}));
          if($submit){ var ev={key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true};
            e.dispatchEvent(new KeyboardEvent('keydown',ev)); e.dispatchEvent(new KeyboardEvent('keypress',ev)); e.dispatchEvent(new KeyboardEvent('keyup',ev));
            if(e.form){ var b=e.form.querySelector('[type=submit],button'); if(b) b.click(); else if(e.form.requestSubmit) e.form.requestSubmit(); else e.form.submit(); } }
          return 'ok';})()""")
        waitLoaded(); return read()
    }

    override fun back(): Map<String, Any?> {
        note("뒤로")
        onMain<Boolean> { w, done -> if (w.canGoBack()) { loading = true; w.goBack() }; done(true) }
        waitLoaded(); return read()
    }

    override fun allowedHosts() = hosts
}
