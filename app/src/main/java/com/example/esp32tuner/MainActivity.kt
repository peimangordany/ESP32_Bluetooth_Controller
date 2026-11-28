package com.example.esp32tuner

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.example.esp32tuner.databinding.ActivityMainBinding
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val sppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val targetName = "ESP32-Tuner"

    private var bluetoothAdapter: BluetoothAdapter? = null
    private var socket: BluetoothSocket? = null
    private var outputStream: OutputStream? = null
    private var inputStream: InputStream? = null
    private var connectedThread: Thread? = null
    private var isConnected = false

    private val foundDevices = mutableListOf<BluetoothDevice>()
    private lateinit var deviceAdapter: ArrayAdapter<String>

    private val uiHandler = Handler(Looper.getMainLooper())

    private val REQUEST_PERMISSIONS = 1001

    // -------------------------------------------------------------------------
    // Lifecycle
    // -------------------------------------------------------------------------
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        bluetoothAdapter = btManager.adapter

        if (bluetoothAdapter == null) {
            Toast.makeText(this, "Bluetooth not supported on this device", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        deviceAdapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, mutableListOf())
        binding.listDevices.adapter = deviceAdapter

        setupClickListeners()
        updateUiState()
        requestNeededPermissions()
    }

    override fun onDestroy() {
        super.onDestroy()
        disconnect()
        try {
            unregisterReceiver(discoveryReceiver)
        } catch (_: Exception) { }
    }

    // -------------------------------------------------------------------------
    // Permissions
    // -------------------------------------------------------------------------
    private fun requestNeededPermissions() {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN)
                != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.BLUETOOTH_SCAN)
            }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        }
        if (perms.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, perms.toTypedArray(), REQUEST_PERMISSIONS)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_PERMISSIONS) {
            if (grantResults.any { it != PackageManager.PERMISSION_GRANTED }) {
                Toast.makeText(this, "Bluetooth permissions are required", Toast.LENGTH_LONG).show()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun hasConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
                    PackageManager.PERMISSION_GRANTED
        } else true
    }

    @SuppressLint("MissingPermission")
    private fun hasScanPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) ==
                    PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
                    PackageManager.PERMISSION_GRANTED
        }
    }

    // -------------------------------------------------------------------------
    // UI
    // -------------------------------------------------------------------------
    private fun setupClickListeners() {
        binding.btnScan.setOnClickListener { startScanAndConnect() }
        binding.btnDisconnect.setOnClickListener { disconnect() }

        binding.btnModeMic.setOnClickListener {
            sendCommand("MIC")
            showMicPanel()
        }
        binding.btnModeStepper.setOnClickListener {
            sendCommand("STEPPER")
            showStepperPanel()
        }

        binding.btnLeft.setOnClickListener { sendMove("L") }
        binding.btnRight.setOnClickListener { sendMove("R") }

        binding.listDevices.setOnItemClickListener { _, _, position, _ ->
            if (position < foundDevices.size) {
                val device = foundDevices[position]
                stopDiscovery()
                binding.listDevices.visibility = View.GONE
                connectToDevice(device)
            }
        }
    }

    private fun updateUiState() {
        binding.btnDisconnect.isEnabled = isConnected
        binding.btnModeMic.isEnabled = isConnected
        binding.btnModeStepper.isEnabled = isConnected
        binding.btnScan.isEnabled = !isConnected

        if (!isConnected) {
            binding.tvStatus.text = "Disconnected"
            binding.panelMic.visibility = View.GONE
            binding.panelStepper.visibility = View.GONE
        }
    }

    private fun showMicPanel() {
        binding.panelMic.visibility = View.VISIBLE
        binding.panelStepper.visibility = View.GONE
        appendLog("--- Switched to MIC mode ---")
    }

    private fun showStepperPanel() {
        binding.panelMic.visibility = View.GONE
        binding.panelStepper.visibility = View.VISIBLE
        binding.tvStepperStatus.text = "Ready"
    }

    private fun appendLog(line: String) {
        uiHandler.post {
            binding.tvLog.append(line + "\n")
            binding.scrollLog.post {
                binding.scrollLog.fullScroll(View.FOCUS_DOWN)
            }
        }
    }

    // -------------------------------------------------------------------------
    // Bluetooth discovery
    // -------------------------------------------------------------------------
    @SuppressLint("MissingPermission")
    private fun startScanAndConnect() {
        if (!hasScanPermission() || !hasConnectPermission()) {
            requestNeededPermissions()
            Toast.makeText(this, "Please grant Bluetooth permissions", Toast.LENGTH_SHORT).show()
            return
        }

        val adapter = bluetoothAdapter ?: return
        if (!adapter.isEnabled) {
            Toast.makeText(this, "Please enable Bluetooth", Toast.LENGTH_LONG).show()
            return
        }

        // First try already-paired devices
        val paired = adapter.bondedDevices
        val target = paired.firstOrNull { it.name == targetName }
        if (target != null) {
            connectToDevice(target)
            return
        }

        // Otherwise start discovery
        foundDevices.clear()
        deviceAdapter.clear()
        binding.listDevices.visibility = View.VISIBLE
        binding.tvStatus.text = "Scanning..."

        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        }
        registerReceiver(discoveryReceiver, filter)

        if (adapter.isDiscovering) adapter.cancelDiscovery()
        adapter.startDiscovery()
    }

    private val discoveryReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val device: BluetoothDevice? =
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(
                                BluetoothDevice.EXTRA_DEVICE,
                                BluetoothDevice::class.java
                            )
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                        }
                    device?.let {
                        if (it.name != null && !foundDevices.any { d -> d.address == it.address }) {
                            foundDevices.add(it)
                            deviceAdapter.add("${it.name}  (${it.address})")
                            deviceAdapter.notifyDataSetChanged()

                            // Auto-connect if we see our target
                            if (it.name == targetName) {
                                stopDiscovery()
                                binding.listDevices.visibility = View.GONE
                                connectToDevice(it)
                            }
                        }
                    }
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    binding.tvStatus.text = if (isConnected) "Connected" else "Scan finished"
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopDiscovery() {
        try {
            bluetoothAdapter?.cancelDiscovery()
        } catch (_: Exception) { }
        try {
            unregisterReceiver(discoveryReceiver)
        } catch (_: Exception) { }
    }

    // -------------------------------------------------------------------------
    // Connection
    // -------------------------------------------------------------------------
    @SuppressLint("MissingPermission")
    private fun connectToDevice(device: BluetoothDevice) {
        if (!hasConnectPermission()) return

        binding.tvStatus.text = "Connecting to ${device.name}..."
        Thread {
            try {
                // Cancel discovery before connecting (recommended)
                bluetoothAdapter?.cancelDiscovery()

                val tmpSocket = device.createRfcommSocketToServiceRecord(sppUuid)
                tmpSocket.connect()          // blocking

                socket = tmpSocket
                outputStream = tmpSocket.outputStream
                inputStream = tmpSocket.inputStream
                isConnected = true

                uiHandler.post {
                    binding.tvStatus.text = "Connected to ${device.name}"
                    updateUiState()
                    Toast.makeText(this, "Connected!", Toast.LENGTH_SHORT).show()
                }

                // Start reader thread
                startReader()

            } catch (e: IOException) {
                e.printStackTrace()
                uiHandler.post {
                    binding.tvStatus.text = "Connection failed"
                    Toast.makeText(this, "Connection failed: ${e.message}", Toast.LENGTH_LONG).show()
                    disconnect()
                }
            }
        }.start()
    }

    private fun startReader() {
        connectedThread = Thread {
            val buffer = ByteArray(1024)
            var bytes: Int
            val lineBuf = StringBuilder()

            while (isConnected) {
                try {
                    bytes = inputStream?.read(buffer) ?: -1
                    if (bytes <= 0) break

                    val chunk = String(buffer, 0, bytes)
                    for (c in chunk) {
                        if (c == '\n' || c == '\r') {
                            if (lineBuf.isNotEmpty()) {
                                val line = lineBuf.toString()
                                lineBuf.clear()
                                uiHandler.post { handleIncomingLine(line) }
                            }
                        } else {
                            lineBuf.append(c)
                        }
                    }
                } catch (e: IOException) {
                    break
                }
            }
            // Connection lost
            uiHandler.post {
                if (isConnected) {
                    Toast.makeText(this, "Connection lost", Toast.LENGTH_SHORT).show()
                    disconnect()
                }
            }
        }.also { it.start() }
    }

    private fun handleIncomingLine(line: String) {
        // Always show in the log when in MIC panel (or always keep a history)
        appendLog(line)

        // Also update stepper status line if relevant
        if (binding.panelStepper.visibility == View.VISIBLE) {
            binding.tvStepperStatus.text = line
        }
    }

    private fun disconnect() {
        isConnected = false
        try { connectedThread?.interrupt() } catch (_: Exception) {}
        connectedThread = null
        try { inputStream?.close() } catch (_: Exception) {}
        try { outputStream?.close() } catch (_: Exception) {}
        try { socket?.close() } catch (_: Exception) {}
        inputStream = null
        outputStream = null
        socket = null
        updateUiState()
        binding.tvStatus.text = "Disconnected"
    }

    // -------------------------------------------------------------------------
    // Sending
    // -------------------------------------------------------------------------
    private fun sendCommand(cmd: String) {
        if (!isConnected || outputStream == null) {
            Toast.makeText(this, "Not connected", Toast.LENGTH_SHORT).show()
            return
        }
        Thread {
            try {
                outputStream?.write("$cmd\n".toByteArray())
                outputStream?.flush()
            } catch (e: IOException) {
                uiHandler.post {
                    Toast.makeText(this, "Send failed", Toast.LENGTH_SHORT).show()
                    disconnect()
                }
            }
        }.start()
    }

    private fun sendMove(direction: String) {
        val stepsStr = binding.etSteps.text.toString().trim()
        val steps = stepsStr.toLongOrNull()
        if (steps == null || steps <= 0) {
            Toast.makeText(this, "Enter a valid number of steps", Toast.LENGTH_SHORT).show()
            return
        }
        sendCommand("$direction$steps")
        binding.tvStepperStatus.text = "Sending $direction$steps ..."
    }
}
