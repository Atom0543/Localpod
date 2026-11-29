package com.sophonat.localpod

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

// ฝังปกลง MP3: แท็กอื่นต้องอยู่ครบ ปกเก่าต้องหาย ข้อมูลเสียงต้องไม่เปลี่ยน
class Id3Test {
    private val audio = ByteArray(5000) { (it * 7).toByte() }.also { it[0] = 0xFF.toByte(); it[1] = 0xFB.toByte() }
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 4, 0xFF.toByte(), 0xD9.toByte())

    private fun frame(id: String, data: ByteArray, v4: Boolean): ByteArray {
        val n = data.size
        val size = if (v4) byteArrayOf(((n shr 21) and 0x7F).toByte(), ((n shr 14) and 0x7F).toByte(), ((n shr 7) and 0x7F).toByte(), (n and 0x7F).toByte())
        else byteArrayOf((n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
        return id.toByteArray(Charsets.ISO_8859_1) + size + byteArrayOf(0, 0) + data
    }

    private fun tag(major: Int, frames: ByteArray, padding: Int = 100): ByteArray {
        val body = frames + ByteArray(padding)
        val n = body.size
        return byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), major.toByte(), 0, 0,
            ((n shr 21) and 0x7F).toByte(), ((n shr 14) and 0x7F).toByte(), ((n shr 7) and 0x7F).toByte(), (n and 0x7F).toByte()) + body
    }

    // อ่านเฟรมทั้งหมดจากไฟล์ที่ได้ (id -> ข้อมูล)
    private fun frames(file: ByteArray): Pair<List<Pair<String, ByteArray>>, Int> {
        val major = file[3].toInt()
        val size = ((file[6].toInt() and 0x7F) shl 21) or ((file[7].toInt() and 0x7F) shl 14) or ((file[8].toInt() and 0x7F) shl 7) or (file[9].toInt() and 0x7F)
        val out = ArrayList<Pair<String, ByteArray>>()
        var pos = 10
        while (pos + 10 <= 10 + size && file[pos].toInt() != 0) {
            val id = String(file, pos, 4, Charsets.ISO_8859_1)
            val b = file
            val n = if (major == 4) ((b[pos + 4].toInt() and 0x7F) shl 21) or ((b[pos + 5].toInt() and 0x7F) shl 14) or ((b[pos + 6].toInt() and 0x7F) shl 7) or (b[pos + 7].toInt() and 0x7F)
            else ((b[pos + 4].toInt() and 0xFF) shl 24) or ((b[pos + 5].toInt() and 0xFF) shl 16) or ((b[pos + 6].toInt() and 0xFF) shl 8) or (b[pos + 7].toInt() and 0xFF)
            out.add(id to file.copyOfRange(pos + 10, pos + 10 + n))
            pos += 10 + n
        }
        return out to (10 + size)
    }

    private fun check(src: ByteArray, expectTitle: Boolean) {
        val outFile = Id3.withCover(src, jpeg)
        assertNotNull(outFile)
        val (fs, audioStart) = frames(outFile!!)
        val apics = fs.filter { it.first == "APIC" }
        assertEquals(1, apics.size) // ปกเก่าหาย เหลือปกใหม่ปกเดียว
        assertTrue(apics[0].second.copyOfRange(apics[0].second.size - jpeg.size, apics[0].second.size).contentEquals(jpeg))
        if (expectTitle) assertTrue(fs.any { it.first == "TIT2" }) // ชื่อเพลงเดิมยังอยู่
        assertArrayEquals(audio, outFile.copyOfRange(audioStart, outFile.size)) // เสียงเหมือนเดิมทุกไบต์
    }

    @Test fun noTag() = check(audio, false)

    @Test fun v23ReplacesOldCover() {
        val oldApic = byteArrayOf(0) + "image/png".toByteArray() + byteArrayOf(0, 3, 0, 9, 9, 9)
        val title = byteArrayOf(0) + "Song".toByteArray()
        check(tag(3, frame("TIT2", title, false) + frame("APIC", oldApic, false)) + audio, true)
    }

    @Test fun v24() {
        val title = byteArrayOf(3) + "เพลง".toByteArray(Charsets.UTF_8)
        check(tag(4, frame("TIT2", title, true) + frame("TPE1", byteArrayOf(3) + "Atom".toByteArray(), true)) + audio, true)
    }

    @Test fun keepsOtherFramesBytes() {
        val tpe1 = byteArrayOf(0) + "Atom".toByteArray()
        val outFile = Id3.withCover(tag(3, frame("TPE1", tpe1, false)) + audio, jpeg)!!
        val (fs, _) = frames(outFile)
        assertArrayEquals(tpe1, fs.first { it.first == "TPE1" }.second)
    }
}
