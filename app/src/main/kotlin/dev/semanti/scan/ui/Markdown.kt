package dev.semanti.scan.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

/**
 * AI 답의 마크다운을 그대로 보여 주지 않고 글꼴로 바꿔요: **굵게**, *기울임*, `코드`, # 제목, - · 1. 목록, --- 줄.
 * 표·링크 같은 건 글자 그대로 둬요.
 */
@Composable
fun Markdown(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
    val code = MaterialTheme.colorScheme.surfaceVariant
    val blocks = remember(text) { MdParse.blocks(text) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { b ->
            when (b) {
                is MdParse.Block.Heading -> Text(MdParse.inline(b.text, code), style = if (b.level <= 2) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold, color = color, modifier = Modifier.padding(top = 4.dp))
                is MdParse.Block.Item -> Row(Modifier.padding(start = (b.indent * 16).dp)) {
                    Text(b.marker, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(if (b.marker.length > 2) 28.dp else 18.dp))
                    Text(MdParse.inline(b.text, code), style = MaterialTheme.typography.bodyLarge, color = color)
                }
                is MdParse.Block.Para -> Text(MdParse.inline(b.text, code), style = MaterialTheme.typography.bodyLarge, color = color)
                MdParse.Block.Rule -> HorizontalDivider(Modifier.padding(vertical = 2.dp))
            }
        }
    }
}

object MdParse {
    sealed interface Block {
        data class Heading(val level: Int, val text: String) : Block
        data class Item(val marker: String, val text: String, val indent: Int) : Block
        data class Para(val text: String) : Block
        data object Rule : Block
    }

    fun blocks(src: String): List<Block> {
        val out = ArrayList<Block>(); val para = StringBuilder()
        fun flush() { if (para.isNotBlank()) out += Block.Para(para.toString().trim()); para.clear() }
        src.replace("\r", "").lines().forEach { raw ->
            val line = raw.trimEnd(); val t = line.trimStart(); val indent = (line.length - t.length) / 2
            when {
                t.isEmpty() -> flush()
                Regex("^(-{3,}|\\*{3,}|_{3,})$").matches(t) -> { flush(); out += Block.Rule }
                t.startsWith("#") -> { flush(); val lv = t.takeWhile { it == '#' }.length; out += Block.Heading(lv, t.drop(lv).trim()) }
                Regex("^[-*•]\\s+").containsMatchIn(t) -> { flush(); out += Block.Item("•", t.replaceFirst(Regex("^[-*•]\\s+"), ""), indent.coerceAtMost(3)) }
                Regex("^\\d{1,2}[.)]\\s+").containsMatchIn(t) -> { flush(); val n = t.takeWhile { it.isDigit() }; out += Block.Item("$n.", t.replaceFirst(Regex("^\\d{1,2}[.)]\\s+"), ""), indent.coerceAtMost(3)) }
                else -> { if (para.isNotEmpty()) para.append('\n'); para.append(t) }
            }
        }
        flush(); return out
    }

    /** 한 줄 안의 **굵게** · *기울임* · `코드` */
    fun inline(s: String, codeBg: Color = Color.Unspecified): AnnotatedString = buildAnnotatedString {
        var i = 0
        while (i < s.length) {
            when {
                s.startsWith("**", i) || s.startsWith("__", i) -> {
                    val mark = s.substring(i, i + 2); val end = s.indexOf(mark, i + 2)
                    if (end > i + 2) { withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(inline(s.substring(i + 2, end), codeBg)) }; i = end + 2 } else { append(mark); i += 2 }
                }
                s[i] == '`' -> {
                    val end = s.indexOf('`', i + 1)
                    if (end > i + 1) { withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg)) { append(s.substring(i + 1, end)) }; i = end + 1 } else { append('`'); i++ }
                }
                (s[i] == '*' || s[i] == '_') && i + 1 < s.length && !s[i + 1].isWhitespace() && (i == 0 || !s[i - 1].isLetterOrDigit()) -> {
                    val end = s.indexOf(s[i], i + 1)
                    if (end > i + 1 && !s[end - 1].isWhitespace()) { withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(s.substring(i + 1, end)) }; i = end + 1 } else { append(s[i]); i++ }
                }
                else -> { append(s[i]); i++ }
            }
        }
    }
}
