package com.sophonat.localpod

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder
import kotlin.math.sqrt

// เลื่อนเวลาเนื้อเพลงอัตโนมัติสำหรับไฟล์ที่ยาวกว่าเพลงต้นฉบับ (ส่วนใหญ่ดาวน์โหลดจาก YouTube: MV มีฉากเปิดก่อนเพลงเริ่ม)
// วิธี: ถอดเสียงช่วงต้นไฟล์มาวัดความดัง หาจุดแรกที่ดังต่อเนื่องระดับเดียวกับตัวเพลง = จุดที่เพลงเริ่มจริง
object AudioAlign {
    private const val WINDOW_MS = 100
    private const val SCAN_MS = 150_000L // ฉากเปิด MV ไม่ค่อยยาวเกิน 2 นาทีครึ่ง

    private fun prefs(context: Context) = context.getSharedPreferences("lyrics_auto_offset3", Context.MODE_PRIVATE)

    // ลบค่าของเพลงที่ไม่อยู่ในเครื่องแล้ว (key = "id@ความยาว")
    fun prune(context: Context, keep: Set<String>) {
        val p = prefs(context)
        val gone = p.all.keys.filter { it.substringBefore('@') !in keep }
        if (gone.isNotEmpty()) p.edit().apply { gone.forEach { remove(it) } }.apply()
    }

    // ค่าที่คำนวณไว้แล้ว (ms ที่ต้องเลื่อนเนื้อเพลงไปข้างหลัง) หรือ null ถ้ายังไม่เคยคำนวณ
    fun cached(context: Context, key: String): Long? = prefs(context).let { if (it.contains(key)) it.getLong(key, 0L) else null }

    // fileMs = ความยาวไฟล์ในเครื่อง, lyricsMs = ความยาวเพลงต้นฉบับที่เนื้อเพลงจับเวลาไว้
    // คืนค่า ms ที่ต้องหน่วงเนื้อเพลง (0 = ไม่ต้องเลื่อน)
    // ถอดเสียงทีละไฟล์เท่านั้น (ตัวเล่นกับหน้าเนื้อเพลงขอพร้อมกัน ตัวหลังรอผลตัวแรก ไม่ถอดซ้ำแย่ง CPU กับเพลงที่เล่นอยู่)
    @Synchronized
    fun introDelay(context: Context, key: String, uri: Uri, fileMs: Long, lyricsMs: Long): Long {
        cached(context, key)?.let { return it }
        val extra = fileMs - lyricsMs
        val delay = if (lyricsMs <= 0 || fileMs <= 0 || extra < 2500) {
            0L // ยาวเท่ากัน (เวอร์ชันเพลงล้วน) หรือไม่รู้ความยาว: ไม่เลื่อน
        } else {
            // ฉากเปิดยาวได้ไม่เกินส่วนที่ยาวเกินมา (ถ้าส่วนเกินอยู่ท้ายคลิป เพลงก็เริ่มที่ 0 อยู่แล้ว)
            // เผื่อ 1.5 วินาที: ความยาวต้นฉบับจากแหล่งเนื้อเพลงมักปัดเป็นวินาทีเต็ม
            (musicStartMs(context, uri) ?: 0L).coerceIn(0L, extra + 1500)
        }
        prefs(context).edit().putLong(key, delay).apply()
        return delay
    }

    // จุดที่เพลงเริ่มจริง: หน้าต่างแรกที่ความดังเฉลี่ย 1.5 วินาทีถึง 30% ของระดับปกติของเพลง
    fun musicStartMs(context: Context, uri: Uri): Long? {
        val levels = loudness(context, uri) ?: return null
        if (levels.size < 50) return null
        val sorted = levels.sorted()
        val ref = sorted[(sorted.size * 0.6).toInt()]
        if (ref < 1e-4f) return null
        val need = 15 // 1.5 วินาที
        val threshold = ref * 0.3f
        var sum = 0f
        for (i in levels.indices) {
            sum += levels[i]
            if (i >= need) sum -= levels[i - need]
            if (i >= need - 1 && sum / need >= threshold) {
                // ช่วงนี้ดังต่อเนื่องแล้ว: จุดเริ่มคือหน้าต่างแรกในช่วงที่ดังถึงเกณฑ์จริง (ไม่ใช่ต้นช่วงที่ยังเงียบอยู่)
                val from = i - need + 1
                val onset = (from..i).first { levels[it] >= threshold }
                return onset.toLong() * WINDOW_MS
            }
        }
        return null
    }

    // ถอดเสียงช่วงต้นไฟล์เป็น PCM แล้ววัดความดัง (RMS) ทุก 0.1 วินาที
    private fun loudness(context: Context, uri: Uri): FloatArray? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(context, uri, null)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val c = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(fmt, null, null, 0)
            c.start()

            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var isFloat = false
            val out = ArrayList<Float>()
            var sumSq = 0.0
            var count = 0
            fun perWindow() = (rate.toLong() * channels * WINDOW_MS / 1000).toInt().coerceAtLeast(1)
            fun add(v: Float) {
                sumSq += v * v
                count++
                if (count >= perWindow()) {
                    out.add(sqrt(sumSq / count).toFloat())
                    sumSq = 0.0
                    count = 0
                }
            }

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            while (!outputDone) {
                if (!inputDone) {
                    val i = c.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buf = c.getInputBuffer(i)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0 || ex.sampleTime > SCAN_MS * 1000) {
                            c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            c.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val o = c.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = c.outputFormat
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    isFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (o >= 0) {
                    val buf = c.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN)
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    if (isFloat) {
                        val fb = buf.asFloatBuffer()
                        while (fb.hasRemaining()) add(fb.get())
                    } else {
                        val sb = buf.asShortBuffer()
                        while (sb.hasRemaining()) add(sb.get() / 32768f)
                    }
                    c.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
            }
            return out.toFloatArray()
        } catch (e: Exception) {
            return null
        } finally {
            try { codec?.stop() } catch (e: Exception) { }
            codec?.release()
            ex.release()
        }
    }
}
