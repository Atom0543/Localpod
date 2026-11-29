package com.sophonat.localpod

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// รูปจากอินเทอร์เน็ต (ปกตัวอย่างเล็กๆ ในตาราง)
@Composable
private fun NetImage(url: String, modifier: Modifier) {
    val img by produceState<ImageBitmap?>(null, url) {
        value = withContext(Dispatchers.IO) { CoverSearch.download(url)?.asImageBitmap() }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        val b = img
        if (b != null) Image(b, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
    }
}

// หาปกของเพลงเดียว: โชว์ผลจาก iTunes/Deezer เป็นตาราง แตะปกที่ใช่ แล้วบันทึกลงไฟล์เพลง
@Composable
fun CoverPickerDialog(song: Song, onDismiss: () -> Unit, onPick: (Bitmap) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var searchKey by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    val hits by produceState<List<CoverHit>?>(null, searchKey) {
        value = null
        value = withContext(Dispatchers.IO) {
            try { CoverSearch.search(song.title, song.artist, query.takeIf { searchKey > 0 }) } catch (e: Exception) { emptyList() }
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = colors.background) {
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onDismiss) { Icon(Icons.Filled.Close, "ปิด") }
                    Column(Modifier.weight(1f)) {
                        Text("หาปกจากอินเทอร์เน็ต", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(song.title, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                OutlinedTextField(
                    query, { query = it },
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    placeholder = { Text("ไม่เจอ? พิมพ์ชื่อเพลง + ศิลปินเอง") },
                    trailingIcon = { IconButton({ if (query.isNotBlank()) searchKey++ }) { Icon(Icons.Filled.Search, "ค้นหา") } },
                    singleLine = true, shape = RoundedCornerShape(16.dp)
                )
                val list = hits
                if (list == null || busy) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Text(if (busy) "กำลังบันทึกปก..." else "กำลังหาปก...", color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
                        }
                    }
                } else if (list.isEmpty()) {
                    Text("ไม่พบปก ลองพิมพ์ชื่อเพลงและศิลปินเองด้านบน", color = colors.onSurfaceVariant, modifier = Modifier.padding(16.dp))
                } else {
                    LazyVerticalGrid(GridCells.Fixed(2), Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(list, key = { it.full }) { h ->
                            Column(
                                Modifier.clip(RoundedCornerShape(12.dp)).clickable {
                                    busy = true
                                    scope.launch {
                                        val bmp = withContext(Dispatchers.IO) { CoverSearch.download(h.full) ?: CoverSearch.download(h.thumb) }
                                        busy = false
                                        if (bmp != null) onPick(bmp)
                                    }
                                }
                            ) {
                                NetImage(
                                    h.thumb,
                                    Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp))
                                        .then(if (h.confident) Modifier.border(2.dp, colors.primary, RoundedCornerShape(12.dp)) else Modifier)
                                )
                                Text(h.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                                Text("${h.artist} · ${h.source}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}
