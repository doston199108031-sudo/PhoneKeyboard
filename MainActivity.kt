package com.example.keypad

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors

@SuppressLint("MissingPermission")
class MainActivity : Activity() {

    companion object {
        // HID klaviatura kodlari (USB HID Usage Table)
        const val KEY_A = 0x04
        const val KEY_D = 0x07
        const val KEY_E = 0x08
        const val KEY_K = 0x0E
        const val KEY_L = 0x0F
        const val KEY_R = 0x15
        const val KEY_S = 0x16
        const val KEY_W = 0x1A
        const val KEY_RIGHT = 0x4F
        const val KEY_LEFT = 0x50
        const val KEY_DOWN = 0x51
        const val KEY_UP = 0x52
        const val EMPTY = -1

        val LABELS = mapOf(
            KEY_W to "W", KEY_E to "E", KEY_R to "R",
            KEY_A to "A", KEY_S to "S", KEY_D to "D",
            KEY_K to "K", KEY_L to "L",
            KEY_UP to "↑", KEY_LEFT to "←", KEY_DOWN to "↓", KEY_RIGHT to "→"
        )

        // Boshlang'ich joylashuv (18 ta katak, chapdan o'ngga, yuqoridan pastga)
        val DEFAULT_SLOTS = intArrayOf(
            EMPTY, KEY_W, KEY_E, KEY_R,
            KEY_A, KEY_S, KEY_D, EMPTY,
            KEY_K, KEY_L,
            EMPTY, EMPTY,
            EMPTY, KEY_UP, EMPTY,
            KEY_LEFT, KEY_DOWN, KEY_RIGHT
        )

        // Standart 8 baytli klaviatura hisoboti (modifier, reserved, 6 ta tugma)
        val DESCRIPTOR: ByteArray = intArrayOf(
            0x05, 0x01, 0x09, 0x06, 0xA1, 0x01, 0x05, 0x07,
            0x19, 0xE0, 0x29, 0xE7, 0x15, 0x00, 0x25, 0x01,
            0x75, 0x01, 0x95, 0x08, 0x81, 0x02, 0x95, 0x01,
            0x75, 0x08, 0x81, 0x01, 0x95, 0x05, 0x75, 0x01,
            0x05, 0x08, 0x19, 0x01, 0x29, 0x05, 0x91, 0x02,
            0x95, 0x01, 0x75, 0x03, 0x91, 0x01, 0x95, 0x06,
            0x75, 0x08, 0x15, 0x00, 0x25, 0x65, 0x05, 0x07,
            0x19, 0x00, 0x29, 0x65, 0x81, 0x00, 0xC0
        ).map { it.toByte() }.toByteArray()
    }

    private lateinit var status: TextView
    private lateinit var editBtn: Button
    private lateinit var resetBtn: Button
    private var lastStatus = "Bluetooth tayyorlanmoqda..."

    private var adapter: BluetoothAdapter? = null
    private var hid: BluetoothHidDevice? = null
    private var host: BluetoothDevice? = null
    private val pressed = LinkedHashSet<Int>()
    private val executor = Executors.newSingleThreadExecutor()

    // Joylashuv
    private var slotCodes = DEFAULT_SLOTS.copyOf()
    private val slots = ArrayList<TextView>()
    private var editMode = false
    private var selected = -1

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            setStatus(if (registered) "Tayyor. \"Ulash\" tugmasini bosing" else "Ro'yxatdan o'tmadi")
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    host = device
                    setStatus("Ulandi: ${device.name ?: device.address}")
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    if (device == host) host = null
                    setStatus("Uzildi")
                }
            }
        }
    }

    private val serviceListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile == BluetoothProfile.HID_DEVICE) {
                val h = proxy as BluetoothHidDevice
                hid = h
                val sdp = BluetoothHidDeviceAppSdpSettings(
                    "Telefon Klaviatura", "Klaviatura", "Phone",
                    BluetoothHidDevice.SUBCLASS1_KEYBOARD, DESCRIPTOR
                )
                h.registerApp(sdp, null, null, executor, callback)
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile == BluetoothProfile.HID_DEVICE) hid = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        loadLayout()
        buildUi()
        adapter = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null) {
            setStatus("Bu telefonda Bluetooth yo'q")
            return
        }
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE), 1
            )
        } else {
            initHid()
        }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (results.isNotEmpty() && results.all { it == PackageManager.PERMISSION_GRANTED }) {
            initHid()
        } else {
            setStatus("Bluetooth ruxsati berilmadi")
        }
    }

    private fun initHid() {
        adapter?.getProfileProxy(this, serviceListener, BluetoothProfile.HID_DEVICE)
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            hid?.unregisterApp()
            adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid)
        } catch (_: Exception) {
        }
    }

    // ---------- Tugmalarni yuborish ----------

    private fun press(code: Int) = synchronized(pressed) { pressed.add(code); send() }
    private fun release(code: Int) = synchronized(pressed) { pressed.remove(code); send() }

    private fun send() {
        val h = hid ?: return
        val d = host ?: return
        val report = ByteArray(8)
        pressed.take(6).forEachIndexed { i, k -> report[2 + i] = k.toByte() }
        h.sendReport(d, 0, report)
    }

    // ---------- Ulash ----------

    private fun showDevices() {
        val devices = adapter?.bondedDevices?.toList().orEmpty()
        if (devices.isEmpty()) {
            AlertDialog.Builder(this)
                .setMessage("Juftlangan qurilma yo'q. \"Ko'rinadigan\" tugmasini bosing va kompyuterning Bluetooth sozlamalaridan telefonni toping.")
                .setPositiveButton("OK", null).show()
            return
        }
        val names = devices.map { it.name ?: it.address }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Kompyuterni tanlang")
            .setItems(names) { _, i ->
                setStatus("Ulanmoqda...")
                hid?.connect(devices[i])
            }.show()
    }

    private fun makeDiscoverable() {
        startActivity(
            Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
        )
    }

    // ---------- Joylashuvni saqlash / yuklash ----------

    private fun saveLayout() {
        getSharedPreferences("layout", MODE_PRIVATE).edit()
            .putString("slots", slotCodes.joinToString(",")).apply()
    }

    private fun loadLayout() {
        val s = getSharedPreferences("layout", MODE_PRIVATE).getString("slots", null) ?: return
        val arr = s.split(",").mapNotNull { it.toIntOrNull() }.toIntArray()
        if (arr.size == DEFAULT_SLOTS.size && arr.sorted() == DEFAULT_SLOTS.sorted()) {
            slotCodes = arr
        }
    }

    // ---------- Tahrirlash rejimi ----------

    private fun toggleEdit() {
        editMode = !editMode
        selected = -1
        synchronized(pressed) { pressed.clear(); send() }
        editBtn.text = if (editMode) "Tayyor" else "Tahrirlash"
        resetBtn.visibility = if (editMode) View.VISIBLE else View.GONE
        status.text = if (editMode)
            "Tahrirlash: ikkita katakni ketma-ket bosing, joylari almashadi"
        else lastStatus
        refreshAll()
    }

    private fun resetLayout() {
        slotCodes = DEFAULT_SLOTS.copyOf()
        selected = -1
        saveLayout()
        refreshAll()
    }

    private fun onSlotTouch(idx: Int, v: View, e: MotionEvent) {
        if (editMode) {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                if (selected == -1) {
                    selected = idx
                    refresh(idx)
                } else if (selected == idx) {
                    selected = -1
                    refresh(idx)
                } else {
                    val a = selected
                    selected = -1
                    val t = slotCodes[a]
                    slotCodes[a] = slotCodes[idx]
                    slotCodes[idx] = t
                    refresh(a)
                    refresh(idx)
                    saveLayout()
                }
            }
            return
        }
        val code = slotCodes[idx]
        if (code == EMPTY) return
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                v.isPressed = true
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                press(code)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                v.isPressed = false
                release(code)
            }
        }
    }

    // ---------- Interfeys ----------

    private fun setStatus(s: String) = runOnUiThread {
        lastStatus = s
        if (!editMode) status.text = s
    }

    private fun dp(x: Int) = (x * resources.displayMetrics.density).toInt()

    private fun shape(color: Int) = GradientDrawable().apply {
        cornerRadius = dp(14).toFloat()
        setColor(color)
    }

    private fun keyBg() = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), shape(0xFF4CAF50.toInt()))
        addState(intArrayOf(), shape(0xFF37474F.toInt()))
    }

    private fun refresh(idx: Int) {
        val v = slots[idx]
        val code = slotCodes[idx]
        v.text = LABELS[code] ?: ""
        v.background = when {
            idx == selected -> shape(0xFFFF9800.toInt())
            code == EMPTY -> shape(if (editMode) 0x28FFFFFF else Color.TRANSPARENT)
            else -> keyBg()
        }
    }

    private fun refreshAll() = slots.indices.forEach { refresh(it) }

    private fun lp(w: Int, h: Int, weight: Float) =
        LinearLayout.LayoutParams(w, h, weight).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }

    private fun slot(): View {
        val idx = slots.size
        val v = TextView(this).apply {
            textSize = 28f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            layoutParams = lp(0, MATCH_PARENT, 1f)
        }
        v.setOnTouchListener { view, e ->
            onSlotTouch(idx, view, e)
            true
        }
        slots.add(v)
        refresh(idx)
        return v
    }

    private fun row(vararg v: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
        v.forEach { addView(it) }
    }

    private fun col(weight: Float, vararg r: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, MATCH_PARENT, weight)
        r.forEach { addView(it) }
    }

    private fun buildUi() {
        slots.clear()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF121212.toInt())
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }

        status = TextView(this).apply {
            text = lastStatus
            setTextColor(Color.LTGRAY)
            textSize = 14f
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)
        }
        val connectBtn = Button(this).apply {
            text = "Ulash"
            setOnClickListener { showDevices() }
        }
        val discoverBtn = Button(this).apply {
            text = "Ko'rinadigan"
            setOnClickListener { makeDiscoverable() }
        }
        editBtn = Button(this).apply {
            text = "Tahrirlash"
            setOnClickListener { toggleEdit() }
        }
        resetBtn = Button(this).apply {
            text = "Tiklash"
            visibility = View.GONE
            setOnClickListener { resetLayout() }
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(52))
            addView(status)
            addView(resetBtn)
            addView(editBtn)
            addView(connectBtn)
            addView(discoverBtn)
        }

        // Katakchalar shu tartibda yaratiladi (DEFAULT_SLOTS bilan bir xil)
        val left = col(
            4f,
            row(slot(), slot(), slot(), slot()),
            row(slot(), slot(), slot(), slot())
        )
        val middle = col(
            2f,
            row(slot(), slot()),
            row(slot(), slot())
        )
        val right = col(
            3f,
            row(slot(), slot(), slot()),
            row(slot(), slot(), slot())
        )
        val keys = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
            addView(left)
            addView(middle)
            addView(right)
        }

        root.addView(top)
        root.addView(keys)
        setContentView(root)
    }
}
