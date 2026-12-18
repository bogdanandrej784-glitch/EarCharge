package com.example.btbattery

import android.Manifest
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.RemoteViews

class BatteryWidget : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_BATTERY -> {
                val dev = deviceFrom(intent)
                val level = intent.getIntExtra(EXTRA_LEVEL, -1)
                if (dev != null && level in 0..100) {
                    prefs(context).edit().putInt(dev.address, level).apply()
                }
                refresh(context, goAsync(), null)
            }
            BluetoothDevice.ACTION_ACL_DISCONNECTED ->
                refresh(context, goAsync(), deviceFrom(intent)?.address)
            BluetoothDevice.ACTION_ACL_CONNECTED,
            AppWidgetManager.ACTION_APPWIDGET_UPDATE ->
                refresh(context, goAsync(), null)
        }
    }

    @Suppress("DEPRECATION")
    private fun deviceFrom(i: Intent): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= 33)
            i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)

    private fun refresh(ctx: Context, pr: PendingResult?, exclude: String?) {
        val app = ctx.applicationContext

        if (Build.VERSION.SDK_INT >= 31 &&
            app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            render(app, "Нет доступа", "Откройте приложение")
            pr?.finish(); return
        }

        val adapter = (app.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null || !adapter.isEnabled) {
            render(app, OFF, ""); pr?.finish(); return
        }

        val found = LinkedHashMap<String, BluetoothDevice>()
        var left = 2
        var finished = false

        fun finish() {
            if (finished) return
            finished = true
            val dev = found.values.firstOrNull()
            if (dev == null) {
                render(app, OFF, "")
            } else {
                val lvl = levelOf(app, dev)
                val name = try { dev.name ?: "" } catch (e: SecurityException) { "" }
                render(app, if (lvl >= 0) "$lvl%" else "Подключены", name)
            }
            pr?.finish()
        }

        Handler(Looper.getMainLooper()).postDelayed({ finish() }, 4000)

        for (profile in intArrayOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET)) {
            val ok = adapter.getProfileProxy(app, object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(p: Int, proxy: BluetoothProfile) {
                    try {
                        for (d in proxy.connectedDevices) {
                            if (d.address != exclude) found[d.address] = d
                        }
                    } catch (e: SecurityException) {
                    }
                    adapter.closeProfileProxy(p, proxy)
                    if (--left == 0) finish()
                }

                override fun onServiceDisconnected(p: Int) {}
            }, profile)
            if (!ok && --left == 0) finish()
        }
    }

    private fun levelOf(ctx: Context, d: BluetoothDevice): Int {
        val r = try {
            BluetoothDevice::class.java.getMethod("getBatteryLevel").invoke(d) as Int
        } catch (t: Throwable) {
            -1
        }
        return if (r in 0..100) r else prefs(ctx).getInt(d.address, -1)
    }

    private fun render(ctx: Context, main: String, sub: String) {
        val v = RemoteViews(ctx.packageName, R.layout.widget_battery)
        v.setTextViewText(R.id.level, main)
        v.setTextViewText(R.id.name, sub)
        v.setOnClickPendingIntent(
            R.id.root,
            PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
            )
        )
        AppWidgetManager.getInstance(ctx)
            .updateAppWidget(ComponentName(ctx, BatteryWidget::class.java), v)
    }

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences("bt_levels", Context.MODE_PRIVATE)

    companion object {
        const val OFF = "Отключены"
        const val ACTION_BATTERY = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        const val EXTRA_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"

        fun requestUpdate(ctx: Context) {
            ctx.sendBroadcast(
                Intent(ctx, BatteryWidget::class.java)
                    .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
            )
        }
    }
}
