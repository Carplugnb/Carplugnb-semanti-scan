package dev.semanti.scan.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.AddAPhoto
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

/** 사진으로 묻기 단추: 카메라 앱으로 찍거나 앨범에서 고르고, 작게 줄여서 넘겨요. 찍은 원본은 임시 폴더에 한 장만 두고 다음에 덮어써요 */
@Composable
fun rememberPhotoAsk(onPhoto: (ByteArray) -> Unit): @Composable () -> Unit {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val file = remember { File(ctx.cacheDir, "exports").apply { mkdirs() }.resolve("ask.jpg") }; var asked by rememberSaveable { mutableStateOf(false) }
    fun use(u: Uri) = scope.launch { val j = withContext(Dispatchers.IO) { runCatching { shrink(ctx, u) }.getOrNull() }; if (j == null) Ui.snack("사진을 열지 못했어요") else onPhoto(j) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok && asked) use(Uri.fromFile(file)); asked = false }
    val album = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> u?.let { use(it) } }
    return { var open by remember { mutableStateOf(false) }
        Box {
            IconButton(onClick = { open = true }) { Icon(Icons.Outlined.AddAPhoto, "사진으로 묻기") }
            DropdownMenu(open, { open = false }) {
                DropdownMenuItem({ Text("사진 찍기") }, { open = false; asked = true; runCatching { camera.launch(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)) }.onFailure { asked = false; Ui.snack("카메라 앱을 열지 못했어요") } }, leadingIcon = { Icon(Icons.Outlined.PhotoCamera, null) })
                DropdownMenuItem({ Text("앨범에서 고르기") }, { open = false; runCatching { album.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }.onFailure { Ui.snack("앨범을 열지 못했어요") } }, leadingIcon = { Icon(Icons.Outlined.PhotoLibrary, null) })
            }
        } }
}

/** 긴 쪽 1024 로 줄인 JPEG. 찍은 방향을 바로잡고, 위치 같은 사진 정보는 남기지 않아요 */
fun shrink(ctx: Context, u: Uri, max: Int = 1024): ByteArray {
    fun open() = ctx.contentResolver.openInputStream(u) ?: error("열 수 없음")
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; open().use { BitmapFactory.decodeStream(it, null, o) }
    var s = 1; while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= max) s *= 2
    var b = open().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) } ?: error("사진이 아님")
    val turn = runCatching { open().use { android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) } }.getOrDefault(1).let { when (it) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f } }
    val k = minOf(1f, max.toFloat() / maxOf(b.width, b.height)); if (k < 1f || turn != 0f) b = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postScale(k, k); postRotate(turn) }, true)
    return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
}

@Composable
fun PhotoThumb(jpeg: ByteArray, modifier: Modifier = Modifier) {
    val b = remember(jpeg) { runCatching { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.asImageBitmap() }.getOrNull() } ?: return
    Image(b, "물어본 사진", modifier.widthIn(max = 240.dp).heightIn(max = 200.dp).clip(MaterialTheme.shapes.medium))
}
