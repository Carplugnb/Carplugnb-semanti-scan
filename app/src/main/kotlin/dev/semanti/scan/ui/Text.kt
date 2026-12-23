package dev.semanti.scan.ui

import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow

/*
 * 글. 안드로이드는 한글을 아무 글자 사이에서나 끊어서 "봐 / 요." 처럼 줄이 바뀌어요.
 * 낱말 안의 글자 사이에 안 보이는 이음표를 넣어서 띄어 쓴 자리에서만 줄을 바꾸고, 가운뎃점이 줄 맨 앞에 오지 않게 해요.
 * 화면 읽기(TalkBack)와 자동 검사에는 원래 글을 그대로 알려 줘요. 이 패키지의 화면은 모두 이 Text 를 써요.
 */

// U+FEFF: U+2060 과 뜻이 같은데, 안드로이드가 글꼴에 없어도 되는 글자로 다뤄서 기기 글꼴에서도 낱말이 쪼개져 그려지지 않아요
private const val JOIN = '\uFEFF'
private fun ko(c: Char) = c in '\uAC00'..'\uD7A3'
/** i 번째 글자 뒤를 이을지. 가운뎃점과 빗금 뒤에서는 줄이 바뀌어도 돼요 */
private fun joins(s: CharSequence, i: Int): Boolean { val a = s[i]; val b = s[i + 1]; return (ko(a) || ko(b)) && !a.isWhitespace() && !b.isWhitespace() && a != '·' && a != '/' && a != ',' }
private fun StringBuilder.put(s: CharSequence, i: Int) { append(if (s[i] == ' ' && i + 1 < s.length && s[i + 1] == '·') '\u00A0' else s[i]); if (i + 1 < s.length && joins(s, i)) append(JOIN) }

private fun glue(s: String): String {
    if (s.none(::ko)) return s
    val b = StringBuilder(s.length * 2); for (i in s.indices) b.put(s, i)
    return if (b.length == s.length) s else b.toString()
}

private fun glue(s: AnnotatedString): AnnotatedString {
    if (s.text.none(::ko)) return s
    val at = IntArray(s.length + 1); val b = StringBuilder(s.length * 2)
    for (i in s.text.indices) { at[i] = b.length; b.put(s.text, i) }
    at[s.length] = b.length
    return if (b.length == s.length) s else AnnotatedString(b.toString(), s.spanStyles.map { it.copy(start = at[it.start], end = at[it.end]) }, s.paragraphStyles.map { it.copy(start = at[it.start], end = at[it.end]) })
}

/** 글 적는 칸에 KoWrap 을 쓸 때 같이 써요. 화면 읽기에는 이음표 없이 적은 글을 그대로 알려 줘요 */
fun Modifier.typed(text: String) = semantics { editableText = AnnotatedString(text) }

/** 여러 줄로 적는 칸에서도 낱말 가운데서 줄이 바뀌지 않게 해요. 보이는 글에만 이음표가 들어가고 적은 글은 그대로예요 */
object KoWrap : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        if (text.text.none(::ko)) return TransformedText(text, OffsetMapping.Identity)
        val at = IntArray(text.length + 1); val b = StringBuilder(text.length * 2)
        for (i in text.text.indices) { at[i] = b.length; b.put(text.text, i) }
        at[text.length] = b.length
        return TransformedText(AnnotatedString(b.toString()), object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = at[offset]
            override fun transformedToOriginal(offset: Int) = at.binarySearch(offset).let { if (it >= 0) it else -(it + 1) }
        })
    }
}

/** 화면 검사(AuditTest)가 잘린 글과 낱말 가운데서 끊긴 줄을 찾을 때만 꽂아요. 앱에서는 늘 null */
internal var textProbe: ((String, androidx.compose.ui.text.TextLayoutResult) -> Unit)? = null
private fun probe(raw: String): ((androidx.compose.ui.text.TextLayoutResult) -> Unit)? = textProbe?.let { p -> { r -> p(raw, r) } }

@Composable
fun Text(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, fontWeight: FontWeight? = null, fontFamily: FontFamily? = null, textAlign: TextAlign? = null,
         overflow: TextOverflow = TextOverflow.Clip, maxLines: Int = Int.MAX_VALUE, style: TextStyle = LocalTextStyle.current) {
    val s = remember(text, maxLines) { if (maxLines == 1) text else glue(text) }; val same = s === text
    androidx.compose.material3.Text(s, if (same) modifier else modifier.clearAndSetSemantics { this.text = AnnotatedString(text) }, color, fontWeight = fontWeight, fontFamily = fontFamily, textAlign = textAlign,
        overflow = overflow, maxLines = maxLines, onTextLayout = probe(text), style = style)
}

@Composable
fun Text(text: AnnotatedString, modifier: Modifier = Modifier, color: Color = Color.Unspecified, fontWeight: FontWeight? = null, textAlign: TextAlign? = null, overflow: TextOverflow = TextOverflow.Clip, maxLines: Int = Int.MAX_VALUE,
         style: TextStyle = LocalTextStyle.current) {
    val s = remember(text, maxLines) { if (maxLines == 1) text else glue(text) }; val same = s === text
    androidx.compose.material3.Text(s, if (same) modifier else modifier.clearAndSetSemantics { this.text = text }, color, fontWeight = fontWeight, textAlign = textAlign, overflow = overflow, maxLines = maxLines, onTextLayout = { r -> textProbe?.invoke(text.text, r) }, style = style)
}
