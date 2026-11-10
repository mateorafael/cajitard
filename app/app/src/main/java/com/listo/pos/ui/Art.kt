package com.listo.pos.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.listo.pos.data.Item
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

/** Product pictures: downsampled to ~512px JPEG in app storage, decoded off the main thread, kept in a small LRU. */
object ImageStore {
    private const val MAX = 512
    private val cache = object : LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    fun cached(path: String): ImageBitmap? = cache.get(path)
    suspend fun load(path: String): ImageBitmap? = cache.get(path) ?: withContext(Dispatchers.IO) {
        runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()?.also { cache.put(path, it) }
    }
    /** Temp file the camera writes into (FileProvider cache-path "camera"); no CAMERA permission needed with TakePicture. */
    fun cameraUri(ctx: Context): Uri {
        val f = File(ctx.cacheDir, "camera").apply { mkdirs() }.resolve("shot.jpg")
        return FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    }
    /** Copy [uri] into filesDir/img as a ≤512px JPEG, honoring EXIF rotation. Returns the stored path. */
    suspend fun save(ctx: Context, uri: Uri, id: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val cr = ctx.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            cr.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX) sample *= 2
            val raw = cr.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }!!
            val rot = runCatching { cr.openInputStream(uri)!!.use { ExifInterface(it).rotationDegrees } }.getOrDefault(0)
            val scale = MAX.toFloat() / max(raw.width, raw.height)
            val m = Matrix().apply { if (scale < 1f) postScale(scale, scale); if (rot != 0) postRotate(rot.toFloat()) }
            val bmp = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
            val dir = File(ctx.filesDir, "img").apply { mkdirs() }
            val out = dir.resolve("$id-${System.currentTimeMillis()}.jpg")
            out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            cache.put(out.path, bmp.asImageBitmap())
            out.path
        }.getOrNull()
    }
}

/** Built-in illustrated pictures (vector, drawn in code) for demo products and photo-less items. */
object Art {
    val keys = listOf("coffee", "soda", "bread", "empanada", "banana", "rice")
    val emojis = listOf("🍗", "🥤", "🍺", "🧃", "🥚", "🧀", "🍅", "🥑", "🍫", "🧴", "🧼", "💊")
    fun categoryIcon(art: String?): ImageVector = when (art) {
        "drinks" -> Icons.Rounded.LocalCafe; "food" -> Icons.Rounded.LunchDining; "grocery" -> Icons.Rounded.ShoppingBasket
        "alcohol" -> Icons.Rounded.LocalBar; "frozen" -> Icons.Rounded.AcUnit; "no_alcohol" -> Icons.Rounded.NoDrinks; "sweets" -> Icons.Rounded.Cake; "bakery" -> Icons.Rounded.BakeryDining
        "cleaning" -> Icons.Rounded.CleaningServices; "beauty" -> Icons.Rounded.Spa; "medicine" -> Icons.Rounded.MedicalServices
        "hardware" -> Icons.Rounded.Build; "clothes" -> Icons.Rounded.Checkroom; "phone" -> Icons.Rounded.PhoneAndroid; "pets" -> Icons.Rounded.Pets
        else -> Icons.Rounded.Folder
    }
    /** Icons offered when creating a tipo de producto (folder). */
    val folderArts = listOf("folder", "drinks", "food", "grocery", "alcohol", "no_alcohol", "frozen", "sweets", "bakery", "cleaning", "beauty", "medicine", "hardware", "clothes", "phone", "pets")
    fun tint(seed: String): List<Color> {
        val pal = listOf(Color(0xFF14918A) to Color(0xFF0B524C), Color(0xFF5B7CFA) to Color(0xFF3046B8), Color(0xFFF59E0B) to Color(0xFFC2570C),
            Color(0xFFA78BFA) to Color(0xFF6D28D9), Color(0xFFF472B6) to Color(0xFFBE185D), Color(0xFF34D399) to Color(0xFF047857))
        return pal[Math.floorMod(seed.hashCode(), pal.size)].toList()
    }
}

/** Picture for an item: photo → illustration → emoji → colorful first letter. */
@Composable
fun ProductPicture(item: Item?, modifier: Modifier = Modifier, name: String = item?.name ?: "") {
    val path = item?.image
    if (path != null) {
        var bmp by androidx.compose.runtime.remember(path) { androidx.compose.runtime.mutableStateOf(ImageStore.cached(path)) }
        androidx.compose.runtime.LaunchedEffect(path) { if (bmp == null) bmp = ImageStore.load(path) }
        bmp?.let { Image(it, null, modifier, contentScale = ContentScale.Crop); return }
    }
    ArtTile(item?.art, name, modifier)
}

@Composable
fun ArtTile(art: String?, name: String, modifier: Modifier = Modifier) {
    when {
        art != null && art in Art.keys -> Canvas(modifier) { drawArt(art) }
        else -> {
            val cols = remember(name) { Art.tint(name) }
            BoxWithConstraints(modifier.background(Brush.linearGradient(cols)), contentAlignment = Alignment.Center) {
                val px = with(LocalDensity.current) { (minOf(maxWidth, maxHeight) * 0.42f).toSp() }
                if (art != null) Text(art, fontSize = px)
                else Text(name.trim().take(1).uppercase().ifEmpty { "?" }, fontSize = px, fontWeight = FontWeight.Black, color = Color.White.copy(alpha = 0.95f))
            }
        }
    }
}

@Composable
fun AddPictureTile(modifier: Modifier = Modifier, icon: ImageVector = Icons.Rounded.Add) =
    Box(modifier.background(Brush.linearGradient(listOf(C.AccentSoft, Color(0xFFFFE2B8)))), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = C.Warn, modifier = Modifier.fillMaxSize(0.42f))
    }

private fun DrawScope.bg(a: Long, b: Long) = drawRect(Brush.linearGradient(listOf(Color(a), Color(b)), Offset.Zero, Offset(size.width, size.height)))
private fun DrawScope.shadowOval(cx: Float, cy: Float, w: Float, h: Float) =
    drawOval(Color.Black.copy(alpha = 0.10f), Offset(cx - w / 2, cy - h / 2), Size(w, h))

fun DrawScope.drawArt(key: String) {
    val w = size.width; val h = size.height; val s = minOf(w, h); val cx = w / 2; val cy = h / 2
    when (key) {
        "coffee" -> {
            bg(0xFFFBE3C8, 0xFFEDB98A)
            shadowOval(cx, cy + s * .30f, s * .62f, s * .10f)
            drawOval(Color(0xFFFFFFFF), Offset(cx - s * .30f, cy + s * .20f), Size(s * .60f, s * .12f))
            val cup = Path().apply {
                moveTo(cx - s * .22f, cy - s * .10f); lineTo(cx + s * .22f, cy - s * .10f)
                cubicTo(cx + s * .21f, cy + s * .12f, cx + s * .14f, cy + s * .25f, cx, cy + s * .25f)
                cubicTo(cx - s * .14f, cy + s * .25f, cx - s * .21f, cy + s * .12f, cx - s * .22f, cy - s * .10f); close()
            }
            drawCircle(Color(0xFF0F6E66), s * .085f, Offset(cx + s * .23f, cy + s * .02f), style = Stroke(s * .035f))
            drawPath(cup, Color(0xFF0F6E66))
            drawRect(Color(0xFFF2A33A), Offset(cx - s * .19f, cy + s * .02f), Size(s * .38f, s * .035f))
            drawOval(Color(0xFF0B524C), Offset(cx - s * .22f, cy - s * .14f), Size(s * .44f, s * .08f))
            drawOval(Color(0xFF7A4A2A), Offset(cx - s * .19f, cy - s * .128f), Size(s * .38f, s * .055f))
            for (i in -1..1) {
                val x = cx + i * s * .09f
                drawPath(Path().apply { moveTo(x, cy - s * .18f); cubicTo(x - s * .05f, cy - s * .24f, x + s * .05f, cy - s * .28f, x, cy - s * .36f) },
                    Color.White.copy(alpha = .85f), style = Stroke(s * .022f, cap = StrokeCap.Round))
            }
        }
        "soda" -> {
            bg(0xFFFFDCD6, 0xFFFF9C8F)
            shadowOval(cx, cy + s * .38f, s * .36f, s * .07f)
            drawRoundRect(Color(0xFFC81E3A), Offset(cx - s * .14f, cy - s * .16f), Size(s * .28f, s * .54f), CornerRadius(s * .07f))
            drawRoundRect(Color(0xFFC81E3A), Offset(cx - s * .065f, cy - s * .32f), Size(s * .13f, s * .2f), CornerRadius(s * .03f))
            drawRoundRect(Color(0xFF22303C), Offset(cx - s * .075f, cy - s * .37f), Size(s * .15f, s * .06f), CornerRadius(s * .015f))
            drawRect(Color.White, Offset(cx - s * .14f, cy + s * .02f), Size(s * .28f, s * .14f))
            drawPath(Path().apply { moveTo(cx - s * .14f, cy + s * .10f); cubicTo(cx - s * .05f, cy + s * .03f, cx + s * .05f, cy + s * .15f, cx + s * .14f, cy + s * .07f) },
                Color(0xFFC81E3A), style = Stroke(s * .025f))
            drawRoundRect(Color.White.copy(alpha = .35f), Offset(cx - s * .11f, cy - s * .12f), Size(s * .04f, s * .12f), CornerRadius(s * .02f))
            listOf(.26f to -.20f, .30f to -.05f, -.27f to -.14f, -.31f to .05f, .25f to .12f).forEach { (dx, dy) ->
                drawCircle(Color.White.copy(alpha = .7f), s * .022f, Offset(cx + s * dx, cy + s * dy), style = Stroke(s * .01f)) }
        }
        "bread" -> {
            bg(0xFFFFF0C9, 0xFFF6C66E)
            shadowOval(cx, cy + s * .24f, s * .70f, s * .09f)
            drawRoundRect(Color(0xFFC77A2C), Offset(cx - s * .34f, cy - s * .16f), Size(s * .68f, s * .38f), CornerRadius(s * .19f))
            drawRoundRect(Color(0xFFE5A04F), Offset(cx - s * .33f, cy - s * .18f), Size(s * .66f, s * .30f), CornerRadius(s * .15f))
            for (i in -1..1) {
                val x = cx + i * s * .16f
                drawPath(Path().apply { moveTo(x - s * .06f, cy + s * .04f); quadraticBezierTo(x, cy - s * .08f, x + s * .07f, cy - s * .12f) },
                    Color(0xFFFFE1A8), style = Stroke(s * .03f, cap = StrokeCap.Round))
            }
        }
        "empanada" -> {
            bg(0xFFFFE6CC, 0xFFF4A96B)
            shadowOval(cx, cy + s * .18f, s * .70f, s * .08f)
            val r = s * .32f
            drawArc(Color(0xFFD9892F), 180f, 180f, true, Offset(cx - r, cy - r * .9f), Size(r * 2, r * 2))
            drawArc(Color(0xFFEDB25C), 185f, 170f, true, Offset(cx - r * .9f, cy - r * .78f), Size(r * 1.8f, r * 1.8f))
            for (i in 0..12) {
                val a = Math.toRadians(180.0 + i * 15.0)
                drawCircle(Color(0xFFB86E22), s * .028f, Offset(cx + (r * Math.cos(a)).toFloat(), cy + r * .1f + (r * Math.sin(a)).toFloat()))
            }
            drawRect(Color(0xFFB86E22), Offset(cx - r, cy + r * .08f), Size(r * 2, s * .03f))
            drawCircle(Color(0xFF2E8B57), s * .05f, Offset(cx + s * .30f, cy + s * .22f)); drawCircle(Color(0xFFE53935), s * .04f, Offset(cx + s * .22f, cy + s * .26f))
        }
        "banana" -> {
            bg(0xFFFFF8D1, 0xFFFFDF5E)
            shadowOval(cx, cy + s * .28f, s * .62f, s * .08f)
            val p = Path().apply {
                moveTo(cx - s * .32f, cy - s * .12f)
                cubicTo(cx - s * .25f, cy + s * .25f, cx + s * .22f, cy + s * .28f, cx + s * .34f, cy - s * .02f)
                cubicTo(cx + s * .20f, cy + s * .12f, cx - s * .15f, cy + s * .10f, cx - s * .32f, cy - s * .12f); close()
            }
            drawPath(p, Color(0xFFF5C400)); drawPath(p, Color(0xFFB38600), style = Stroke(s * .018f, join = StrokeJoin.Round))
            drawPath(Path().apply { moveTo(cx - s * .2f, cy + s * .04f); cubicTo(cx - s * .05f, cy + s * .16f, cx + s * .15f, cy + s * .14f, cx + s * .26f, cy + s * .04f) },
                Color(0xFFFFE680), style = Stroke(s * .025f, cap = StrokeCap.Round))
            drawLine(Color(0xFF6B4A1E), Offset(cx - s * .32f, cy - s * .12f), Offset(cx - s * .36f, cy - s * .19f), s * .035f, StrokeCap.Round)
        }
        "rice" -> {
            bg(0xFFE4F3E7, 0xFFB6DDBF)
            shadowOval(cx, cy + s * .34f, s * .6f, s * .08f)
            val sack = Path().apply {
                moveTo(cx - s * .16f, cy - s * .22f); lineTo(cx + s * .16f, cy - s * .22f)
                cubicTo(cx + s * .34f, cy - s * .05f, cx + s * .32f, cy + s * .34f, cx + s * .2f, cy + s * .34f)
                lineTo(cx - s * .2f, cy + s * .34f); cubicTo(cx - s * .32f, cy + s * .34f, cx - s * .34f, cy - s * .05f, cx - s * .16f, cy - s * .22f); close()
            }
            drawPath(sack, Color(0xFFF3E6C8)); drawPath(sack, Color(0xFFCDB88A), style = Stroke(s * .012f))
            drawPath(Path().apply { moveTo(cx - s * .12f, cy - s * .22f); lineTo(cx - s * .18f, cy - s * .34f); lineTo(cx + s * .18f, cy - s * .34f); lineTo(cx + s * .12f, cy - s * .22f); close() }, Color(0xFFF3E6C8))
            drawRoundRect(Color(0xFF8B6B3E), Offset(cx - s * .17f, cy - s * .245f), Size(s * .34f, s * .045f), CornerRadius(s * .02f))
            drawOval(Color(0xFF0F6E66), Offset(cx - s * .17f, cy + s * .02f), Size(s * .34f, s * .2f))
            for (i in 0..5) { val a = i * 60.0; val rx = cx + (s * .07f * Math.cos(Math.toRadians(a))).toFloat(); val ry = cy + s * .12f + (s * .045f * Math.sin(Math.toRadians(a))).toFloat()
                drawOval(Color.White, Offset(rx - s * .018f, ry - s * .01f), Size(s * .036f, s * .02f)) }
        }
    }
}
