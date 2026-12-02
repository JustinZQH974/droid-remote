package com.droidremote.app.util

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.Base64
import com.droidremote.app.protocol.RemoteAppInfo
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface

object AppLauncherManager {

    /**
     * 查询被控手机上所有可启动的应用（含名称、包名、压缩图标）
     */
    fun queryLaunchableApps(context: Context): List<RemoteAppInfo> {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos = pm.queryIntentActivities(mainIntent, 0)
        val seenPackages = HashSet<String>()
        val apps = ArrayList<RemoteAppInfo>()

        for (info in resolveInfos) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == context.packageName || !seenPackages.add(pkg)) continue

            val label = runCatching { info.loadLabel(pm).toString().trim() }
                .getOrDefault(pkg)
            val iconBase64 = runCatching {
                drawableToBase64(info.loadIcon(pm), sizePx = 64)
            }.getOrDefault("")

            apps.add(
                RemoteAppInfo(
                    name = label,
                    packageName = pkg,
                    iconBase64 = iconBase64
                )
            )
        }

        return apps.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    /**
     * 在被控端直接打开指定包名的软件
     */
    fun launchApp(context: Context, packageName: String): Pair<Boolean, String> {
        return try {
            val pm = context.packageManager
            val launchIntent = pm.getLaunchIntentForPackage(packageName)
                ?: return false to "未找到该应用的启动入口: $packageName"

            launchIntent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            )
            context.startActivity(launchIntent)

            val appName = runCatching {
                val appInfo = pm.getApplicationInfo(packageName, 0)
                pm.getApplicationLabel(appInfo).toString()
            }.getOrDefault(packageName)

            true to "已在远端打开：$appName"
        } catch (e: Exception) {
            false to "启动失败：${e.localizedMessage ?: "请检查悬浮窗/后台弹出界面权限"}"
        }
    }

    private fun drawableToBase64(drawable: Drawable, sizePx: Int): String {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)

        val out = ByteArrayOutputStream()
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }
        bitmap.compress(format, 75, out)
        bitmap.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    /**
     * 获取本机局域网 / Tailscale / ZeroTier IPv4 地址列表（用于免服务器直连提示）
     */
    fun getLocalIpv4Addresses(): List<String> {
        val result = ArrayList<String>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        addr.hostAddress?.let { ip ->
                            if (!ip.startsWith("169.254.")) {
                                result.add(ip)
                            }
                        }
                    }
                }
            }
        }
        return result.distinct()
    }
}
