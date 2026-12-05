package com.sophonat.localpod

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.session.MediaController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

// สีเด่นของภาพปก (เฉลี่ยโดยให้น้ำหนักพิกเซลที่มีสีสด ไม่ใช่ขาว/ดำ/เทา) ใช้ย้อมพื้นหลังหน้าเพลงแบบ YouTube Music
private fun dominantColor(b: Bitmap): Color? {
    val small = Bitmap.createScaledBitmap(b, 24, 24, true)
    var r = 0.0; var g = 0.0; var bl = 0.0; var w = 0.0
    val hsv = FloatArray(3)
    for (y in 0 until small.height) for (x in 0 until small.width) {
        val p = small.getPixel(x, y)
        android.graphics.Color.colorToHSV(p, hsv)
        val weight = (hsv[1] * hsv[2]).toDouble() + 0.02 // สีสด+สว่างได้น้ำหนักมาก สีหม่นได้นิดเดียว
        r += android.graphics.Color.red(p) * weight
        g += android.graphics.Color.green(p) * weight
        bl += android.graphics.Color.blue(p) * weight
        w += weight
    }
    if (w <= 0.0) return null
    return Color((r / w).toFloat() / 255f, (g / w).toFloat() / 255f, (bl / w).toFloat() / 255f)
}

@Composable
private fun rememberCoverColor(uri: Uri?): Color? {
    val context = LocalContext.current
    val color by produceState<Color?>(null, uri, Covers.version) {
        value = if (uri == null) null else withContext(Dispatchers.Default) {
            Covers.load(context, uri, 96)?.let { dominantColor(it) }
        }
    }
    return color
}

// แถบเวลา + ตัวเลข แยกออกมาให้วาดใหม่ทุก 0.5 วินาทีแค่ส่วนนี้ (ก่อนหน้านี้ทั้งหน้าวาดใหม่ตาม จึงหน่วง)
@Composable
private fun ProgressSection(player: MediaController, sub: Color) {
    val (pos, dur) = rememberPosition(player)
    SeekBar(player, pos, dur, Modifier.fillMaxWidth())
    Row(Modifier.fillMaxWidth()) {
        Text(fmtTime(pos), style = MaterialTheme.typography.labelMedium, color = sub, modifier = Modifier.weight(1f))
        Text(fmtTime(dur), style = MaterialTheme.typography.labelMedium, color = sub)
    }
}

// หน้าเพลงที่เล่นอยู่แบบเต็มจอ หน้าตาแบบแอปเพลงทั่วไป (Apple Music ฯลฯ) ส่วนที่พิเศษของแอปคือหน้า iPod
// - หัว: ปุ่มย่อ + ขีดจับ (ไม่มีชื่อเพลงบนหัว) ลากลงตรงไหนของหน้าก็ได้ หน้าเลื่อนตามนิ้ว ปล่อยแล้วปิด/เด้งกลับแบบสปริง
// - พื้นหลังย้อมสีจากภาพปก เปลี่ยนสีนุ่มๆ ตามเพลง
// - ปัดปกซ้าย/ขวา = เปลี่ยนเพลง
// - ปุ่ม: [ก่อนหน้า] [เล่น/หยุด] [ถัดไป] แถวล่าง [โหมด] ... [เนื้อเพลง] [คิว]
@Composable
fun NowPlayingScreen(
    player: MediaController,
    tick: Int, // ไม่ได้อ่านตรงๆ แต่ต้องรับไว้ เพื่อให้หน้าจอวาดใหม่เมื่อ player เปลี่ยน
    actions: List<RowAction>,
    onAddToPlaylist: (() -> Unit)?,
    onPlayPause: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onJump: (Int) -> Unit,
    onClose: () -> Unit,
    onDragBy: (Float) -> Unit,
    onDragStop: (velocity: Float) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val darkTheme = colors.background.luminance() < 0.5f
    val meta = player.mediaMetadata
    val uri = player.currentMediaItem?.localConfiguration?.uri
    val songId = player.currentMediaItem?.mediaId // อ่านตรงนี้ (วาดใหม่ทุกครั้งที่ player เปลี่ยน) แล้วส่งต่อให้หน้าเนื้อเพลง
    val pause = player.showsPause()
    var tab by rememberSaveable { mutableStateOf(0) } // 0 = หน้าปก, 1 = เนื้อเพลง, 2 = คิว
    var menu by remember { mutableStateOf(false) }
    BackHandler(tab != 0) { tab = 0 }

    // สีพื้น: ธีมมืดใช้สีปกแบบเข้ม ธีมสว่างใช้แบบอ่อน ตัวหนังสือจึงอ่านชัดทั้งสองธีม
    val raw = rememberCoverColor(uri)
    val tint = raw?.let { if (darkTheme) lerp(it, Color.Black, 0.55f) else lerp(it, Color.White, 0.72f) } ?: colors.background
    val top by animateColorAsState(tint, tween(600), label = "tint")
    val fg = colors.onBackground
    val sub = colors.onSurfaceVariant
    val swipePx = with(LocalDensity.current) { 72.dp.toPx() }
    val dragBy by rememberUpdatedState(onDragBy)
    val dragStop by rememberUpdatedState(onDragStop)

    Box(
        Modifier.fillMaxSize()
            .background(colors.background)
            .background(Brush.verticalGradient(0f to top, 0.75f to colors.background))
            // ลากลงเพื่อย่อ (รายการคิว/เนื้อเพลงที่เลื่อนได้จะใช้การลากของมันเองก่อน ลากที่หัวแทนได้)
            .pointerInput(Unit) {
                val tracker = VelocityTracker()
                detectVerticalDragGestures(
                    onDragStart = { tracker.resetTracking() },
                    onDragEnd = { dragStop(tracker.calculateVelocity().y) },
                    onDragCancel = { dragStop(0f) }
                ) { change, dy ->
                    change.consume()
                    tracker.addPosition(change.uptimeMillis, change.position)
                    dragBy(dy)
                }
            }
    ) {
        val landscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        // ปก/เนื้อเพลง เป็นหน้าเลื่อน 2 หน้า: ปัดซ้าย-ขวาเพื่อสลับ (ไอคอนเนื้อเพลงด้านล่างก็ยังกดได้)
        val pager = androidx.compose.foundation.pager.rememberPagerState(initialPage = if (tab == 1) 1 else 0) { 2 }
        LaunchedEffect(pager.settledPage) { if (tab != 2) tab = pager.settledPage }
        LaunchedEffect(tab) { if (tab != 2 && pager.currentPage != tab) pager.animateScrollToPage(tab) }

        @Composable
        fun header() {
            Box(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                IconButton(onClick = onClose, Modifier.align(Alignment.CenterStart).offset(x = (-12).dp)) {
                    Icon(Icons.Filled.KeyboardArrowDown, "ย่อหน้าเพลง", Modifier.size(32.dp), tint = fg)
                }
                Box(Modifier.align(Alignment.Center).size(width = 40.dp, height = 5.dp).clip(CircleShape).background(fg.copy(alpha = 0.25f)))
            }
        }

        @Composable
        fun coverArt(pad: androidx.compose.ui.unit.Dp) {
            BoxWithConstraints(Modifier.fillMaxSize().padding(vertical = pad), contentAlignment = Alignment.Center) {
                val side = if (maxWidth < maxHeight) maxWidth else maxHeight
                // เล่นอยู่ = ปกเต็มขนาด / หยุด = ปกหดลงนิดหน่อย (แบบ Apple Music)
                val scale by animateFloatAsState(if (pause) 1f else 0.86f, spring(dampingRatio = 0.7f, stiffness = 300f), label = "scale")
                Box(Modifier.graphicsLayer { scaleX = scale; scaleY = scale }.shadow(24.dp, RoundedCornerShape(16.dp), clip = false)) {
                    Cover(uri, side, corner = 16.dp)
                }
            }
        }

        @Composable
        fun titleRow() {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        meta.title?.toString() ?: "ยังไม่ได้เลือกเพลง", color = fg,
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        meta.artist?.toString() ?: "แตะเพลงในรายการเพื่อเล่น", color = sub,
                        style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                if (onAddToPlaylist != null) {
                    IconButton(onClick = onAddToPlaylist) {
                        Icon(Icons.AutoMirrored.Filled.PlaylistAdd, "เพิ่มเข้า Playlist", Modifier.size(26.dp), tint = fg)
                    }
                }
                Box(Modifier.offset(x = 12.dp)) {
                    IconButton(onClick = { menu = true }, enabled = actions.isNotEmpty()) {
                        Icon(Icons.Filled.MoreHoriz, "ตัวเลือกเพลง", tint = fg)
                    }
                    DropdownMenu(menu, { menu = false }) {
                        for ((label, run) in actions) {
                            DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; run() })
                        }
                    }
                }
            }
        }

        // ปุ่มหลักแบบแอปเพลงทั่วไป: [ก่อนหน้า] [เล่น/หยุด] [ถัดไป] ถัดไปอยู่ขวาเสมอ (แนวนอนเล็กลงนิด)
        @Composable
        fun transport(small: Boolean) {
            val big = if (small) 64.dp else 84.dp
            val side = if (small) 52.dp else 68.dp
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onPrev, Modifier.size(side)) { Icon(Icons.Filled.SkipPrevious, "ก่อนหน้า", Modifier.size(side * 0.68f), tint = fg) }
                IconButton(onClick = onPlayPause, Modifier.size(big)) {
                    Icon(if (pause) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (pause) "หยุด" else "เล่น", Modifier.size(big * 0.76f), tint = fg)
                }
                IconButton(onClick = onNext, Modifier.size(side)) { Icon(Icons.Filled.SkipNext, "ถัดไป", Modifier.size(side * 0.68f), tint = fg) }
            }
        }

        // แถวล่าง: โหมดเล่น ซ้าย, เนื้อเพลง + คิว ขวา
        @Composable
        fun bottomRow(showLyricsButton: Boolean) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                PlayModeButton(player)
                Spacer(Modifier.weight(1f))
                if (showLyricsButton) {
                    IconButton(onClick = { tab = if (tab == 1) 0 else 1 }, Modifier.size(48.dp)) {
                        Icon(Icons.Filled.Lyrics, "เนื้อเพลง", tint = if (tab == 1) colors.primary else fg)
                    }
                }
                IconButton(onClick = { tab = if (tab == 2) 0 else 2 }, Modifier.size(48.dp)) {
                    Icon(Icons.AutoMirrored.Filled.QueueMusic, "คิวเพลง", tint = if (tab == 2) colors.primary else fg)
                }
            }
        }

        // พื้นที่ปก <-> เนื้อเพลง (ปัดซ้าย-ขวาสลับ เว้นระยะระหว่างหน้าไม่ให้ชิดกันตอนปัด) หรือคิว
        @Composable
        fun center(modifier: Modifier, coverPad: androidx.compose.ui.unit.Dp) {
            AnimatedContent(
                tab == 2, modifier,
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(150)) }, label = "queue"
            ) { queue ->
                if (queue) {
                    QueueList(player, tick, fg, sub, onJump)
                } else {
                    androidx.compose.foundation.pager.HorizontalPager(
                        pager, Modifier.fillMaxSize(), pageSpacing = 40.dp, beyondViewportPageCount = 1
                    ) { page ->
                        if (page == 0) coverArt(coverPad) else LyricsView(player, songId, fg, sub)
                    }
                }
            }
        }

        if (landscape) {
            // แนวนอน: ซ้าย = ปก/เนื้อเพลง (ปัดสลับได้) / ขวา = ตัวเล่น (ชื่อเพลง ตำแหน่งที่เล่นถึง ปุ่มควบคุม)
            // พื้นหลังเต็มจอ เนื้อหาเว้นขอบกล้อง/แถบระบบ
            Row(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp)) {
                center(Modifier.weight(1.1f).fillMaxHeight().padding(vertical = 12.dp), 4.dp)
                Spacer(Modifier.width(28.dp))
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    header()
                    Spacer(Modifier.weight(1f))
                    titleRow()
                    Spacer(Modifier.height(8.dp))
                    ProgressSection(player, sub)
                    transport(small = true)
                    bottomRow(showLyricsButton = true)
                }
            }
        } else {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp)) {
                header()
                center(Modifier.weight(1f).fillMaxWidth(), 20.dp)
                titleRow()
                Spacer(Modifier.height(16.dp))
                ProgressSection(player, sub)
                Spacer(Modifier.height(8.dp))
                transport(small = false)
                bottomRow(showLyricsButton = true)
            }
        }
    }
}

// คิวเพลง
// - โหมดตามคิว/วนเพลง: เพลงที่เล่นอยู่ + เพลงถัดไปทั้งหมดตามลำดับ
// - โหมดสุ่ม: สุ่มจริง ไม่บอกล่วงหน้าว่าเพลงไหนต่อ แสดงแค่เพลงที่เล่นไปแล้ว (แตะเพื่อย้อนกลับ)
//   + เพลงที่ผู้ใช้สั่ง "เล่นถัดไป"/"เพิ่มเข้าคิว" เอง (เล่นตามลำดับที่สั่ง)
@Composable
private fun QueueList(player: MediaController, tick: Int, fg: Color, sub: Color, onJump: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shuffle = player.shuffleModeEnabled
    val cur = player.currentMediaItemIndex
    val n = player.mediaItemCount
    // (หัวข้อ, รายการ index) คำนวณใหม่เมื่อคิวเปลี่ยนเท่านั้น
    val sections = remember(tick, shuffle) {
        if (n == 0) emptyList()
        else if (shuffle) listOf(
            "เล่นไปแล้ว" to (maxOf(0, cur - 50) until cur).toList(),
            "กำลังเล่น" to listOf(cur),
            "คิวของคุณ" to (cur + 1 until n).filter { player.getMediaItemAt(it).isQueued() }
        )
        else listOf(
            "กำลังเล่น" to listOf(cur),
            "ถัดไป" to (cur + 1 until minOf(n, cur + 301)).toList()
        )
    }
    if (sections.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("คิวว่าง เลือกเพลงจากรายการเพื่อเริ่มเล่น", color = sub)
        }
        return
    }
    val state = rememberLazyListState()
    // เปิดมาให้เห็นเพลงที่เล่นอยู่ (ตอนสุ่ม ประวัติอยู่ด้านบน)
    val nowRow = remember(sections) {
        var row = 0
        for ((title, list) in sections) {
            if (list.isEmpty() && title != "คิวของคุณ") continue
            if (title == "กำลังเล่น") break
            row += 1 + list.size
        }
        row
    }
    LaunchedEffect(cur) { state.scrollToItem(nowRow) }
    LazyColumn(Modifier.fillMaxSize().padding(vertical = 12.dp), state = state) {
        for ((title, list) in sections) {
            if (list.isEmpty() && title != "คิวของคุณ") continue
            item(key = "h-$title") {
                Text(title, color = fg, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
            }
            items(list, key = { "$title-$it" }) { idx -> QueueRow(player, idx, idx == cur, fg, sub, onJump) }
            if (title == "คิวของคุณ") {
                item(key = "shuffle-note") {
                    Text(
                        if (list.isEmpty()) "กดจุด 3 จุดที่เพลง > \"เล่นถัดไป\" เพื่อจองเพลงถัดไป\nนอกนั้นสุ่มให้อัตโนมัติ" else "หลังจากนี้สุ่มให้อัตโนมัติ",
                        color = sub, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun QueueRow(player: MediaController, idx: Int, now: Boolean, fg: Color, sub: Color, onJump: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    if (idx >= player.mediaItemCount) return
    val item = player.getMediaItemAt(idx)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (now) fg.copy(alpha = 0.08f) else Color.Transparent)
            .clickable { onJump(idx) }.padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Cover(item.localConfiguration?.uri, 44.dp, corner = 8.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                item.mediaMetadata.title?.toString() ?: "-", color = if (now) colors.primary else fg,
                fontWeight = if (now) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(item.mediaMetadata.artist?.toString() ?: "", color = sub, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (now) PlayingBars(colors.primary, player.showsPause(), Modifier.padding(end = 4.dp))
    }
}

// เนื้อเพลง: ดึงจากอินเทอร์เน็ตครั้งแรก (LRCLIB) แล้วเก็บไว้ในเครื่อง
// แบบมีเวลา: บรรทัดที่ร้องอยู่เด่นขึ้นและเลื่อนตามเพลงเอง แตะบรรทัดเพื่อกระโดดไปท่อนนั้น
// หาไม่เจอ/ได้ผิดเพลง: กด "ค้นหาเอง" พิมพ์ชื่อเพลง/ศิลปินเอง ผลที่ได้จะจำไว้กับเพลงนี้
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
// id = เพลงที่เล่นอยู่ ส่งเข้ามาตรงๆ เพื่อให้หน้านี้วาดใหม่ทันทีที่เปลี่ยนเพลง
// (ถ้ารับแค่ player ตัวเดิม Compose จะข้ามการวาดใหม่ เนื้อเพลงเลยค้างเป็นเพลงก่อน)
private fun LyricsView(player: MediaController, id: String?, fg: Color, sub: Color) {
    val context = LocalContext.current
    val item = player.currentMediaItem
    val title = item?.mediaMetadata?.title?.toString().orEmpty()
    val artist = item?.mediaMetadata?.artist?.toString().orEmpty()
    var retry by remember { mutableStateOf(0) }
    var lastError by remember { mutableStateOf("") } // รายละเอียดข้อผิดพลาด ไว้บอกผู้พัฒนาว่าทำไมโหลดไม่ได้
    var manual by remember(id) { mutableStateOf(false) }
    var picked by remember(id) { mutableStateOf<LyricsData?>(null) } // ผลจากการค้นเอง
    // "loading" / "none" / "offline" / LyricsData
    val upgraded = Lyrics.version // ได้แบบรายคำมาทีหลัง = โหลดใหม่ให้เอง
    // ผลเก็บคู่กับ id เพลงที่โหลด: เปลี่ยนเพลงแล้วไม่โชว์เนื้อของเพลงก่อน (ระหว่างอัปเกรดเพลงเดิมยังโชว์ของเดิมได้ ไม่กระพริบ)
    val loaded by produceState<Pair<String?, Any>>(null to "loading", id, retry, upgraded) {
        if (value.first != id || value.second !is LyricsData) value = id to "loading"
        if (item == null || id == null) {
            value = id to "none"
            return@produceState
        }
        var d = player.duration
        var tries = 0
        while (d <= 0 && tries < 50) { kotlinx.coroutines.delay(200); d = player.duration; tries++ }
        value = id to withContext(Dispatchers.IO) {
            try {
                Lyrics.load(context, id, title, artist, if (d > 0) d / 1000 else 0) ?: "none"
            } catch (e: Exception) {
                lastError = "${e.javaClass.simpleName}: ${e.message ?: ""}".take(160)
                "offline"
            }
        }
    }
    val result: Any = if (loaded.first == id) loaded.second else "loading"

    // ค้นเนื้อเพลงเอง: หน้าต่างลอย (ระบบดันขึ้นเหนือคีย์บอร์ดให้เอง ช่องพิมพ์ไม่โดนบัง)
    if (manual && id != null) {
        ManualLyricsSearch(id, title, artist, onNone = { picked = null; manual = false; retry++ }, onDone = { found -> if (found != null) picked = found; manual = false })
    }

    val r = picked ?: result
    if (r !is LyricsData) {
        // เคยกด "ไม่มีเนื้อ" ไว้ = บอกให้ชัด ปุ่ม "หาใหม่" จะล้างค่านั้นแล้วค้นใหม่
        val markedNone = r == "none" && id != null && Lyrics.isMarkedNone(context, id)
        Column(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                when {
                    r == "loading" -> "กำลังหาเนื้อเพลง..."
                    r == "offline" -> "โหลดเนื้อเพลงไม่ได้ ต้องต่ออินเทอร์เน็ตครั้งแรก"
                    markedNone -> "ตั้งไว้ว่าเพลงนี้ไม่มีเนื้อ"
                    else -> "ไม่พบเนื้อเพลงของเพลงนี้"
                },
                color = fg, style = MaterialTheme.typography.titleMedium
            )
            if (r == "none") {
                Text("ค้นด้วย: $title · $artist", color = sub, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
            }
            if (r == "offline" && lastError.isNotBlank()) {
                Text(lastError, color = sub, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 6.dp))
            }
            if (r != "loading") {
                Row(Modifier.padding(top = 8.dp)) {
                    // ลองใหม่ = ค้นจากอินเทอร์เน็ตใหม่จริง (ล้างค่า "ไม่มีเนื้อ" ที่เคยตั้งไว้ด้วย)
                    androidx.compose.material3.TextButton(onClick = {
                        if (id != null) Lyrics.forgetNone(context, id)
                        retry++
                    }) { Text(if (markedNone) "หาใหม่" else "ลองใหม่") }
                    androidx.compose.material3.TextButton(onClick = { manual = true }) { Text("ค้นหาเอง") }
                }
            }
        }
        return
    }

    val state = rememberLazyListState()
    if (r.synced.isEmpty()) {
        Column(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(vertical = 16.dp), state = state) {
                item {
                    Text(r.plain, color = fg, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                }
                item { LyricsCredit(sub, r) { manual = true } }
            }
            // เนื้อเพลงแบบไม่มีจังหวะก็แก้ได้: ปุ่มเห็นตลอด
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                IconButton(onClick = { manual = true }) { Icon(Icons.Filled.EditNote, "เนื้อเพลงผิด ค้นหาใหม่", tint = sub) }
            }
        }
        return
    }

    // ตำแหน่งเพลงทุกเฟรม (ลื่นแบบ Spotify) + ค่าเลื่อนจังหวะของเพลงนี้
    // อ่านตำแหน่งเฉพาะในบรรทัดที่กำลังร้อง หน้าจอส่วนอื่นจึงไม่ต้องวาดใหม่ทุกเฟรม
    var offset by remember(id) { mutableLongStateOf(if (id != null) Lyrics.offset(context, id) else 0L) }
    // ไฟล์ยาวกว่าต้นฉบับ (MV จาก YouTube): ฟังไฟล์หาจุดที่เพลงเริ่มจริง แล้วหน่วงเนื้อเพลงให้อัตโนมัติ (คำนวณครั้งเดียวต่อเพลง)
    val fileUri = item?.localConfiguration?.uri
    val alignKey = "$id@${r.durationMs}"
    val intro by produceState(if (id != null) AudioAlign.cached(context, alignKey) ?: 0L else 0L, alignKey) {
        if (id == null || fileUri == null || AudioAlign.cached(context, alignKey) != null) return@produceState
        var d = player.duration
        var tries = 0
        while (d <= 0 && tries < 50) { kotlinx.coroutines.delay(200); d = player.duration; tries++ }
        value = withContext(Dispatchers.Default) { AudioAlign.introDelay(context, alignKey, fileUri, d, r.durationMs) }
    }
    val total = offset - intro // เวลาที่ใช้เทียบเนื้อเพลง = ตำแหน่งเพลง + ปรับเอง - อินโทร
    val liveOffset by rememberUpdatedState(total)
    val pos = remember { mutableLongStateOf(0L) }
    LaunchedEffect(player) {
        while (true) {
            withFrameMillis { }
            pos.longValue = player.currentPosition + liveOffset
        }
    }
    val lines = r.synced
    val line by remember(lines) { derivedStateOf { lines.indexOfLast { it.ms <= pos.longValue } } }
    // บรรทัดที่กำลังร้องอยู่ใกล้ด้านบนเสมอ (เว้นที่ให้เห็นบรรทัดก่อนหน้านิดเดียว)
    // เดิมเลื่อนไปที่ "2 บรรทัดก่อนหน้า": จอเตี้ย (มือถือเล็ก/แนวนอน) บรรทัดยาวที่ตัดขึ้นบรรทัดใหม่ดันบรรทัดปัจจุบันตกขอบล่างจนมองไม่เห็น
    LaunchedEffect(line) {
        if (line >= 0 && !state.isScrollInProgress) {
            val lead = (state.layoutInfo.viewportSize.height * 0.12f).toInt()
            state.animateScrollToItem(line, -lead)
        }
    }
    val style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold)
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    var adjusting by remember(id) { mutableStateOf(false) }
    // ซิงก์ด้วยมือ: กดค้างบรรทัดที่ได้ยินร้องอยู่ตอนนี้ = ตั้งให้บรรทัดนั้นตรงกับตำแหน่งเพลงตอนนี้ (ทั้งเพลงเลื่อนตาม จำไว้ต่อเพลง)
    fun syncTo(l: LyricLine) {
        offset = l.ms - player.currentPosition + intro
        if (id != null) Lyrics.setOffset(context, id, offset)
        haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
        android.widget.Toast.makeText(context, "ตั้งจังหวะตามบรรทัดนี้แล้ว", android.widget.Toast.LENGTH_SHORT).show()
    }
    Column(Modifier.fillMaxSize()) {
      BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        // ที่ว่างท้ายรายการเท่าความสูงจอ: ท่อนท้ายๆ ของเพลงก็เลื่อนขึ้นไปอยู่ด้านบนได้ ไม่ค้างอยู่ล่างจอ
        LazyColumn(
            Modifier.fillMaxSize().padding(vertical = 16.dp), state = state,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = maxHeight * 0.75f)
        ) {
            items(lines.size) { i ->
                val l = lines[i]
                val next = if (i + 1 < lines.size) lines[i + 1].ms else l.ms + 6000
                val mod = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                    .combinedClickable(onLongClick = { syncTo(l) }) { player.seekTo((l.ms - total).coerceAtLeast(0)) }.padding(vertical = 8.dp)
                if (i == line) {
                    KaraokeLine(l, next, pos, fg, style, mod)
                } else {
                    // ร้องไปแล้ว = จางนิดหน่อย / ยังไม่ถึง = จางมาก
                    Text(l.text.ifBlank { "♪" }, mod, color = fg.copy(alpha = if (i < line) 0.55f else 0.28f), style = style)
                }
            }
            item { LyricsCredit(sub, r) { manual = true } }
        }
      }
        // แถบล่างเนื้อเพลง (ไอคอนล้วน มินิมอล): ปรับจังหวะ / เนื้อเพลงผิด
        // กดปรับจังหวะแล้วเปลี่ยนเป็นปุ่มเลื่อน ช้าลง/เร็วขึ้น ทีละ 0.5 วิ (ค่าที่ปรับจำไว้กับเพลงนี้ ใช้ได้แม้ออฟไลน์)
        if (!adjusting) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                IconButton(onClick = { adjusting = true }) {
                    Icon(Icons.Filled.Tune, "ปรับจังหวะเนื้อเพลง", tint = if (offset != 0L) MaterialTheme.colorScheme.primary else sub)
                }
                IconButton(onClick = { manual = true }) {
                    Icon(Icons.Filled.EditNote, "เนื้อเพลงผิด ค้นหาใหม่", tint = sub)
                }
            }
        } else {
            Text(
                "กดค้างที่บรรทัดที่กำลังได้ยิน หรือเลื่อนทีละ 0.5 วิ",
                color = sub, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                fun nudge(d: Long) {
                    offset += d
                    if (id != null) Lyrics.setOffset(context, id, offset)
                }
                // เนื้อมาก่อนเสียง = ช้าลง / เนื้อมาช้ากว่าเสียง = เร็วขึ้น
                IconButton(onClick = { nudge(-500) }) { Icon(Icons.Filled.FastRewind, "เนื้อเพลงช้าลง 0.5 วินาที", tint = fg) }
                Text(
                    if (offset == 0L) "0.0 วิ" else "%+.1f วิ".format(offset / 1000.0),
                    color = sub, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(64.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                IconButton(onClick = { nudge(500) }) { Icon(Icons.Filled.FastForward, "เนื้อเพลงเร็วขึ้น 0.5 วินาที", tint = fg) }
                IconButton(onClick = { nudge(-offset) }, enabled = offset != 0L) {
                    Icon(Icons.Filled.RestartAlt, "ล้างค่าที่ปรับ", tint = if (offset != 0L) sub else sub.copy(alpha = 0.3f))
                }
                IconButton(onClick = { adjusting = false }) { Icon(Icons.Filled.Check, "เสร็จ", tint = MaterialTheme.colorScheme.primary) }
            }
        }
    }
}
// แบ่งข้อความเป็นตัวอักษรที่มองเห็น (สระ/วรรณยุกต์ไทยติดไปกับพยัญชนะ ไม่แยกออกมาลอย)
private fun graphemes(s: String): List<String> {
    val it = java.text.BreakIterator.getCharacterInstance()
    it.setText(s)
    val out = ArrayList<String>()
    var start = it.first()
    var end = it.next()
    while (end != java.text.BreakIterator.DONE) {
        out.add(s.substring(start, end))
        start = end
        end = it.next()
    }
    return out
}

// บรรทัดที่กำลังร้อง: ตัวอักษรค่อยๆ สว่างขึ้นตามเวลาที่ร้องจริง
// มีเวลารายคำ (KRC) ใช้ตามนั้น ไม่มีก็กระจายเวลาของบรรทัดให้ทั่วตัวอักษร
@Composable
private fun KaraokeLine(l: LyricLine, nextMs: Long, pos: androidx.compose.runtime.LongState, fg: Color, style: androidx.compose.ui.text.TextStyle, modifier: Modifier) {
    // ไม่มีเวลารายคำ: สว่างทั้งบรรทัดแบบ Spotify (ไม่เดาไล่สีเอง เพราะเดาแล้วไม่ตรงเสียงร้อง)
    if (l.words.isEmpty()) {
        Text(l.text.ifBlank { "♪" }, modifier, color = fg, style = style)
        return
    }
    val chunks = remember(l) {
        val words = l.words.ifEmpty {
            // ไม่รู้เวลารายคำ: ประมาณว่าร้องจบก่อนบรรทัดถัดไป และไม่ช้ากว่าราว 1/4 วินาทีต่อตัวอักษร
            val n = graphemes(l.text).size
            val end = if (l.end > 0) l.end else minOf(nextMs - 150, l.ms + n * 260L + 900)
            listOf(LyricWord(l.ms, maxOf(end, l.ms + 300), l.text))
        }
        words.map { it to graphemes(it.text) }
    }
    val dim = fg.copy(alpha = 0.32f)
    val now = pos.longValue
    val text = androidx.compose.ui.text.buildAnnotatedString {
        for ((w, gs) in chunks) {
            val span = (w.end - w.start).coerceAtLeast(1)
            val lit = ((now - w.start).toFloat() / span).coerceIn(0f, 1f) * gs.size
            for ((k, g) in gs.withIndex()) {
                val a = (lit - k).coerceIn(0f, 1f)
                pushStyle(androidx.compose.ui.text.SpanStyle(color = lerp(dim, fg, a)))
                append(g)
                pop()
            }
        }
    }
    Text(text, modifier, style = style)
}

// แก้เนื้อเพลงเอง 2 แบบ: ค้นหาใหม่ (พิมพ์ชื่อเพลง/ศิลปิน) หรือพิมพ์/วางเนื้อเพลงเองทั้งเพลง
@Composable
private fun ManualLyricsSearch(id: String, title: String, artist: String, onNone: () -> Unit, onDone: (LyricsData?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(0) } // 0 = ค้นหา, 1 = พิมพ์เอง
    var t by remember { mutableStateOf(Lyrics.cleanTitle(title)) }
    var a by remember { mutableStateOf(Lyrics.cleanArtist(artist).takeUnless { it.startsWith("<unknown", true) }.orEmpty()) }
    var typed by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    val colors = MaterialTheme.colorScheme
    val fg = colors.onSurface
    val sub = colors.onSurfaceVariant
    androidx.compose.ui.window.Dialog(onDismissRequest = { if (!busy) onDone(null) }) {
    androidx.compose.material3.Surface(shape = RoundedCornerShape(24.dp), color = colors.surface) {
    Column(Modifier.fillMaxWidth().padding(20.dp)) {
        // สลับ ค้นหา / พิมพ์เอง (ปุ่มแคปซูลแบบมินิมอล)
        Row(Modifier.clip(CircleShape).background(colors.surfaceVariant).padding(3.dp)) {
            for ((i, label) in listOf("ค้นหา", "พิมพ์เอง").withIndex()) {
                val on = mode == i
                Box(
                    Modifier.clip(CircleShape).background(if (on) colors.surface else Color.Transparent)
                        .clickable { mode = i; msg = "" }.padding(horizontal = 16.dp, vertical = 6.dp)
                ) { Text(label, color = if (on) fg else sub, style = MaterialTheme.typography.labelLarge) }
            }
        }
        Spacer(Modifier.height(14.dp))
        if (mode == 0) {
            androidx.compose.material3.OutlinedTextField(t, { t = it }, Modifier.fillMaxWidth(), label = { Text("ชื่อเพลง") }, singleLine = true, shape = RoundedCornerShape(12.dp))
            Spacer(Modifier.height(8.dp))
            androidx.compose.material3.OutlinedTextField(a, { a = it }, Modifier.fillMaxWidth(), label = { Text("ศิลปิน (ไม่ใส่ก็ได้)") }, singleLine = true, shape = RoundedCornerShape(12.dp))
        } else {
            androidx.compose.material3.OutlinedTextField(
                typed, { typed = it }, Modifier.fillMaxWidth().height(220.dp),
                placeholder = { Text("วางหรือพิมพ์เนื้อเพลง บรรทัดละท่อน\nมีเวลาแบบ [00:12.34] นำหน้าบรรทัด = ไล่ตามจังหวะได้") },
                shape = RoundedCornerShape(12.dp)
            )
        }
        if (msg.isNotEmpty()) Text(msg, color = sub, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            // เนื้อที่ได้ผิดเพลง และเพลงนี้ไม่มีเนื้อในฐานข้อมูล: ลบทิ้งและไม่หาให้อีก
            androidx.compose.material3.TextButton(onClick = { Lyrics.markNone(context, id); onNone() }, enabled = !busy) { Text("เพลงนี้ไม่มีเนื้อ", color = sub) }
            Spacer(Modifier.weight(1f))
            androidx.compose.material3.TextButton(onClick = { onDone(null) }, enabled = !busy) { Text("ยกเลิก") }
            if (mode == 0) {
                androidx.compose.material3.Button(
                    onClick = {
                        busy = true
                        msg = "กำลังค้นหา..."
                        scope.launch {
                            val found = withContext(Dispatchers.IO) {
                                try { Lyrics.search(context, id, t.trim(), a.trim()) } catch (e: Exception) { msg = "ต่ออินเทอร์เน็ตไม่ได้"; null }
                            }
                            busy = false
                            if (found != null) onDone(found) else if (msg == "กำลังค้นหา...") msg = "ไม่พบ ลองเปลี่ยนชื่อ หรือกด \"พิมพ์เอง\""
                        }
                    },
                    enabled = !busy && t.isNotBlank()
                ) { Text("ค้นหา") }
            } else {
                androidx.compose.material3.Button(
                    onClick = {
                        scope.launch {
                            val saved = withContext(Dispatchers.IO) { Lyrics.saveTyped(context, id, typed) }
                            if (saved != null) onDone(saved) else msg = "ใส่เนื้อเพลงก่อน"
                        }
                    },
                    enabled = typed.isNotBlank()
                ) { Text("บันทึก") }
            }
        }
    }
    }
    }
}
@Composable
private fun LyricsCredit(sub: Color, data: LyricsData, onWrong: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            (if (data.wordSynced) "ไล่ตามคำร้อง" else if (data.synced.isNotEmpty()) "ทีละบรรทัด (แหล่งนี้ไม่มีเวลารายคำ)" else "ไม่มีจังหวะ") +
                " · " + data.source.ifBlank { "อินเทอร์เน็ต" }, color = sub, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
        androidx.compose.material3.TextButton(onClick = onWrong) { Text("ไม่ใช่เพลงนี้? ค้นหาเอง", style = MaterialTheme.typography.labelMedium) }
    }
}
