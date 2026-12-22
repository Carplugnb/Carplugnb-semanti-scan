package dev.semanti.scan.ui

import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.isSpecified

/*
 * 글. 안드로이드는 한글을 아무 글자 사이에서나 끊어서 "봐 / 요." 처럼 줄이 바뀌어요.
 * 낱말 안의 글자 사이에 안 보이는 이음표(U+2060)를 넣어서 띄어 쓴 자리에서만 줄을 바꾸고, 가운뎃점이 줄 맨 앞에 오지 않게 해요.
 * 화면 읽기(TalkBack)와 자동 검사에는 원래 글을 그대로 알려 줘요. 이 패키지의 화면은 모두 이 Text 를 써요.
 */

private const val JOIN = '\u2060'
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

/** 이음표도 글자로 세어져서 자간이 두 번 들어가요. 그만큼 반으로 줄여요 */
private fun TextStyle.halfGap() = if (letterSpacing.isSpecified) copy(letterSpacing = letterSpacing / 2f) else this

@Composable
fun Text(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, fontWeight: FontWeight? = null, fontFamily: FontFamily? = null, textAlign: TextAlign? = null,
         overflow: TextOverflow = TextOverflow.Clip, maxLines: Int = Int.MAX_VALUE, style: TextStyle = LocalTextStyle.current) {
    val s = remember(text, maxLines) { if (maxLines == 1) text else glue(text) }; val same = s === text
    androidx.compose.material3.Text(s, if (same) modifier else modifier.clearAndSetSemantics { this.text = AnnotatedString(text) }, color, fontWeight = fontWeight, fontFamily = fontFamily, textAlign = textAlign,
        overflow = overflow, maxLines = maxLines, style = if (same) style else style.halfGap())
}

@Composable
fun Text(text: AnnotatedString, modifier: Modifier = Modifier, color: Color = Color.Unspecified, fontWeight: FontWeight? = null, textAlign: TextAlign? = null, overflow: TextOverflow = TextOverflow.Clip, maxLines: Int = Int.MAX_VALUE,
         style: TextStyle = LocalTextStyle.current) {
    val s = remember(text, maxLines) { if (maxLines == 1) text else glue(text) }; val same = s === text
    androidx.compose.material3.Text(s, if (same) modifier else modifier.clearAndSetSemantics { this.text = text }, color, fontWeight = fontWeight, textAlign = textAlign, overflow = overflow, maxLines = maxLines, style = if (same) style else style.halfGap())
}
