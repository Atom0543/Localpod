package com.sophonat.localpod

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import android.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken

class MainActivity : ComponentActivity() {
    private var controller by mutableStateOf<MediaController?>(null)
    private var themeMode by mutableStateOf("system") // system / light / dark
    private var permission by mutableStateOf("waiting") // waiting / granted / denied

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        themeMode = ThemePrefs.load(this)

        val audioPerm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE
        val asks = if (Build.VERSION.SDK_INT >= 33) arrayOf(audioPerm, Manifest.permission.POST_NOTIFICATIONS)
        else arrayOf(audioPerm)

        val launcher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            if (result[audioPerm] == true) {
                permission = "granted"
            } else {
                permission = "denied"
            }
        }
        if (ContextCompat.checkSelfPermission(this, audioPerm) == PackageManager.PERMISSION_GRANTED) {
            permission = "granted"
        } else {
            launcher.launch(asks)
        }

        connect()

        // วาดเต็มจอรวมถึงตรงรอยบากกล้องหน้า (ตอนนอนมือถือรอยบากอยู่ด้านข้าง ไม่งั้นจะเป็นแถบดำ)
        if (Build.VERSION.SDK_INT >= 30) {
            window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        }

        setContent {
            val dark = isDark(themeMode)
            // ไอคอนแถบสถานะ/แถบนำทางต้องตัดกับพื้นหลังตามธีม
            SideEffect {
                val bar = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = bar, navigationBarStyle = bar)
            }
            // นอนมือถือ = เต็มจอ: ซ่อนแถบสถานะ/แถบนำทาง (ปัดจากขอบจอเพื่อเรียกชั่วคราว) / ตั้งมือถือ = แสดงตามปกติ
            val landscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            androidx.compose.runtime.LaunchedEffect(landscape) {
                val bars = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
                if (landscape) {
                    bars.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    bars.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                } else {
                    bars.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                }
            }
            LocalPodTheme(dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    val c = controller
                    // ไม่เว้นขอบทั้งแอป: แต่ละหน้าเว้นขอบเอง พื้นหลัง (เช่นสีจากปกในหน้าเพลง) จึงลามถึงขอบจอและรอยบากกล้อง
                    Box(Modifier.fillMaxSize()) {
                        if (permission == "denied") {
                            Text("ต้องอนุญาตให้อ่านไฟล์เพลงก่อน (ไปที่ ตั้งค่า > แอป > LocalPod)", Modifier.safeDrawingPadding().padding(24.dp))
                        } else if (permission == "waiting" || c == null) {
                            CircularProgressIndicator(Modifier.align(Alignment.Center))
                        } else {
                            App(c, ::send, themeMode) {
                                themeMode = ThemePrefs.next(themeMode)
                                ThemePrefs.save(this@MainActivity, themeMode)
                            }
                        }
                    }
                }
            }
        }
    }

    // การเชื่อมต่อกับตัวเล่นเพลง (PlaybackService)
    // บั๊กเดิม: เปิดแอปค้างไว้ หรือออกแล้วกลับเข้าทาง widget การเชื่อมต่ออาจหลุดเงียบๆ (ตัวเล่นถูกปิด/สร้างใหม่)
    // หน้าจอยังกดได้แต่คำสั่งไม่ถึงตัวเล่น และถ้าต่อใหม่ไม่สำเร็จก็ไม่เคยลองซ้ำ
    // ตอนนี้: ทุกคำสั่งผ่าน send() ถ้ายังไม่เชื่อมต่อ จะเก็บคำสั่งไว้ ต่อใหม่ แล้วค่อยสั่งทันทีที่ต่อได้ (ลองซ้ำจนสำเร็จระหว่างเปิดแอป)
    private var connecting = false
    private var started = false
    private val handler = Handler(Looper.getMainLooper())
    private val pending = ArrayList<(MediaController) -> Unit>()

    private fun send(action: (MediaController) -> Unit) {
        val c = controller
        if (c != null && c.isConnected) {
            action(c)
        } else {
            pending.add(action)
            connect()
        }
    }

    private fun connect() {
        if (connecting || isDestroyed) return
        if (controller?.isConnected == true) return
        connecting = true
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token)
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(controller: MediaController) {
                    if (this@MainActivity.controller === controller && !isDestroyed) connect()
                }
            })
            .buildAsync()
        future.addListener({
            connecting = false
            try {
                val c = future.get()
                if (isDestroyed) {
                    c.release()
                    return@addListener
                }
                val old = controller
                controller = c
                // ปล่อยตัวเก่าหลังหน่วงสั้นๆ ให้หน้าจอเลิกฟังตัวเก่าก่อน
                if (old != null && old !== c) handler.postDelayed({ old.release() }, 1000)
                val todo = pending.toList()
                pending.clear()
                todo.forEach { it(c) }
            } catch (e: Exception) {
                // ต่อไม่ได้ (เช่นตัวเล่นกำลังปิดตัว) ลองใหม่อีกครั้งเร็วๆ ระหว่างที่แอปยังเปิดอยู่
                if (started || pending.isNotEmpty()) handler.postDelayed({ connect() }, 700)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onStart() {
        super.onStart()
        started = true
        connect()
    }

    override fun onStop() {
        started = false
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        controller?.release()
        super.onDestroy()
    }
}
