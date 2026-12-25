package dev.semanti.scan.ui

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import dev.semanti.scan.FieldLog
import dev.semanti.scan.TeslaRunner
import dev.semanti.scan.core.tesla.TeslaKey
import dev.semanti.scan.transport.BluetoothSppTransport
import java.util.regex.Pattern

/**
 * 차대번호로 이 차의 블루투스를 찾아요(이름이 차대번호로 정해져 있어서 옆 차와 헷갈리지 않아요).
 *
 * 테슬라의 신호는 안드로이드가 '위치를 알 수 있는 신호(비컨)'로 봐서, 위치를 안 쓰겠다고 한 이 앱의 찾기에는 나오지 않아요.
 * 그래서 안드로이드 12 부터는 시스템의 기기 고르기 창에 맡겨요. 위치 권한 없이 사용자가 고른 차 하나만 받아요.
 */
@SuppressLint("MissingPermission")
internal object TeslaFind {
    private const val FAR = "차를 찾지 못했어요. 차 옆에서 문을 열거나 화면을 켜고 다시 눌러 주세요. 그래도 없으면 차대번호가 맞는지 봐 주세요"
    private val main = Handler(Looper.getMainLooper())

    fun allowed(a: MainActivity) = ContextCompat.checkSelfPermission(a, if (Build.VERSION.SDK_INT >= 31) Manifest.permission.BLUETOOTH_CONNECT else Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun start(a: MainActivity, vin: String) {
        val adapter = a.getSystemService(BluetoothManager::class.java)?.adapter
        TeslaRunner.finding()
        if (adapter?.isEnabled != true) return TeslaRunner.notFound(if (adapter == null) "이 기기에는 블루투스가 없어요" else BluetoothSppTransport.OFF)
        val name = TeslaKey.beacon(vin)
        if (Build.VERSION.SDK_INT >= 31 && a.packageManager.hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP)) pick(a, vin, name) else scan(a, vin, name)
    }

    private fun pick(a: MainActivity, vin: String, name: String) {
        val m = a.getSystemService(CompanionDeviceManager::class.java)
        val ask = AssociationRequest.Builder().setSingleDevice(true).addDeviceFilter(BluetoothLeDeviceFilter.Builder().setNamePattern(Pattern.compile(Pattern.quote(name))).build()).build()
        fun got(d: BluetoothDevice?) { if (d == null) TeslaRunner.notFound(FAR) else { FieldLog.event("테슬라", "블루투스에서 차를 찾음"); TeslaRunner.found(vin, d) } }
        runCatching { m.associate(ask, object : CompanionDeviceManager.Callback() {
            // 안드로이드 13 부터는 onAssociationPending 이 이리로 와요. 창에서 고른 결과는 13 부터 onAssociationCreated 로, 12 에서는 창의 답으로 받아요
            @Deprecated("안드로이드 12 까지의 이름") override fun onDeviceFound(s: IntentSender) = a.openPicker(s) { ok, data -> if (Build.VERSION.SDK_INT < 33) got(if (ok) chosen(data) else null) else if (!ok) TeslaRunner.notFound(FAR) }
            @androidx.annotation.RequiresApi(33) override fun onAssociationCreated(i: AssociationInfo) { val at = a.getSystemService(BluetoothManager::class.java)!!.adapter
                got((if (Build.VERSION.SDK_INT >= 34) i.associatedDevice?.bleDevice?.device else null) ?: i.deviceMacAddress?.let { at.getRemoteDevice(it.toString().uppercase()) }) }
            override fun onFailure(why: CharSequence?) { FieldLog.event("테슬라", "차 찾기 실패: $why"); TeslaRunner.notFound(FAR) }
        }, main) }.onFailure { FieldLog.event("오류", "차 찾기를 시작하지 못함: ${it.message}"); TeslaRunner.notFound("차 찾기를 시작하지 못했어요. 블루투스를 껐다 켜고 다시 해 주세요") }
    }
    @Suppress("DEPRECATION") private fun chosen(i: Intent?): BluetoothDevice? = when (val x = i?.getParcelableExtra<android.os.Parcelable>(CompanionDeviceManager.EXTRA_DEVICE)) { is ScanResult -> x.device; is BluetoothDevice -> x; else -> null }

    /** 안드로이드 11 까지: 위치 권한과 위치 켜기가 있어야 블루투스 기기가 보여요 */
    private fun scan(a: MainActivity, vin: String, name: String) {
        if (Build.VERSION.SDK_INT < 31) {
            if (!allowed(a)) { a.askPermissions(); return TeslaRunner.notFound("위치 권한을 허용하고 다시 눌러 주세요. 안드로이드 11 까지는 이 권한이 있어야 블루투스 기기가 보여요. 위치는 쓰지 않아요") }
            if (Build.VERSION.SDK_INT >= 28 && a.getSystemService(LocationManager::class.java)?.isLocationEnabled == false) return TeslaRunner.notFound("기기의 위치를 켜고 다시 눌러 주세요. 안드로이드 11 까지는 켜져 있어야 블루투스 기기가 보여요")
        }
        val sc = a.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner ?: return TeslaRunner.notFound(BluetoothSppTransport.OFF)
        var done = false
        val cb = object : ScanCallback() {
            override fun onScanResult(t: Int, r: ScanResult) { main.post { if (!done) { done = true; runCatching { sc.stopScan(this) }; FieldLog.event("테슬라", "블루투스에서 차를 찾음"); TeslaRunner.found(vin, r.device) } } }
            override fun onScanFailed(code: Int) { main.post { if (!done) { done = true; TeslaRunner.notFound("찾기를 시작하지 못했어요($code). 블루투스를 껐다 켜고 다시 해 주세요") } } }
        }
        runCatching { sc.startScan(listOf(ScanFilter.Builder().setDeviceName(name).build()), ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb) }.onFailure { done = true; return TeslaRunner.notFound("찾기를 시작하지 못했어요: ${it.message}") }
        main.postDelayed({ if (!done) { done = true; runCatching { sc.stopScan(cb) }; TeslaRunner.notFound(FAR) } }, 20_000)
    }
}
