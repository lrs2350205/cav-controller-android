@file:OptIn(ExperimentalMaterial3Api::class)

package com.cav.controller

import android.Manifest
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

@OptIn(ExperimentalMaterial3Api::class)
class MainActivity : ComponentActivity() {

    private val connected = mutableStateOf(false)
    private val deviceName = mutableStateOf("CAV TV AUDIO")
    private val volume = mutableIntStateOf(0)
    private val maxVolume = mutableIntStateOf(15)
    private val autoReconnect = mutableStateOf(true)

    private var adapter: BluetoothAdapter? = null
    private var cavDevice: BluetoothDevice? = null
    private var a2dpProxy: BluetoothA2dp? = null
    private lateinit var audioManager: AudioManager
    private var prefs: SharedPreferences? = null

    private val requestBtPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) setupBluetooth() else toast("需要蓝牙权限才能读取连接状态")
    }

    private val a2dpListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
            if (profile == BluetoothProfile.A2DP) a2dpProxy = proxy as? BluetoothA2dp
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile == BluetoothProfile.A2DP) a2dpProxy = null
        }
    }

    private val audioStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshConnectionState()
            refreshVolume()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        prefs = getSharedPreferences("cav", MODE_PRIVATE)
        autoReconnect.value = prefs?.getBoolean("auto_reconnect", true) ?: true
        audioManager = getSystemService(AudioManager::class.java)
        adapter = BluetoothAdapter.getDefaultAdapter()

        val filter = IntentFilter().apply {
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(
            this,
            audioStateReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        if (hasBtPermission()) setupBluetooth() else {
            requestBtPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
        }

        setContent {
            MaterialTheme {
                AppShell(
                    connected = connected.value,
                    deviceName = deviceName.value,
                    volume = volume.intValue,
                    maxVolume = maxVolume.intValue,
                    autoReconnect = autoReconnect.value,
                    onAddDevice = { openBluetoothSettings() },
                    onDisconnect = { disconnectCav() },
                    onPlay = { sendKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
                    onPrev = { sendKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS) },
                    onNext = { sendKey(KeyEvent.KEYCODE_MEDIA_NEXT) },
                    onVolume = { v ->
                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
                        volume.intValue = v
                    },
                    onAutoReconnect = { v ->
                        autoReconnect.value = v
                        prefs?.edit()?.putBoolean("auto_reconnect", v)?.apply()
                    },
                    onInput = { src -> toast("请在音响机身切换到 $src") }
                )
            }
        }
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(audioStateReceiver)
        } catch (e: Exception) {
        }
        try {
            a2dpProxy?.let { proxy -> adapter?.closeProfileProxy(BluetoothProfile.A2DP, proxy) }
        } catch (e: Exception) {
        }
        super.onDestroy()
    }

    private fun hasBtPermission(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    }

    private fun setupBluetooth() {
        adapter = BluetoothAdapter.getDefaultAdapter()
        findCavDevice()
        refreshConnectionState()
        refreshVolume()
        connectA2dpProxy()
    }

    private fun findCavDevice() {
        if (!hasBtPermission()) return
        cavDevice = try {
            adapter?.bondedDevices?.firstOrNull { device ->
                val name = try {
                    device.name
                } catch (e: SecurityException) {
                    null
                }
                name?.contains("CAV", ignoreCase = true) == true
            }
        } catch (e: SecurityException) {
            null
        }
    }

    private fun refreshConnectionState() {
        val state = try {
            adapter?.getProfileConnectionState(BluetoothProfile.A2DP)
                ?: BluetoothProfile.STATE_DISCONNECTED
        } catch (e: SecurityException) {
            if (audioManager.isBluetoothA2dpOn) {
                BluetoothProfile.STATE_CONNECTED
            } else {
                BluetoothProfile.STATE_DISCONNECTED
            }
        }
        connected.value = state == BluetoothProfile.STATE_CONNECTED
        val name = try {
            cavDevice?.name
        } catch (e: SecurityException) {
            null
        }
        deviceName.value = name ?: "CAV TV AUDIO"
    }

    private fun refreshVolume() {
        maxVolume.intValue = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        volume.intValue = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
    }

    private fun connectA2dpProxy() {
        if (!hasBtPermission()) return
        try {
            adapter?.getProfileProxy(this, a2dpListener, BluetoothProfile.A2DP)
        } catch (e: SecurityException) {
        }
    }

    private fun sendKey(code: Int) {
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun disconnectCav() {
        val device = cavDevice
        if (device == null) {
            toast("未找到已配对的 CAV 设备")
            return
        }
        val proxy = a2dpProxy
        if (proxy != null) {
            try {
                val method = BluetoothA2dp::class.java.getDeclaredMethod(
                    "disconnect",
                    BluetoothDevice::class.java
                )
                method.isAccessible = true
                method.invoke(proxy, device)
                toast("已发送断开请求")
                return
            } catch (e: Exception) {
            }
        }
        toast("请在系统蓝牙设置中断开")
        openBluetoothSettings()
    }

    private fun openBluetoothSettings() {
        try {
            startActivity(Intent(AndroidSettings.ACTION_BLUETOOTH_SETTINGS))
        } catch (e: Exception) {
            toast("无法打开蓝牙设置")
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun AppShell(
    connected: Boolean,
    deviceName: String,
    volume: Int,
    maxVolume: Int,
    autoReconnect: Boolean,
    onAddDevice: () -> Unit,
    onDisconnect: () -> Unit,
    onPlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onVolume: (Int) -> Unit,
    onAutoReconnect: (Boolean) -> Unit,
    onInput: (String) -> Unit
) {
    var tab by remember { mutableIntStateOf(0) }
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("CAV 音响控制") })
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Icon(Icons.Default.Devices, contentDescription = null) },
                    label = { Text("设备") }
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(Icons.Default.PlayArrow, contentDescription = null) },
                    label = { Text("播放") }
                )
                NavigationBarItem(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text("设置") }
                )
            }
        }
    ) { padding ->
        Box(
            Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            when (tab) {
                0 -> DeviceScreen(connected, deviceName, onAddDevice, onDisconnect)
                1 -> PlaybackScreen(volume, maxVolume, onPlay, onPrev, onNext, onVolume)
                2 -> SettingsScreen(autoReconnect, onAutoReconnect, onInput)
            }
        }
    }
}

@Composable
private fun DeviceScreen(
    connected: Boolean,
    deviceName: String,
    onAdd: () -> Unit,
    onDisconnect: () -> Unit
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(deviceName, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "A2DP 音频 · AVRCP 控制",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                AssistChip(
                    onClick = {},
                    enabled = false,
                    label = { Text(if (connected) "已连接" else "未连接") }
                )
            }
        }
        Button(onClick = onAdd, modifier = Modifier.fillMaxWidth()) {
            Text("添加设备")
        }
        OutlinedButton(onClick = onDisconnect, modifier = Modifier.fillMaxWidth()) {
            Text("断开连接")
        }
        Text(
            "最近设备",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(deviceName, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun PlaybackScreen(
    volume: Int,
    maxVolume: Int,
    onPlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onVolume: (Int) -> Unit
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            Modifier.size(140.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.secondaryContainer
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Default.PlayArrow,
                    contentDescription = null,
                    Modifier.size(56.dp),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
        Text("CAV TV AUDIO", style = MaterialTheme.typography.titleMedium)
        Text(
            "蓝牙音响",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            OutlinedButton(onClick = onPrev) { Text("上一曲") }
            Button(onClick = onPlay) { Text("播放 / 暂停") }
            OutlinedButton(onClick = onNext) { Text("下一曲") }
        }
        Text(
            "音量",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Slider(
                value = volume.toFloat(),
                onValueChange = { onVolume(it.toInt()) },
                valueRange = 0f..maxVolume.toFloat(),
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Text("$volume")
        }
    }
}

@Composable
private fun SettingsScreen(
    autoReconnect: Boolean,
    onAutoReconnect: (Boolean) -> Unit,
    onInput: (String) -> Unit
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            "输入源（需在机身切换）",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { onInput("LINE") },
                modifier = Modifier.weight(1f)
            ) { Text("LINE") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(
                onClick = { onInput("USB") },
                modifier = Modifier.weight(1f)
            ) { Text("USB") }
        }
        Row(Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { onInput("光纤") },
                modifier = Modifier.weight(1f)
            ) { Text("光纤") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(
                onClick = { onInput("同轴") },
                modifier = Modifier.weight(1f)
            ) { Text("同轴") }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("自动重连")
            Switch(checked = autoReconnect, onCheckedChange = onAutoReconnect)
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("蓝牙信息")
            Text(
                "A2DP · AVRCP",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            "旧 app 的云端功能已停止，本机只保留标准蓝牙控制。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
