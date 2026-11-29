package com.sophonat.localpod

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

// ---------- ฝังปกลงไฟล์ MP3 (ID3v2 เฟรม APIC) ----------
object Id3 {
    private fun syncsafe(b: ByteArray, at: Int) =
        ((b[at].toInt() and 0x7F) shl 21) or ((b[at + 1].toInt() and 0x7F) shl 14) or ((b[at + 2].toInt() and 0x7F) shl 7) or (b[at + 3].toInt() and 0x7F)

    private fun int32(b: ByteArray, at: Int) =
        ((b[at].toInt() and 0xFF) shl 24) or ((b[at + 1].toInt() and 0xFF) shl 16) or ((b[at + 2].toInt() and 0xFF) shl 8) or (b[at + 3].toInt() and 0xFF)

    private fun syncsafeBytes(v: Int) = byteArrayOf(((v shr 21) and 0x7F).toByte(), ((v shr 14) and 0x7F).toByte(), ((v shr 7) and 0x7F).toByte(), (v and 0x7F).toByte())
    private fun int32Bytes(v: Int) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())

    // คืนไฟล์ใหม่ทั้งไฟล์ที่ปกถูกแทนด้วย jpeg นี้ (ข้อมูลอื่นในแท็กและเสียงคงเดิม) หรือ null ถ้าแท็กแบบนี้ไม่รองรับ
    fun withCover(src: ByteArray, jpeg: ByteArray): ByteArray? {
        var major = 3
        val frames = ByteArrayOutputStream()
        var audioStart = 0
        if (src.size >= 10 && src[0] == 'I'.code.toByte() && src[1] == 'D'.code.toByte() && src[2] == '3'.code.toByte()) {
            major = src[3].toInt()
            val flags = src[5].toInt()
            val size = syncsafe(src, 6)
            if (major != 3 && major != 4) return null // ID3v2.2 เก่ามาก ไม่แตะ
            if (flags and 0x80 != 0) return null // unsynchronisation ทั้งแท็ก (หายาก) ไม่แตะ กันไฟล์พัง
            audioStart = 10 + size + (if (major == 4 && flags and 0x10 != 0) 10 else 0)
            if (audioStart > src.size) return null
            var pos = 10
            if (flags and 0x40 != 0) pos += if (major == 4) syncsafe(src, pos) else int32(src, pos) + 4 // ข้าม extended header
            val end = 10 + size
            while (pos + 10 <= end) {
                if (src[pos].toInt() == 0) break // เจอ padding
                val id = String(src, pos, 4, Charsets.ISO_8859_1)
                val fsize = if (major == 4) syncsafe(src, pos + 4) else int32(src, pos + 4)
                if (fsize < 0 || pos + 10 + fsize > end) return null // แท็กเสีย ไม่แตะ
                if (id != "APIC") frames.write(src, pos, 10 + fsize) // เก็บเฟรมอื่นไว้ทั้งหมด ทิ้งแค่ปกเดิม
                pos += 10 + fsize
            }
        }
        // APIC: encoding(0) + "image/jpeg\0" + ชนิดภาพ(3 = ปกหน้า) + คำอธิบายว่าง "\0" + ข้อมูลภาพ
        val apic = ByteArrayOutputStream().apply {
            write(0)
            write("image/jpeg".toByteArray(Charsets.ISO_8859_1)); write(0)
            write(3)
            write(0)
            write(jpeg)
        }.toByteArray()
        val body = ByteArrayOutputStream().apply {
            write("APIC".toByteArray(Charsets.ISO_8859_1))
            write(if (major == 4) syncsafeBytes(apic.size) else int32Bytes(apic.size))
            write(0); write(0)
            write(apic)
            write(frames.toByteArray())
            write(ByteArray(2048)) // padding ไว้แก้แท็กครั้งหน้าได้ง่าย
        }.toByteArray()
        return ByteArrayOutputStream(body.size + src.size).apply {
            write("ID3".toByteArray(Charsets.ISO_8859_1)); write(major); write(0); write(0)
            write(syncsafeBytes(body.size))
            write(body)
            write(src, audioStart, src.size - audioStart)
        }.toByteArray()
    }
}

// ---------- บันทึกปกลงไฟล์จริง ----------
object CoverFile {
    // ฝังปกได้เฉพาะ MP3 (ไฟล์อื่นเก็บปกไว้ในแอปแทน)
    fun canEmbed(context: Context, uri: Uri): Boolean = try {
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            c.moveToFirst() && (c.getString(0) == "audio/mpeg" || c.getString(1)?.endsWith(".mp3", true) == true)
        } ?: false
    } catch (e: Exception) { false }

    // ปกสี่เหลี่ยมจัตุรัส ด้านยาวไม่เกิน 1000px
    fun jpeg(bmp: Bitmap): ByteArray {
        val side = minOf(bmp.width, bmp.height)
        val sq = Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side)
        val out = if (side > 1000) Bitmap.createScaledBitmap(sq, 1000, 1000, true) else sq
        return ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    // ฝังปกลงไฟล์ (ต้องได้สิทธิ์เขียนไฟล์จากระบบแล้ว) เขียนพลาดกลางทางจะเขียนของเดิมกลับให้
    fun embed(context: Context, uri: Uri, bmp: Bitmap): Boolean {
        val r = context.contentResolver
        val original = try { r.openInputStream(uri)?.use { it.readBytes() } } catch (e: Exception) { null } ?: return false
        val updated = Id3.withCover(original, jpeg(bmp)) ?: return false
        try {
            r.openOutputStream(uri, "wt")?.use { it.write(updated) } ?: return false
        } catch (e: Exception) {
            try { r.openOutputStream(uri, "wt")?.use { it.write(original) } } catch (e2: Exception) { }
            return false
        }
        // ให้ระบบอ่านไฟล์ใหม่ (ปกในแอปอื่น/หน้าล็อกจะอัปเดตตาม)
        try {
            r.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let { MediaScannerConnection.scanFile(context, arrayOf(it), null, null) }
            }
        } catch (e: Exception) { }
        return true
    }

    class Result(val embedded: Int, val inApp: Int)

    // บันทึกทีละเพลง: ฝังลงไฟล์ได้ก็ฝัง ไม่ได้ (ไม่ใช่ MP3 / ไม่ได้สิทธิ์) ก็เก็บไว้ในแอปแทน
    fun saveAll(context: Context, list: List<Pair<Uri, Bitmap>>, granted: Boolean): Result {
        var embedded = 0
        var inApp = 0
        for ((uri, bmp) in list) {
            if (granted && canEmbed(context, uri) && embed(context, uri, bmp)) {
                Covers.embeddedChanged(context, uri)
                embedded++
            } else if (Covers.saveCustom(context, uri, bmp)) {
                inApp++
            }
        }
        return Result(embedded, inApp)
    }
}

// ขอสิทธิ์แก้ไฟล์เพลงจากระบบ (Android 11+: กล่องยืนยันครั้งเดียวต่อรอบ แม้หลายเพลง) แล้วบันทึกปก
@Composable
fun rememberCoverSaver(onDone: (CoverFile.Result) -> Unit): (List<Pair<Uri, Bitmap>>) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val done by rememberUpdatedState(onDone)
    var pending by remember { mutableStateOf<List<Pair<Uri, Bitmap>>>(emptyList()) }
    fun run(list: List<Pair<Uri, Bitmap>>, granted: Boolean) {
        scope.launch {
            val r = withContext(Dispatchers.IO) { CoverFile.saveAll(context, list, granted) }
            done(r)
        }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val list = pending
        pending = emptyList()
        run(list, res.resultCode == Activity.RESULT_OK)
    }
    return { list ->
        if (list.isNotEmpty()) {
            scope.launch {
                val mp3 = withContext(Dispatchers.IO) { list.filter { CoverFile.canEmbed(context, it.first) } }
                if (Build.VERSION.SDK_INT >= 30 && mp3.isNotEmpty()) {
                    pending = list
                    val pi = MediaStore.createWriteRequest(context.contentResolver, mp3.map { it.first })
                    launcher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                } else {
                    // Android 10 ลงไป: ลองเขียนตรงๆ ไม่ได้ก็เก็บในแอป
                    run(list, true)
                }
            }
        }
    }
}

// ---------- หาปกจากอินเทอร์เน็ต (iTunes ร้านไทยก่อน แล้ว Deezer) ----------
class CoverHit(val thumb: String, val full: String, val title: String, val artist: String, val source: String, val confident: Boolean)

object CoverSearch {
    private fun get(url: String): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 10000
        c.setRequestProperty("User-Agent", "LocalPod/1.0")
        try {
            if (c.responseCode != 200) return null
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    // query = คำค้นที่ผู้ใช้พิมพ์เอง (null = ใช้ชื่อเพลง/ศิลปินจากไฟล์)
    fun search(title: String, artist: String, query: String? = null): List<CoverHit> {
        val n = Lyrics.names(title, artist)
        val terms = LinkedHashSet<String>()
        if (!query.isNullOrBlank()) terms.add(query.trim())
        else for ((t, a) in n.pairs.take(3)) {
            terms.add("$t $a".trim())
            for (tok in n.tokens.take(2)) terms.add("$t $tok")
        }
        val hits = LinkedHashMap<String, CoverHit>()
        fun add(thumb: String, full: String, t: String, a: String, src: String) {
            if (full.isBlank() || full in hits) return
            val ok = Lyrics.matchTitle(n, t) && Lyrics.matchArtist(n, a)
            hits[full] = CoverHit(thumb, full, t, a, src, ok)
        }
        for (term in terms.take(4)) {
            try {
                get("https://itunes.apple.com/search?entity=song&limit=8&country=TH&term=${enc(term)}")?.let { body ->
                    val arr = JSONObject(body).optJSONArray("results")
                    for (i in 0 until (arr?.length() ?: 0)) {
                        val o = arr!!.getJSONObject(i)
                        val art = o.optString("artworkUrl100")
                        if (art.isNotBlank()) add(art.replace("100x100bb", "300x300bb"), art.replace("100x100bb", "1000x1000bb"), o.optString("trackName"), o.optString("artistName"), "iTunes")
                    }
                }
            } catch (e: Exception) { }
            try {
                get("https://api.deezer.com/search?limit=6&q=${enc(term)}")?.let { body ->
                    val arr = JSONObject(body).optJSONArray("data")
                    for (i in 0 until (arr?.length() ?: 0)) {
                        val o = arr!!.getJSONObject(i)
                        val al = o.optJSONObject("album") ?: continue
                        add(al.optString("cover_medium"), al.optString("cover_xl"), o.optString("title"), o.optJSONObject("artist")?.optString("name").orEmpty(), "Deezer")
                    }
                }
            } catch (e: Exception) { }
            if (query == null && hits.values.count { it.confident } >= 3) break
        }
        // ตัวที่ชื่อเพลง+ศิลปินตรงขึ้นก่อน
        return hits.values.sortedByDescending { it.confident }
    }

    fun download(url: String): Bitmap? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 15000
        c.setRequestProperty("User-Agent", "LocalPod/1.0")
        try { c.inputStream.use { BitmapFactory.decodeStream(it) } } finally { c.disconnect() }
    } catch (e: Exception) { null }
}
