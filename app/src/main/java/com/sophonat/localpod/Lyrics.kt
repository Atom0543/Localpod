package com.sophonat.localpod

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

// เนื้อเพลง: แบบมีเวลา (ไฮไลต์ตามเพลง) หรือข้อความล้วน
// คำเดียวในบรรทัด (มีเฉพาะเนื้อเพลงที่รู้เวลารายคำ เช่น KRC ของ KuGou)
class LyricWord(val start: Long, val end: Long, val text: String)

// end = เวลาจบบรรทัด (0 = ไม่รู้ ใช้เวลาเริ่มบรรทัดถัดไปแทน)
class LyricLine(val ms: Long, val text: String, val words: List<LyricWord> = emptyList(), val end: Long = 0)
// durationMs = ความยาวเพลงต้นฉบับที่เนื้อเพลงนี้จับเวลาไว้ (ไว้เทียบกับไฟล์ในเครื่องเพื่อเลื่อนเวลาอัตโนมัติ)
class LyricsData(val synced: List<LyricLine>, val plain: String, val source: String = "", val durationMs: Long = 0) {
    // มีเวลารายคำ = ไล่สีตามเสียงร้องได้จริง
    val wordSynced get() = synced.any { it.words.isNotEmpty() }
}

// ดึงเนื้อเพลงจาก LRCLIB (ฟรี ไม่ต้องมีคีย์) ต้องต่ออินเทอร์เน็ตครั้งแรก แล้วเก็บไว้ในเครื่อง ครั้งต่อไปดูได้แม้ออฟไลน์
object Lyrics {
    private val memory = HashMap<String, LyricsData?>()

    // เพิ่มค่าทุกครั้งที่เนื้อเพลงในเครื่องถูกอัปเกรด (เช่นได้แบบรายคำจาก KuGou มาทีหลัง) ให้หน้าจอโหลดใหม่เอง
    var version by androidx.compose.runtime.mutableIntStateOf(0)

    // เวลาที่ลองอัปเกรดเป็นแบบรายคำล่าสุดต่อเพลง: ลองซ้ำได้เมื่อผ่านไป 45 วินาที (KuGou พลาดบ่อย ลองครั้งเดียวไม่พอ)
    private val upgradeAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun shouldTryUpgrade(id: String): Boolean {
        val now = System.currentTimeMillis()
        val last = upgradeAt[id]
        if (last != null && now - last < 45_000) return false
        upgradeAt[id] = now
        return true
    }

    private fun store(context: Context, id: String, hit: JSONObject): LyricsData? {
        val data = parse(hit).takeIf { it.synced.isNotEmpty() || it.plain.isNotBlank() } ?: return null
        val f = file(context, id)
        f.parentFile?.mkdirs()
        f.writeText(hit.toString())
        synchronized(memory) { memory[id] = data }
        return data
    }

    // ได้แบบรายคำจาก KuGou มาทีหลัง: แทนที่ของเดิมที่เป็นทีละบรรทัด แล้วบอกหน้าจอ
    private fun upgrade(context: Context, id: String, kg: JSONObject) {
        val data = parse(kg.put("source", "KuGou"))
        val now = synchronized(memory) { memory[id] }
        // ได้แบบรายคำ หรืออย่างน้อยได้ของ KuGou (ข้อความไทยสะอาดกว่า) มาแทน LRCLIB
        val better = (data.wordSynced && now?.wordSynced != true) ||
            (now?.source == "LRCLIB" && data.synced.isNotEmpty() && !now.wordSynced)
        if (better) {
            store(context, id, kg)
            android.os.Handler(android.os.Looper.getMainLooper()).post { version++ }
        }
    }

    // เปลี่ยนชื่อโฟลเดอร์ทุกครั้งที่วิธีค้นเปลี่ยนมาก: ทิ้งเนื้อเพลงผิดที่รุ่นเก่าเคยโหลดเก็บไว้ ให้โหลดใหม่ด้วยวิธีใหม่
    private fun file(context: Context, id: String): File {
        for (old in listOf("lyrics", "lyrics2", "lyrics3", "lyrics4", "lyrics5")) File(context.filesDir, old).takeIf { it.exists() }?.deleteRecursively()
        return File(File(context.filesDir, "lyrics6"), "$id.json")
    }

    // เลื่อนจังหวะเนื้อเพลงเองต่อเพลง (มิลลิวินาที): + = เนื้อขึ้นเร็วขึ้น ใช้กับไฟล์ที่อินโทรยาว/สั้นกว่าต้นฉบับ
    private fun offsets(context: Context) = context.getSharedPreferences("lyrics_offset", Context.MODE_PRIVATE)

    fun offset(context: Context, id: String): Long = offsets(context).getLong(id, 0L)

    fun setOffset(context: Context, id: String, ms: Long) {
        offsets(context).edit().apply { if (ms == 0L) remove(id) else putLong(id, ms) }.apply()
    }

    // null = ไม่พบเนื้อเพลง; โยน IOException ถ้าต่ออินเทอร์เน็ตไม่ได้ (ให้หน้าจอบอกต่างกัน)
    // ล็อกต่อเพลง: โหลดล่วงหน้า (service) กับเปิดหน้าเนื้อเพลงพร้อมกัน ตัวหลังรอผลตัวแรก ไม่ค้นซ้ำ
    private val locks = java.util.concurrent.ConcurrentHashMap<String, Any>()

    // patient = โหลดเบื้องหลังตอนเพลงเริ่ม (ไม่มีใครรอดูอยู่) รอ KuGou ได้นานกว่า จะได้แบบรายคำบ่อยขึ้น
    fun load(context: Context, id: String, title: String, artist: String, durationSec: Long, patient: Boolean = false): LyricsData? =
        synchronized(locks.getOrPut(id) { Any() }) { loadLocked(context, id, title, artist, durationSec, patient) }

    private fun loadLocked(context: Context, id: String, title: String, artist: String, durationSec: Long, patient: Boolean): LyricsData? {
        var have = synchronized(memory) { if (memory.containsKey(id)) memory[id] else null }
        if (have == null) {
            val f = file(context, id)
            if (f.exists()) {
                have = parse(JSONObject(f.readText()))
                synchronized(memory) { memory[id] = have }
            }
        }
        if (have != null) {
            // มีอยู่แล้วแต่เป็นทีละบรรทัด: ลองหาแบบรายคำจาก KuGou เบื้องหลัง (ครั้งเดียวต่อการเปิดแอป)
            if (!have.wordSynced && shouldTryUpgrade(id)) {
                val app = context.applicationContext
                pool.submit { try { kugou(title, artist, durationSec)?.let { upgrade(app, id, it) } } catch (e: Exception) { } }
            }
            return have
        }
        upgradeAt[id] = System.currentTimeMillis()
        val app = context.applicationContext
        val hit = find(title, artist, durationSec, if (patient) 30_000L else KUGOU_WAIT_MS) { late -> upgrade(app, id, late) }
        // ไม่จำผล "ไม่พบ" ไว้ กดลองใหม่/เปิดใหม่จะค้นอีกรอบ
        return hit?.let { store(context, id, it) }
    }

    // ค่า null ใน JSON ของ Android อ่านด้วย optString จะได้คำว่า "null" ออกมา ต้องเช็กเอง
    private fun text(o: JSONObject, key: String): String = if (o.isNull(key)) "" else o.optString(key)

    private fun hasLyrics(o: JSONObject) = text(o, "syncedLyrics").isNotBlank() || text(o, "plainLyrics").isNotBlank()

    // ชื่อจากไฟล์มักมีของแถม: (Official MV), [Lyrics], feat. ..., ศิลปิน "xxx - Topic" / "xxx Official"
    fun cleanTitle(s: String) = s
        .replace(Regex("""\s*[(\[【「].*?[)\]】」]"""), "")
        .replace(Regex("""(?i)\s+(feat\.?|ft\.?|featuring)\s+.*$"""), "")
        .replace(Regex("""(?i)\.(mp3|m4a|flac|wav|ogg|opus|aac)$"""), "")
        .trim()

    fun cleanArtist(s: String) = s
        .replace(Regex("""(?i)\s*-\s*topic$"""), "")
        .replace(Regex("""(?i)\s*(official|vevo)$"""), "")
        .replace(Regex("""(?i)\s+(feat\.?|ft\.?|featuring)\s+.*$"""), "")
        .trim()

    // เทียบชื่อแบบไม่สนตัวพิมพ์/ช่องว่าง/เครื่องหมาย (เก็บอักษรไทยและสระ/วรรณยุกต์ไว้)
    private fun norm(s: String) = s.lowercase().replace(Regex("""[^\p{L}\p{M}\p{N}]"""), "")

    private fun sameNorm(x: String, y: String) =
        x.isNotEmpty() && y.isNotEmpty() && (x == y || (minOf(x.length, y.length) >= 4 && (x.contains(y) || y.contains(x))))

    // ชื่อไทยในไฟล์บางทีสระ/วรรณยุกต์หาย ("ธรรมดาแสนพเศษ"): เทียบแบบตัดเครื่องหมายบน/ล่างออกอีกรอบ
    private fun same(a: String, b: String): Boolean {
        val x = norm(a)
        val y = norm(b)
        return sameNorm(x, y) || sameNorm(x.replace(Regex("""\p{M}"""), ""), y.replace(Regex("""\p{M}"""), ""))
    }

    // เทียบศิลปิน: ตรงทั้งชื่อ หรือมีคำในชื่อตรงกันสักคำ (ชื่อเขียนปนภาษา เช่น "Atom ชนกันต์" กับ "atom chanakan")
    private val genericWords = setOf("the", "and", "band", "official", "feat", "with", "music", "topic", "vevo", "ft")

    private fun words(s: String) = s.lowercase().split(Regex("""[\s,&/、;+×x]+|\bfeat\.?|\bft\.?""")).map { norm(it) }
        .filter { it.length >= 3 && it !in genericWords }.toSet()

    internal fun sameArtist(a: String, b: String) = same(a, b) || words(a).intersect(words(b)).isNotEmpty()

    // หาเนื้อเพลง: KuGou ก่อน (เนื้อเพลงไทย/เอเชียสะอาดและแบ่งบรรทัดละเอียดกว่า แบบที่แอป InnerTune/Metrolist ใช้)
    // ไม่เจอค่อยไป LRCLIB; คืน null ถ้าไม่พบ, โยนข้อผิดพลาดถ้าต่อเน็ตไม่ได้
    // ค้นสองแหล่งพร้อมกัน: KuGou (เซิร์ฟเวอร์จีน บางทีช้า/ล่ม) ได้ภายในเวลาที่รอไหวก็ใช้ ไม่งั้นใช้ LRCLIB ที่ค้นไว้คู่กัน
    private val pool = java.util.concurrent.Executors.newCachedThreadPool()
    private const val KUGOU_WAIT_MS = 8000L

    // lateKugou: KuGou ตอบมาหลังหมดเวลารอ (ใช้ LRCLIB ไปก่อนแล้ว) ส่งผลมาให้อัปเกรดทีหลัง
    fun find(title: String, artist: String, durationSec: Long, kugouWaitMs: Long = KUGOU_WAIT_MS, lateKugou: ((JSONObject) -> Unit)? = null): JSONObject? {
        val kgJob = pool.submit<JSONObject?> { try { kugou(title, artist, durationSec) } catch (e: Exception) { null } }
        val lrJob = pool.submit<JSONObject?> { lrclib(title, artist, durationSec) }
        val kg = try { kgJob.get(kugouWaitMs, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (e: Exception) { null }
        if (kg != null) return kg.put("source", "KuGou")
        if (lateKugou != null && !kgJob.isDone) {
            pool.submit { try { kgJob.get(60, java.util.concurrent.TimeUnit.SECONDS)?.let(lateKugou) } catch (e: Exception) { } }
        }
        return try {
            lrJob.get(30, java.util.concurrent.TimeUnit.SECONDS)?.put("source", "LRCLIB")
        } catch (e: java.util.concurrent.ExecutionException) {
            throw (e.cause as? Exception) ?: e // ต่อเน็ตไม่ได้: ส่งต่อให้หน้าจอบอกว่าออฟไลน์
        }
    }

    // ชื่อเวอร์ชันพิเศษ ถ้าเพลงในเครื่องไม่ได้เป็นเวอร์ชันนั้น อย่าเอาเนื้อ/จังหวะของเวอร์ชันนั้นมา (เทียบทั้งคำ: "Alive" ไม่นับเป็น live)
    private val versionWords = Regex("""(?i)\b(live|remix|stripped|acoustic|inst|instrumental|karaoke|cover|ver|version|sped up|slowed)\b|伴奏""")

    // บรรทัดเครดิตท้าย/หัวเพลงของ KuGou (ชื่อเพลง - ศิลปิน, ผู้แต่ง, โปรดิวเซอร์) ไม่ใช่เนื้อร้อง
    private val creditLine = Regex("""(?i)^(lyrics|composed|composer|produced|producer|arranged|arranger|written|words|music|mixed|mastered|作词|作曲|编曲|制作|词|曲)\s*(by)?\s*[:：]""")

    // ---------- เตรียมชื่อสำหรับค้น ----------
    // ไฟล์จาก YouTube ชื่อมั่ว: "เพลง - ศิลปิน [Official MV]", ศิลปินเป็นชื่อช่อง (OfficialWhiteMusic),
    // ชื่อจริงอยู่ในวงเล็บ ("ธรรมดาแสนพิเศษ (Extraordinary)"), ชื่อไทยสระหาย ฯลฯ
    // จึงแตกออกเป็นคู่ (ชื่อเพลง, ศิลปิน) หลายแบบ เรียงจากน่าจะถูกที่สุดไปน้อยสุด
    internal class Names(val pairs: List<Pair<String, String>>, val titles: List<String>, val artists: List<String>, val tokens: List<String>)

    // ชื่อช่อง/ค่ายเพลง ไม่ใช่ชื่อศิลปินจริง
    private val channelWords = Regex("""(?i)official|music|records?|entertainment|channel|studio|label|vevo|topic|\btv\b""")

    // ของในวงเล็บที่ไม่ใช่ชื่อเพลง
    private val junkBracket = Regex("""(?i)official|\bmv\b|m/v|video|audio|lyric|visuali[sz]er|feat|\bft\b|prod|live|\b4k\b|\bhd\b|remaster|teaser|version|ver\.""")

    internal fun names(title: String, artist: String): Names {
        val raw = title.trim()
        val cleaned = cleanTitle(raw).ifBlank { raw }
        val a = cleanArtist(artist).takeUnless { it.isBlank() || it.startsWith("<unknown", true) || it == "ไม่ทราบศิลปิน" }
        val realArtist = a?.takeUnless { channelWords.containsMatchIn(it) }
        val pairs = LinkedHashSet<Pair<String, String>>()
        val parts = cleaned.split(Regex("""\s+[-–—|]\s+"""), limit = 2).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size == 2) {
            if (realArtist != null && sameArtist(parts[0], realArtist)) pairs.add(parts[1] to realArtist)
            else if (realArtist != null && sameArtist(parts[1], realArtist)) pairs.add(parts[0] to realArtist)
            else {
                // ไม่รู้ว่าฝั่งไหนเป็นศิลปิน: ลองทั้งสองทาง ("เพลง - ศิลปิน" พบบ่อยกว่าในค่ายไทย)
                pairs.add(parts[0] to parts[1])
                pairs.add(parts[1] to parts[0])
                if (realArtist != null) pairs.add(cleaned to realArtist)
            }
        } else {
            pairs.add(cleaned to (realArtist ?: ""))
        }
        // ชื่อในวงเล็บ เช่น (Extraordinary), (SCAR), (Dust) อาจเป็นชื่อที่แหล่งเนื้อเพลงใช้
        val mainArtist = pairs.first().second
        for (m in Regex("""[(\[【「]([^)\]】」]+)[)\]】」]""").findAll(raw)) {
            val alt = m.groupValues[1].trim()
            if (alt.length >= 2 && !junkBracket.containsMatchIn(alt) && !sameArtist(alt, mainArtist)) pairs.add(alt to mainArtist)
        }
        if (a != null && realArtist == null && parts.size < 2) pairs.add(cleaned to a) // มีแค่ชื่อช่อง: ลองเป็นทางสุดท้าย
        val titles = pairs.map { it.first }.distinct()
        val artists = pairs.map { it.second }.filter { it.isNotBlank() && !channelWords.containsMatchIn(it) }.distinct()
        val tokens = artists.flatMap { words(it) }.distinct()
        return Names(pairs.toList(), titles, artists, tokens)
    }

    private fun titleMatches(n: Names, name: String) = n.titles.any { same(it, name) }

    // ให้ส่วนหาปกใช้เทียบชื่อแบบเดียวกัน
    internal fun matchTitle(n: Names, name: String) = titleMatches(n, name)
    internal fun matchArtist(n: Names, name: String) = artistMatches(n, name)

    // ศิลปินต้องตรงถ้ารู้ชื่อศิลปินจริง (กันเพลงชื่อซ้ำ / เวอร์ชันคัฟเวอร์ของคนอื่น)
    private fun artistMatches(n: Names, name: String) = n.artists.isEmpty() || n.artists.any { sameArtist(it, name) }

    internal fun kugou(title: String, artist: String, durationSec: Long): JSONObject? {
        val n = names(title, artist)
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        val wantVersion = versionWords.containsMatchIn(title)

        // คำค้น: "ศิลปิน เพลง", "เพลง คำในชื่อศิลปิน" (ชื่อปนภาษา เช่น Atom ชนกันต์), แล้วชื่อเพลงล้วน
        val keywords = LinkedHashSet<String>()
        for ((t, ar) in n.pairs) {
            keywords.add("$ar $t".trim())
            for (tok in words(ar)) keywords.add("$t $tok")
        }
        for (t in n.titles) keywords.add(t)

        val tried = HashSet<String>()
        for (kw in keywords.take(8)) {
            val res = get("http://mobilecdn.kugou.com/api/v3/search/song?format=json&keyword=${enc(kw)}&page=1&pagesize=20&showtype=1")
                ?.let { JSONObject(it).optJSONObject("data")?.optJSONArray("info") } ?: continue
            // เก็บทุกตัวที่ชื่อเพลง+ศิลปินตรง แล้วไล่ลองหลายตัว (บางเวอร์ชัน เช่น MV ไม่มีเนื้อเพลง)
            val cands = ArrayList<Triple<String, Long, String>>() // hash, ความยาว, ชื่อเพลง
            for (i in 0 until res.length()) {
                val o = res.getJSONObject(i)
                val name = o.optString("songname")
                val hash = o.optString("hash")
                if (hash.isBlank() || hash in tried) continue
                if (!titleMatches(n, o.optString("songname_original").ifBlank { name }) && !titleMatches(n, name)) continue
                if (!wantVersion && versionWords.containsMatchIn(name)) continue
                val singerOk = artistMatches(n, o.optString("singername"))
                val d = o.optLong("duration")
                val diff = if (durationSec > 0) kotlin.math.abs(d - durationSec) else 0L
                // ไม่รู้ศิลปิน: ต้องยาวใกล้กัน / รู้ศิลปินและตรง: ยอมให้ไฟล์ยาวกว่าได้ (MV มีฉากเปิด/ท้าย)
                val ok = if (n.artists.isEmpty()) durationSec <= 0 || diff <= 8
                else singerOk && (durationSec <= 0 || diff <= 8 || durationSec - d in 0..150)
                if (ok) cands.add(Triple(hash, d, name))
            }
            cands.sortBy { if (durationSec > 0) kotlin.math.abs(it.second - durationSec) else 0L }
            for ((hash, d, name) in cands.take(4)) {
                tried.add(hash)
                val got = kugouLyrics(hash, d, name, n)
                if (got != null) return got.put("duration", d)
            }
        }
        return null
    }

    // ดึงเนื้อเพลงของเพลงหนึ่งใน KuGou (hash = ไฟล์เพลงในระบบเขา)
    private fun kugouLyrics(hash: String, dur: Long, song: String, n: Names): JSONObject? {
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        val c = get("http://krcs.kugou.com/search?ver=1&man=yes&client=mobi&keyword=&duration=${dur * 1000}&hash=$hash")
            ?.let { JSONObject(it).optJSONArray("candidates") }
            ?.takeIf { it.length() > 0 }
            ?: get("http://krcs.kugou.com/search?ver=1&man=yes&client=mobi&keyword=${enc("${n.artists.firstOrNull() ?: ""} - $song")}&duration=${dur * 1000}&hash=")
                ?.let { JSONObject(it).optJSONArray("candidates") }
            ?: return null
        if (c.length() == 0) return null
        val cand = c.getJSONObject(0)
        val q = "id=${cand.optString("id")}&accesskey=${cand.optString("accesskey")}&ver=1&client=pc&charset=utf8"
        // ตัดหัวเครดิต: บรรทัด [ti:] [ar:] ฯลฯ, "เพลง - ศิลปิน" / "ศิลปิน - เพลง", ผู้แต่ง/โปรดิวเซอร์
        fun clean(raw: String) = raw.lines().filter { line ->
            val l = line.trim().removePrefix("﻿")
            if (l.startsWith("[") && !Regex("""^\[\d""").containsMatchIn(l)) return@filter false
            val text = l.replace(Regex("""\[[^\]]*]|<[^>]*>"""), "").trim()
            val header = text.contains(" - ") && (same(text.substringBefore(" - "), song) || same(text.substringAfter(" - "), song))
            !(creditLine.containsMatchIn(text) || header)
        }.joinToString("\n")

        // 1) KRC: มีเวลาของแต่ละคำ (ไล่สีตามเสียงร้องได้)
        var krc: String? = null
        for (attempt in 0 until 2) {
            krc = try {
                get("http://lyrics.kugou.com/download?fmt=krc&$q")?.let { JSONObject(it).optString("content") }
                    ?.takeIf { it.isNotBlank() }?.let { decodeKrc(it) }?.let { clean(it) }
            } catch (e: Exception) { null }
            if (krc != null) break
        }
        if (krc != null) {
            val lines = parseKrc(krc)
            if (lines.isNotEmpty()) {
                // KRC ของเพลงไทยมักไม่มีช่องว่างระหว่างวลี (อ่านยาก) ดึง LRC ที่มีช่องว่างมาเทียบแล้วเติมกลับ
                if (lines.any { l -> l.text.any { it in '฀'..'๿' } }) {
                    val lrc = try {
                        get("http://lyrics.kugou.com/download?fmt=lrc&$q")?.let { JSONObject(it).optString("content") }
                            ?.takeIf { it.isNotBlank() }?.let { String(java.util.Base64.getDecoder().decode(it), Charsets.UTF_8) }
                    } catch (e: Exception) { null }
                    val spaced = if (lrc != null) respace(lines, parse(JSONObject().put("syncedLyrics", clean(lrc))).synced) else lines
                    return JSONObject().put("krc", toKrc(spaced.map { if (it.text.contains(' ')) it else spaceByPause(it) }))
                }
                return JSONObject().put("krc", krc)
            }
        }
        // 2) LRC ธรรมดา: มีเวลาแค่ต้นบรรทัด
        val body = get("http://lyrics.kugou.com/download?fmt=lrc&$q") ?: return null
        val b64 = JSONObject(body).optString("content")
        if (b64.isBlank()) return null
        val lrc = clean(String(java.util.Base64.getDecoder().decode(b64), Charsets.UTF_8))
        return if (stamp.containsMatchIn(lrc)) JSONObject().put("syncedLyrics", lrc) else null
    }

    // เนื้อเพลงไทยบางแหล่งเว้นวรรคทีละพยางค์ ("ท่า ที ที่ เธอ หันและหลบตา") อ่านยาก: ต่อพยางค์สั้นๆ เข้าด้วยกัน
    internal fun tidyThai(line: String): String {
        val toks = line.split(' ').filter { it.isNotEmpty() }
        if (toks.size < 4) return line
        val thai = toks.count { t -> t.all { it in '฀'..'๿' } }
        if (thai < toks.size * 0.7) return line
        val short = toks.count { t -> t.count { Character.getType(it) != Character.NON_SPACING_MARK.toInt() } <= 3 }
        if (short < toks.size * 0.6) return line
        return toks.joinToString("")
    }

    // ลบเนื้อเพลง/ค่าจังหวะของเพลงที่ไม่อยู่ในเครื่องแล้ว (ลบเพลงทิ้ง = เนื้อเพลงหายไปด้วย)
    fun prune(context: Context, keep: Set<String>) {
        if (keep.isEmpty()) return // สแกนไม่เจอเพลงเลย (เช่นยังไม่ได้สิทธิ์) อย่าเพิ่งลบ
        val dir = File(context.filesDir, "lyrics6")
        dir.listFiles()?.forEach { f -> if (f.nameWithoutExtension !in keep) f.delete() }
        offsets(context).let { p -> val gone = p.all.keys.filter { it !in keep }; if (gone.isNotEmpty()) p.edit().apply { gone.forEach { remove(it) } }.apply() }
        AudioAlign.prune(context, keep)
        synchronized(memory) { memory.keys.retainAll(keep) }
    }

    // เติมช่องว่างให้คำใน KRC ตามบรรทัด LRC ที่ตรงกัน (เวลาใกล้กันและตัวอักษรเหมือนกันเมื่อไม่นับช่องว่าง)
    internal fun respace(krc: List<LyricLine>, lrc: List<LyricLine>): List<LyricLine> = krc.map { line ->
        val key = line.text.replace(" ", "")
        val match = lrc.firstOrNull { kotlin.math.abs(it.ms - line.ms) < 1500 && it.text.replace(" ", "") == key } ?: return@map line
        val target = match.text
        var j = 0
        val words = ArrayList<LyricWord>()
        for (w in line.words) {
            val sb = StringBuilder()
            for (c in w.text) {
                if (c == ' ') continue
                while (j < target.length && target[j] == ' ') { sb.append(' '); j++ }
                if (j >= target.length || target[j] != c) return@map line // ไม่ตรงกัน ใช้ของเดิม
                sb.append(c)
                j++
            }
            if (sb.isNotEmpty()) words.add(LyricWord(w.start, w.end, sb.toString()))
        }
        LyricLine(line.ms, words.joinToString("") { it.text }.trim(), words, line.end)
    }

    // เติมช่องว่างระหว่างคำที่ร้องเว้นจังหวะ (หยุดเกิน 0.2 วินาที) ใช้ตอนไม่มี LRC ให้เทียบ
    internal fun spaceByPause(line: LyricLine): LyricLine {
        if (line.words.size < 2) return line
        val words = line.words.mapIndexed { i, w ->
            val next = line.words.getOrNull(i + 1)
            if (next != null && next.start - w.end >= 200 && !w.text.endsWith(" ") && !next.text.startsWith(" ")) LyricWord(w.start, w.end, w.text + " ") else w
        }
        return LyricLine(line.ms, words.joinToString("") { it.text }.trim(), words, line.end)
    }

    // เขียนกลับเป็นรูปแบบ KRC เพื่อเก็บลงเครื่อง
    private fun toKrc(lines: List<LyricLine>) = lines.joinToString("\n") { l ->
        "[${l.ms},${(l.end - l.ms).coerceAtLeast(0)}]" + l.words.joinToString("") { "<${it.start - l.ms},${it.end - it.start},0>${it.text}" }
    }

    // ไฟล์ KRC ของ KuGou: base64 -> ตัดหัว "krc1" 4 ไบต์ -> XOR ด้วยคีย์ 16 ไบต์ -> zlib
    private val krcKey = intArrayOf(64, 71, 97, 119, 94, 50, 116, 71, 81, 54, 49, 45, 206, 210, 110, 105)

    internal fun decodeKrc(b64: String): String? {
        val raw = java.util.Base64.getDecoder().decode(b64)
        if (raw.size <= 4) return null
        val data = ByteArray(raw.size - 4) { i -> (raw[i + 4].toInt() xor krcKey[i % 16]).toByte() }
        val inf = java.util.zip.Inflater()
        inf.setInput(data)
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        try {
            while (!inf.finished()) {
                val n = inf.inflate(buf)
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
                out.write(buf, 0, n)
            }
        } finally {
            inf.end()
        }
        return out.toString("UTF-8").removePrefix("﻿")
    }

    // บรรทัด KRC: [เริ่มบรรทัด,ความยาว]<เริ่มคำ(นับจากต้นบรรทัด),ความยาวคำ,0>คำ<...>คำ...
    private val krcLine = Regex("""^\[(\d+),(\d+)](.*)$""")
    private val krcWord = Regex("""<(\d+),(\d+),\d+>([^<]*)""")

    internal fun parseKrc(raw: String): List<LyricLine> {
        val out = ArrayList<LyricLine>()
        for (line in raw.lines()) {
            val m = krcLine.find(line.trim()) ?: continue
            val start = m.groupValues[1].toLong()
            val words = krcWord.findAll(m.groupValues[3]).map {
                val s = start + it.groupValues[1].toLong()
                LyricWord(s, s + it.groupValues[2].toLong(), it.groupValues[3])
            }.filter { it.text.isNotEmpty() }.toList()
            val text = words.joinToString("") { it.text }.trim()
            if (text.isEmpty()) continue
            out.add(LyricLine(start, text, words, start + m.groupValues[2].toLong()))
        }
        return out.sortedBy { it.ms }
    }

    internal fun lrclib(title: String, artist: String, durationSec: Long): JSONObject? {
        val base = "https://lrclib.net/api"
        val n = names(title, artist)
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

        // 1) ตรงเป๊ะ: ชื่อ + ศิลปิน + ความยาว (เฉพาะคู่ที่น่าจะถูกที่สุด)
        if (durationSec > 0) for ((t, a) in n.pairs.take(2)) {
            if (a.isBlank()) continue
            val o = get("$base/get?track_name=${enc(t)}&artist_name=${enc(a)}&duration=$durationSec")?.let { JSONObject(it) }
            if (o != null && hasLyrics(o)) return o
        }

        // 2) ค้นหา เรียงจากน่าจะเจอที่สุด: ชื่อ+ศิลปิน, ชื่อ+คำในชื่อศิลปิน, ชื่ออย่างเดียว, แล้วศิลปินอย่างเดียว (ไล่ดูทุกเพลงของเขา)
        val queries = LinkedHashSet<String>()
        for ((t, a) in n.pairs) if (a.isNotBlank()) queries.add("track_name=${enc(t)}&artist_name=${enc(a)}")
        for ((t, a) in n.pairs) for (tok in words(a)) queries.add("q=${enc("$t $tok")}")
        for (t in n.titles) queries.add("track_name=${enc(t)}")
        for (a in n.artists) queries.add("q=${enc(a)}")
        for (tok in n.tokens) queries.add("q=${enc(tok)}")

        var best: JSONObject? = null
        var bestScore = Double.MAX_VALUE
        var bestDiff = 0.0
        for (q in queries.take(10)) {
            val list = get("$base/search?$q")?.let { JSONArray(it) } ?: continue
            for (i in 0 until list.length()) {
                val o = list.getJSONObject(i)
                if (!hasLyrics(o)) continue
                if (!titleMatches(n, o.optString("trackName"))) continue // ชื่อเพลงไม่ตรงเลย ไม่เอา (กันได้เนื้อเพลงผิดเพลง)
                val diff = if (durationSec > 0) kotlin.math.abs(o.optDouble("duration", 0.0) - durationSec) else 0.0
                // ศิลปินไม่ตรง = ไม่เอา (เพลงชื่อซ้ำ เช่น "แผลเป็น" ของ Atom กับของ Bodyslam) ยกเว้นความยาวตรงเกือบเป๊ะ
                if (!artistMatches(n, o.optString("artistName")) && !(durationSec > 0 && diff <= 2.5)) continue
                var score = diff
                if (text(o, "syncedLyrics").isNotBlank()) score -= 30.0 // มีจังหวะสำคัญกว่าความยาวที่ต่างกันเล็กน้อย
                if (score < bestScore) { best = o; bestScore = score; bestDiff = diff }
            }
            if (best != null && text(best, "syncedLyrics").isNotBlank() && bestDiff < 20) break // ได้ตัวที่ดีพอแล้ว
        }
        val hit = best ?: return null
        // ความยาวต่างกันมาก (เช่นไฟล์จาก MV มีอินโทร) = เป็นเพลงเดียวกันแต่จังหวะเวลาเลื่อน ใช้แบบข้อความล้วน ไม่ไฮไลต์ผิดบรรทัด
        // ไฟล์สั้นกว่าต้นฉบับมาก (ตัดต่อ/คนละเวอร์ชัน) จังหวะใช้ไม่ได้: ใช้ข้อความล้วน
        // ไฟล์ยาวกว่า (MV มีฉากเปิด/ท้าย) ยังใช้จังหวะได้ เลื่อนเวลาอัตโนมัติจะชดเชยให้
        val longer = durationSec - hit.optDouble("duration", 0.0)
        if (durationSec > 0 && bestDiff > 8 && (longer < 0 || longer > 150) && text(hit, "plainLyrics").isNotBlank()) hit.put("syncedLyrics", JSONObject.NULL)
        return hit
    }

    // ผู้ใช้ค้นเอง: ใช้ผลนี้แทนของเดิมและจำไว้กับเพลงนี้
    fun search(context: Context, id: String, title: String, artist: String): LyricsData? {
        val hit = find(title, artist, 0, 15_000L) ?: return null
        return store(context, id, hit)
    }

    // 404 = ไม่พบ (คืน null) / เน็ตใช้ไม่ได้ = โยนข้อผิดพลาดต่อ
    // KuGou หมดเวลาบ่อย: ลองซ้ำอีกครั้งก่อนยอมแพ้
    private fun get(url: String): String? {
        if (!url.contains("kugou")) return getOnce(url)
        return try { getOnce(url) } catch (e: java.net.SocketTimeoutException) { getOnce(url) }
    }

    private fun getOnce(url: String): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        // KuGou ตอบช้าบ่อย ตัดเร็วหน่อย ไม่ให้แต่ละครั้งรอนานเกิน (มีหลายคำขอต่อเพลง)
        val slow = url.contains("kugou")
        c.connectTimeout = if (slow) 4000 else 8000
        c.readTimeout = if (slow) 5000 else 10000
        c.setRequestProperty("User-Agent", "LocalPod/1.0")
        try {
            if (c.responseCode != 200) return null
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private val stamp = Regex("""\[(\d+):(\d+)(?:[.:](\d+))?]""")

    fun parse(o: JSONObject): LyricsData {
        val krc = text(o, "krc")
        val durMs = (o.optDouble("duration", 0.0) * 1000).toLong()
        if (krc.isNotBlank()) return LyricsData(parseKrc(krc), "", text(o, "source"), durMs)
        val synced = ArrayList<LyricLine>()
        val raw = text(o, "syncedLyrics")
        for (line in raw.lines()) {
            val stamps = stamp.findAll(line).toList()
            if (stamps.isEmpty()) continue
            val text = line.substring(stamps.last().range.last + 1).trim()
            for (m in stamps) {
                val min = m.groupValues[1].toLong()
                val sec = m.groupValues[2].toLong()
                val frac = m.groupValues[3]
                val ms = if (frac.isEmpty()) 0L else (frac.padEnd(3, '0').take(3)).toLong()
                synced.add(LyricLine(min * 60_000 + sec * 1000 + ms, text))
            }
        }
        synced.sortBy { it.ms }
        val plain = text(o, "plainLyrics").lines().joinToString("\n") { tidyThai(it) }
        return LyricsData(synced, plain, text(o, "source"), durMs)
    }
}
