package com.sophonat.localpod

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

// โหมดเล่น 3 แบบ ใช้ร่วมกันทั้งในแอป (การ์ด/iPod) แจ้งเตือน และ widget: 0 = ตามคิว, 1 = วนเพลงนี้, 2 = สุ่ม
val MODE_LABELS = arrayOf("ตามคิว", "วนซ้ำเพลงนี้", "สุ่ม")
val MODE_ICONS = intArrayOf(R.drawable.ic_w_repeat, R.drawable.ic_w_repeat_one, R.drawable.ic_w_shuffle)

fun Player.playMode() = if (repeatMode == Player.REPEAT_MODE_ONE) 1 else if (shuffleModeEnabled) 2 else 0

// ตั้งทีละโหมด เคลียร์อีกโหมดให้ไม่ซ้อนกัน
// สุ่ม = สุ่มเฉพาะเพลงในคิวที่เล่นอยู่ (เล่นจาก playlist ก็สุ่มแค่ใน playlist) และวนสุ่มต่อไม่จบ ไม่หลุดไปเพลงนอกคิว
fun Player.setPlayMode(mode: Int) {
    repeatMode = if (mode == 1) Player.REPEAT_MODE_ONE else if (mode == 2) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
    shuffleModeEnabled = mode == 2
}

fun Player.cyclePlayMode() = setPlayMode((playMode() + 1) % 3)

// เพลงที่ผู้ใช้สั่ง "เล่นถัดไป"/"เพิ่มเข้าคิว" เอง ติดป้ายไว้ในข้อมูลเพลง (อยู่รอดแม้ต่อ service ใหม่)
const val QUEUED_KEY = "localpod.queued"

fun androidx.media3.common.MediaItem.isQueued() = mediaMetadata.extras?.getBoolean(QUEUED_KEY) == true

fun androidx.media3.common.MediaItem.asQueued(): androidx.media3.common.MediaItem =
    buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(Bundle().apply { putBoolean(QUEUED_KEY, true) }).build()).build()

// "เล่นถัดไป" ต่อกันเป็นคิว (มาก่อนได้เล่นก่อน): แทรกหลังเพลงที่ผู้ใช้สั่งไว้แล้วทั้งหมด ไม่ใช่แซงหน้าเพลงที่สั่งก่อน
fun Player.playNextIndex(): Int {
    var i = currentMediaItemIndex + 1
    while (i < mediaItemCount && getMediaItemAt(i).isQueued()) i++
    return i
}

// ปุ่มเล่นควรเป็นรูป "หยุด" ไหม: ตั้งใจเล่นอยู่ และตัวเล่นยังไม่จบคิว/ไม่ได้หยุดนิ่ง (ช่วงโหลดเพลงก็ยังนับว่าเล่น ปุ่มไม่กระพริบ)
fun Player.showsPause() = playWhenReady && playbackState != Player.STATE_IDLE && playbackState != Player.STATE_ENDED

// เล่นต่อแบบแอปเพลงทั่วไป: หยุดแล้วกดเล่นต้องเล่นได้เสมอ
// ตัวเล่นที่หยุดนิ่ง (IDLE: ระบบสั่งหยุด/ไฟล์มีปัญหา) ต้อง prepare ใหม่ / เล่นจบคิวแล้ว (ENDED) ต้องย้อนไปต้นคิวก่อน
// ไม่งั้นกด play แล้วเงียบ ซึ่งเป็นอาการ "เปิดแอปค้างไว้แล้วกดเล่นไม่ได้"
fun Player.resume() {
    if (playbackState == Player.STATE_IDLE) prepare()
    if (playbackState == Player.STATE_ENDED) {
        val first = currentTimeline.getFirstWindowIndex(shuffleModeEnabled)
        if (first != C.INDEX_UNSET) seekToDefaultPosition(first)
    }
    play()
}

private val MODE_COMMAND = SessionCommand("com.sophonat.localpod.MODE", Bundle.EMPTY)

// จำคิว + เพลงที่เล่นอยู่ + ตำแหน่ง ไว้ในเครื่อง: หยุดเพลงแล้วปัดแอปทิ้ง หรือระบบปิดตัวเล่นไปตอนหยุดอยู่
// พอกดเล่นใหม่ (ในแอป/widget/แจ้งเตือน) ต้องเล่นต่อเพลงเดิมตรงที่ค้างไว้ ไม่ใช่สุ่มเพลงใหม่
private object QueueStore {
    private fun prefs(context: android.content.Context) = context.getSharedPreferences("queue", android.content.Context.MODE_PRIVATE)

    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor()

    // อ่านค่าจากตัวเล่นบนเธรดหลัก (เร็ว) แต่แปลงเป็นข้อความ/เขียนไฟล์บนเธรดแยก
    // คิวทั้งเครื่องอาจมีหลายพันเพลง ถ้าทำบนเธรดหลักทุกครั้งที่กดเล่น/หยุด/เปลี่ยนเพลง หน้าจอจะกระตุก
    fun save(context: android.content.Context, p: Player) {
        val n = p.mediaItemCount
        val rows = ArrayList<Array<String>>(n)
        for (i in 0 until n) {
            val item = p.getMediaItemAt(i)
            val m = item.mediaMetadata
            rows.add(arrayOf(item.mediaId, m.title?.toString() ?: "", m.artist?.toString() ?: "", m.albumTitle?.toString() ?: "", if (item.isQueued()) "1" else ""))
        }
        val index = p.currentMediaItemIndex
        val pos = p.currentPosition.coerceAtLeast(0)
        val mode = p.playMode()
        val app = context.applicationContext
        writer.execute {
            val items = org.json.JSONArray()
            for (r in rows) items.put(org.json.JSONObject().put("id", r[0]).put("t", r[1]).put("a", r[2]).put("al", r[3]).put("q", r[4] == "1"))
            prefs(app).edit()
                .putString("items", items.toString())
                .putInt("index", index)
                .putLong("pos", pos)
                .putInt("mode", mode)
                .apply()
        }
    }

    // โหลดคิวเดิมกลับเข้าตัวเล่น (เตรียมไว้ ไม่เล่นเอง) คืนค่า true ถ้ามีคิวให้โหลด
    fun restore(context: android.content.Context, p: Player): Boolean {
        val sp = prefs(context)
        val raw = sp.getString("items", null) ?: return false
        val arr = try { org.json.JSONArray(raw) } catch (e: Exception) { return false }
        val list = ArrayList<androidx.media3.common.MediaItem>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.optString("id").toLongOrNull() ?: continue
            val item = androidx.media3.common.MediaItem.Builder()
                .setMediaId(id.toString())
                .setUri(android.content.ContentUris.withAppendedId(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id))
                .setMediaMetadata(MediaMetadata.Builder().setTitle(o.optString("t")).setArtist(o.optString("a").let { if (it == "<unknown>") "ไม่ทราบศิลปิน" else it }).setAlbumTitle(o.optString("al")).build())
                .build()
            list.add(if (o.optBoolean("q")) item.asQueued() else item)
        }
        if (list.isEmpty()) return false
        p.setPlayMode(sp.getInt("mode", 0))
        p.setMediaItems(list, sp.getInt("index", 0).coerceIn(0, list.lastIndex), sp.getLong("pos", 0L))
        p.prepare()
        return true
    }
}

// เล่นเพลงเบื้องหลัง + โชว์ปุ่มบน notification/หน้าล็อกให้อัตโนมัติ (Media3 ทำให้) และอัปเดต widget หน้าจอหลัก
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val handler = Handler(Looper.getMainLooper())
    private var player: Player? = null

    private fun snapshot(p: Player): WidgetState {
        val meta = p.mediaMetadata
        val dur = p.duration
        val progress = if (dur > 0) (p.currentPosition * 1000 / dur).toInt().coerceIn(0, 1000) else 0
        return WidgetState(
            meta.title?.toString() ?: "LocalPod",
            meta.artist?.toString() ?: "แตะเพื่อเปิดแอป",
            p.currentMediaItem?.localConfiguration?.uri,
            p.isPlaying,
            progress,
            p.playMode()
        )
    }

    // ปุ่มโหมดบนแจ้งเตือน/หน้าล็อก ไอคอนเปลี่ยนตามโหมดปัจจุบัน
    private fun modeButton(p: Player) = CommandButton.Builder()
        .setDisplayName(MODE_LABELS[p.playMode()])
        .setIconResId(MODE_ICONS[p.playMode()])
        .setSessionCommand(MODE_COMMAND)
        .build()

    // ระหว่างเล่น อัปเดตแถบความคืบหน้าบน widget ทุก 3 วินาที
    private val tick = object : Runnable {
        override fun run() {
            val p = player ?: return
            WidgetRender.partial(this@PlaybackService, snapshot(p))
            if (p.isPlaying) handler.postDelayed(this, 3000)
        }
    }

    private var artKey = ""
    private val lyricsTried = HashSet<String>()

    // โหลดเนื้อเพลงไว้ล่วงหน้าตอนเพลงพร้อมเล่น (รู้ความยาวเพลงแล้ว ค้นได้แม่นกว่า) เปิดหน้าเนื้อเพลงแล้วขึ้นทันที
    // ทำครั้งเดียวต่อเพลงต่อการเปิดแอป เน็ตใช้ไม่ได้ก็เงียบไป (เปิดหน้าเนื้อเพลงเองจะลองใหม่)
    private fun prefetchLyrics(p: Player) {
        val item = p.currentMediaItem ?: return
        val id = item.mediaId
        val dur = p.duration
        if (dur <= 0 || !lyricsTried.add(id)) return
        val title = item.mediaMetadata.title?.toString().orEmpty()
        val artist = item.mediaMetadata.artist?.toString().orEmpty()
        val app = applicationContext
        val uri = item.localConfiguration?.uri
        Thread {
            // งานเบื้องหลังลำดับต่ำ: ไม่แย่ง CPU กับการเล่นเพลง (เสียงไม่กระตุก)
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            try {
                val data = Lyrics.load(app, id, title, artist, dur / 1000, patient = true)
                // หาจุดเริ่มเพลงไว้ล่วงหน้าแล้วจำไว้: เปิดหน้าเนื้อเพลงแล้วจังหวะถูกตั้งแต่แรก ไม่กระโดดทีหลัง
                if (data != null && data.synced.isNotEmpty() && uri != null) {
                    AudioAlign.introDelay(app, "$id@${data.durationMs}", uri, dur, data.durationMs)
                }
            } catch (e: Exception) { }
        }.start()
    }

    // ใส่ปกที่ตั้งเอง/ตัดแถบแล้วให้เพลงที่กำลังเล่น เพื่อให้ notification และหน้าล็อกใช้ปกเดียวกับในแอป
    private fun refreshArt() {
        val exo = player as? ExoPlayer ?: return
        val item = exo.currentMediaItem ?: return
        val uri = item.localConfiguration?.uri ?: return
        val key = "${item.mediaId}@${Covers.version}"
        if (key == artKey && item.mediaMetadata.artworkData != null) return // คิวใหม่ที่เพลงเดิมไม่มีข้อมูลปก ต้องใส่ใหม่
        artKey = key
        Thread {
            val bytes = Covers.artBytes(this, uri) ?: return@Thread
            handler.post {
                val p = player as? ExoPlayer ?: return@post
                val cur = p.currentMediaItem ?: return@post
                if (cur.mediaId != item.mediaId) return@post
                val meta = cur.mediaMetadata.buildUpon().setArtworkData(bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()
                p.replaceMediaItem(p.currentMediaItemIndex, cur.buildUpon().setMediaMetadata(meta).build())
            }
        }.start()
    }

    override fun onCreate() {
        super.onCreate()
        Covers.onChange = { handler.post { refreshArt() } }
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val exo = ExoPlayer.Builder(this)
            .setAudioAttributes(attrs, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        player = exo
        // สุ่มเอง (สลับลำดับในคิวจริงๆ ดูใน RandomNextPlayer) ตัวเล่นจึงเล่นตามลำดับในคิวเสมอแม้เปิดโหมดสุ่ม
        // ทำให้ "เล่นถัดไป" แทรกตรงไหนก็ได้เล่นตรงนั้นจริง (สุ่มของ ExoPlayer จะโยนเพลงที่แทรกไปไว้ที่สุ่ม)
        exo.setShuffleOrder(androidx.media3.exoplayer.source.ShuffleOrder.UnshuffledShuffleOrder(0))
        exo.addListener(object : Player.Listener {
            // ไฟล์เพลงเปิดไม่ได้ (ถูกลบ/ย้าย) ตัวเล่นจะหยุดนิ่ง: ข้ามไปเพลงถัดไปเองแทนที่จะค้างเงียบ
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                if (exo.hasNextMediaItem()) {
                    exo.seekToNextMediaItem()
                    exo.prepare()
                    exo.play()
                }
            }

            override fun onEvents(p: Player, events: Player.Events) {
                if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) refreshArt()
                if (p.playbackState == Player.STATE_READY) prefetchLyrics(p)
                val modeChanged = events.containsAny(Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED)
                if (modeChanged) session?.setCustomLayout(listOf(modeButton(p)))
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_MEDIA_METADATA_CHANGED, Player.EVENT_TIMELINE_CHANGED)) {
                    WidgetRender.full(this@PlaybackService, snapshot(p))
                } else if (modeChanged || events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_POSITION_DISCONTINUITY)) {
                    WidgetRender.partial(this@PlaybackService, snapshot(p))
                }
                handler.removeCallbacks(tick)
                if (p.isPlaying) handler.postDelayed(tick, 3000)
                // เปลี่ยนเพลง/คิว/โหมด หรือกดหยุด (จำตำแหน่งที่หยุดไว้) = บันทึกคิวไว้เล่นต่อ
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED, Player.EVENT_IS_PLAYING_CHANGED) || modeChanged) {
                    QueueStore.save(this@PlaybackService, p)
                }
            }
        })
        // ตัวเล่นเพิ่งเปิดใหม่ (เช่นระบบปิดไปตอนหยุดเพลงไว้): โหลดคิวเดิมกลับมาก่อนรับคำสั่งใดๆ
        QueueStore.restore(this, exo)
        session = MediaSession.Builder(this, RandomNextPlayer(exo))
            .setCustomLayout(listOf(modeButton(exo)))
            .setCallback(object : MediaSession.Callback {
                // อนุญาตให้แจ้งเตือน/หน้าล็อกส่งคำสั่งเปลี่ยนโหมดเข้ามาได้
                override fun onConnect(s: MediaSession, c: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
                    MediaSession.ConnectionResult.AcceptedResultBuilder(s)
                        .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(MODE_COMMAND).build())
                        .build()

                override fun onCustomCommand(s: MediaSession, c: MediaSession.ControllerInfo, command: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
                    if (command.customAction == MODE_COMMAND.customAction) s.player.cyclePlayMode()
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            })
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        Covers.onChange = null
        player?.let { QueueStore.save(this, it) }
        session?.player?.release()
        session?.release()
        session = null
        player = null
        super.onDestroy()
    }

    // ถ้าไม่มีเพลงถัดไปในคิว (ไม่ได้เล่นจาก playlist/คิวหมดแล้ว/ยังไม่มีคิว) ให้สุ่มเพลงจากทั้งเครื่องมาเล่นต่อ
    // ใช้ได้กับทุกที่ที่สั่งถัดไป: ปุ่มใน widget, แจ้งเตือน, หน้าล็อก และในแอป
    private inner class RandomNextPlayer(base: Player) : ForwardingPlayer(base) {
        // ลำดับเดิมของคิว (ก่อนสุ่ม) ไว้เรียงกลับตอนปิดโหมดสุ่ม
        private var original: List<String> = emptyList()

        // เปิดสุ่ม: เพลงหลังเพลงที่เล่นอยู่ถูกสลับลำดับจริง (เพลงที่ผู้ใช้สั่งเล่นถัดไปยังอยู่หน้าสุดตามเดิม)
        // ปิดสุ่ม: เรียงเพลงที่เหลือกลับตามลำดับเดิม ต่อจากเพลงที่เล่นอยู่
        override fun setShuffleModeEnabled(enabled: Boolean) {
            val p = wrappedPlayer
            if (enabled != p.shuffleModeEnabled) {
                val cur = p.currentMediaItemIndex
                val n = p.mediaItemCount
                if (n - cur > 2) {
                    val after = (cur + 1 until n).map { p.getMediaItemAt(it) }
                    val queued = after.takeWhile { it.isQueued() }
                    var rest = after.drop(queued.size)
                    if (enabled) {
                        original = (0 until n).map { p.getMediaItemAt(it).mediaId }
                        rest = rest.shuffled()
                    } else if (original.isNotEmpty()) {
                        val pos = original.withIndex().associate { it.value to it.index }
                        val start = pos[p.getMediaItemAt(cur).mediaId] ?: 0
                        val size = original.size
                        rest = rest.sortedBy { item -> pos[item.mediaId]?.let { (it - start + size) % size } ?: Int.MAX_VALUE }
                    }
                    p.replaceMediaItems(cur + 1, n, queued + rest)
                }
            }
            super.setShuffleModeEnabled(enabled)
        }

        // เล่นรายการใหม่ระหว่างโหมดสุ่ม: เริ่มที่เพลงที่เลือก ที่เหลือสุ่มลำดับ
        override fun setMediaItems(mediaItems: MutableList<androidx.media3.common.MediaItem>, startIndex: Int, startPositionMs: Long) {
            original = mediaItems.map { it.mediaId }
            if (wrappedPlayer.shuffleModeEnabled && mediaItems.size > 2) {
                val si = startIndex.coerceIn(0, mediaItems.lastIndex)
                val rest = mediaItems.filterIndexed { i, _ -> i != si }.shuffled()
                super.setMediaItems(listOf(mediaItems[si]) + rest, 0, startPositionMs)
            } else {
                super.setMediaItems(mediaItems, startIndex, startPositionMs)
            }
        }

        override fun setMediaItems(mediaItems: MutableList<androidx.media3.common.MediaItem>, resetPosition: Boolean) {
            if (resetPosition) setMediaItems(mediaItems, 0, 0L) else {
                original = mediaItems.map { it.mediaId }
                super.setMediaItems(mediaItems, false)
            }
        }

        private fun randomQueue() {
            val songs = Library.playable(this@PlaybackService)
            if (songs.isEmpty()) return
            val current = wrappedPlayer.currentMediaItem?.mediaId
            val queue = songs.filter { it.id.toString() != current }.shuffled() + songs.filter { it.id.toString() == current }
            wrappedPlayer.setMediaItems(queue.map { it.toMediaItem() }, 0, 0L)
            wrappedPlayer.prepare()
            wrappedPlayer.play()
        }

        override fun seekToNext() {
            if (hasNextMediaItem()) super.seekToNext() else randomQueue()
        }

        override fun seekToNextMediaItem() {
            if (hasNextMediaItem()) super.seekToNextMediaItem() else randomQueue()
        }

        // คำสั่งเล่นจากทุกที่ (แอป/widget/แจ้งเตือน/หูฟัง) ผ่านตรงนี้: เตรียมตัวเล่นใหม่ถ้าหยุดนิ่ง หรือย้อนต้นคิวถ้าเล่นจบแล้ว
        override fun play() {
            val p = wrappedPlayer
            if (p.mediaItemCount == 0) {
                randomQueue()
                return
            }
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
            if (p.playbackState == Player.STATE_ENDED) {
                val first = p.currentTimeline.getFirstWindowIndex(p.shuffleModeEnabled)
                if (first != C.INDEX_UNSET) p.seekToDefaultPosition(first)
            }
            p.play()
        }

        // ให้ปุ่มถัดไปกดได้เสมอ แม้ไม่มีเพลงถัดไปในคิว (ไม่งั้น session จะปฏิเสธคำสั่งก่อนถึงโค้ดข้างบน)
        override fun getAvailableCommands(): Player.Commands =
            super.getAvailableCommands().buildUpon()
                .addAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_PLAY_PAUSE)
                .build()

        override fun isCommandAvailable(command: Int): Boolean =
            command == Player.COMMAND_SEEK_TO_NEXT || command == Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM ||
                command == Player.COMMAND_PLAY_PAUSE || super.isCommandAvailable(command)
    }
}
