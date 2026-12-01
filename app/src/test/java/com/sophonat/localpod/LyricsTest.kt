package com.sophonat.localpod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

// เทสค้นเนื้อเพลงกับ LRCLIB จริง (ต้องต่ออินเทอร์เน็ต)
class LyricsTest {
    private fun check(title: String, artist: String, sec: Long) {
        val hit = Lyrics.find(title, artist, sec)
        assertNotNull("ไม่พบ: $title / $artist", hit)
        val d = Lyrics.parse(hit!!)
        assertTrue("ว่าง: $title", d.synced.isNotEmpty() || d.plain.isNotBlank())
        println("$title -> synced=${d.synced.size} plain=${d.plain.length}")
    }

    @Test fun thaiSong() = check("ตายไปแล้ว", "Blues N Tell", 221)
    @Test fun japaneseSong() = check("Be The One", "PANDORA - Topic", 213)
    @Test fun messyTitle() = check("Be The One (Official Audio)", "PANDORA feat. Beverly", 213)

    // ไฟล์จาก MV: ศิลปินอยู่ในชื่อเพลง, ช่องศิลปินเป็นชื่อช่อง, ความยาวเกินเพราะมีอินโทร
    @Test fun mvRip() = check("Only Monday - We are Only Monday (Official MV)", "SpicyDisc", 330)
    @Test fun onlyMonday() = check("We are Only Monday", "ONLY MONDAY", 266)
    @Test fun atomMixedName() = check("Feel Like Home", "Atom ชนกันต์", 0)
    @Test fun atomMv() = check("atom chanakan - Medium Rare [Official MV]", "atom chanakan Official", 0)
    @Test fun unknownArtist() = check("Be The One", "<unknown>", 213)

    // ชื่อไม่ตรงกับเพลงไหนเลย ต้องไม่ได้เนื้อเพลงมั่วๆ
    @Test fun noWrongMatch() = org.junit.Assert.assertNull(Lyrics.find("zzqx nonexistent song 9137", "nobody", 200))

    // Atom จาก KuGou ต้องได้แบบมีเวลา ไม่มีบรรทัดเครดิต
    @Test fun atomKugou() {
        val hit = Lyrics.find("Medium Rare", "Atom Chanakan", 212)!!
        val d = Lyrics.parse(hit)
        assertTrue(d.synced.size > 10)
        assertTrue(d.synced.none { it.text.startsWith("Lyrics by") || it.text.startsWith("Composed") })
        println("first line: " + d.synced.first().text + " @" + d.synced.first().ms)
    }

    // เพลงชื่อซ้ำ: ต้องได้ของศิลปินที่ถูกคน
    @Test fun sameTitleDifferentArtist() {
        val atom = Lyrics.lrclib("แผลเป็น", "Atom Chanakan", 0)?.let { Lyrics.parse(it) }
        val body = Lyrics.lrclib("แผลเป็น", "Bodyslam", 0)?.let { Lyrics.parse(it) }
        assertNotNull(atom); assertNotNull(body)
        assertTrue(atom!!.synced.first().text.startsWith("กาลครั้งหนึ่ง"))
        assertTrue(body!!.synced.first().text.startsWith("กี่ร้อนกี่หนาว"))
    }

    // ถอดไฟล์ KRC (เวลารายคำ)
    @Test fun krcParse() {
        val lines = Lyrics.parseKrc("[1000,2000]<0,500,0>สวัสดี <500,700,0>ครับ\n[3500,1000]<0,1000,0>Hi")
        assertEquals(2, lines.size)
        assertEquals("สวัสดี ครับ", lines[0].text)
        assertEquals(1500L, lines[0].words[1].start)
        assertEquals(3000L, lines[0].end)
    }

    // เติมช่องว่างกลับให้ KRC ไทยที่คำติดกัน
    @Test fun respace() {
        val krc = Lyrics.parseKrc("[33500,4000]<0,800,0>ใครก็รู้<800,700,0>ใครๆ<1500,900,0>ก็เตือน")
        val lrc = listOf(LyricLine(33500, "ใครก็รู้ ใครๆ ก็เตือน"))
        val out = Lyrics.respace(krc, lrc)
        assertEquals("ใครก็รู้ ใครๆ ก็เตือน", out[0].text)
        assertEquals(34300L, out[0].words[1].start)
    }

    // ชื่อจาก YouTube: ศิลปินเป็นชื่อช่อง, ชื่อจริงในวงเล็บ, สระไทยหาย
    @Test fun youtubeNames() {
        val n = Lyrics.names("แผลเป็น(SCAR) - Atom ชนกันต์ [LYRIC AUDIO]", "OfficialWhiteMusic")
        assertTrue(n.pairs.first() == ("แผลเป็น" to "Atom ชนกันต์"))
        assertTrue("SCAR" in n.titles)
        assertTrue(n.artists.none { it.contains("Official") })
        val m = Lyrics.names("ธรรมดาแสนพเศษ (Extraordinary)", "ANATOMY RABBIT")
        assertTrue("Extraordinary" in m.titles)
    }

    @Test fun tidyThaiSpacing() {
        assertEquals("ท่าทีที่เธอหันและหลบตา", Lyrics.tidyThai("ท่า ที ที่ เธอ หันและหลบตา"))
        assertEquals("ใครก็รู้ ใครๆ ก็เตือน", Lyrics.tidyThai("ใครก็รู้ ใครๆ ก็เตือน"))
    }

    // ชื่อสั้นไม่จับคู่กับเพลงอื่นที่ขึ้นต้นเหมือนกัน (7 นาที ของ L.กฮ ไม่มีในฐานข้อมูล ต้องไม่ได้เนื้อเพลง 7 นาทีสุดท้าย)
    @Test fun noPartialTitle() = org.junit.Assert.assertNull(Lyrics.kugou("7 นาที", "", 0))

    // NetEase: เพลงที่ KuGou/LRCLIB ไม่มีจังหวะ (ตายไปแล้ว) ต้องได้แบบมีจังหวะ
    @Test fun neteaseThai() {
        val d = Lyrics.netease("Blues N Tell - ตายไปแล้ว [Official Video]", "Blues N Tell", 221)?.let { Lyrics.parse(it) }
        assertNotNull(d); assertTrue(d!!.synced.size > 10)
    }

    @Test fun clean() {
        assertEquals("Be The One", Lyrics.cleanTitle("Be The One [MV] feat. Beverly"))
        assertEquals("PANDORA", Lyrics.cleanArtist("PANDORA - Topic"))
    }
}
