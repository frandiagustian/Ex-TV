package com.extv.player.data

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks a remote JSON manifest for newer Ex-TV APK releases, downloads the APK,
 * and launches the Android package installer via FileProvider.
 */
object AppUpdater {

    // You can also set a default GitHub Raw URL here before building for distribution.
    const val DEFAULT_UPDATE_URL = "https://raw.githubusercontent.com/frandiagustian/Ex-TV/main/version.json"

    data class UpdateInfo(
        val versionCode: Long,
        val versionName: String,
        val apkUrl: String,
        val changelog: String
    )

    fun getCurrentVersionCode(activity: Activity): Long {
        val pkgInfo = activity.packageManager.getPackageInfo(activity.packageName, 0)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.versionCode.toLong()
        }
    }

    fun getCurrentVersionName(activity: Activity): String {
        return activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: "1.0.0"
    }

    fun checkForUpdate(activity: Activity, manifestUrl: String, silentIfUpToDate: Boolean) {
        val targetUrl = manifestUrl.trim().ifEmpty { DEFAULT_UPDATE_URL }
        if (targetUrl.isEmpty()) {
            if (!silentIfUpToDate) {
                Toast.makeText(activity, "URL update belum diatur", Toast.LENGTH_SHORT).show()
            }
            return
        }

        if (!silentIfUpToDate) {
            Toast.makeText(activity, "Memeriksa pembaruan Ex-TV...", Toast.LENGTH_SHORT).show()
        }

        Thread {
            try {
                val info = fetchManifest(targetUrl)
                val currentCode = getCurrentVersionCode(activity)
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    if (info.versionCode > currentCode && info.apkUrl.isNotEmpty()) {
                        showUpdateDialog(activity, info)
                    } else if (!silentIfUpToDate) {
                        Toast.makeText(
                            activity,
                            "Ex-TV sudah versi terbaru (v${getCurrentVersionName(activity)})",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            } catch (e: Exception) {
                if (!silentIfUpToDate) {
                    activity.runOnUiThread {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            Toast.makeText(
                                activity,
                                "Gagal cek update: ${e.message ?: "Error"}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }
        }.start()
    }

    private fun fetchManifest(urlStr: String): UpdateInfo {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 15000
            setRequestProperty("User-Agent", "Ex-TV/1.0")
            instanceFollowRedirects = true
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            val text = conn.inputStream.use {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText()
            }
            val obj = JSONObject(text)
            return UpdateInfo(
                versionCode = obj.optLong("versionCode", 0L),
                versionName = obj.optString("versionName", "Baru"),
                apkUrl = obj.optString("apkUrl", "").trim(),
                changelog = obj.optString("changelog", "Pembaruan aplikasi Ex-TV tersedia.")
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun showUpdateDialog(activity: Activity, info: UpdateInfo) {
        AlertDialog.Builder(activity)
            .setTitle("Update Ex-TV v${info.versionName}")
            .setMessage(info.changelog)
            .setPositiveButton("Update Sekarang") { _, _ ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    !activity.packageManager.canRequestPackageInstalls()
                ) {
                    promptUnknownSourcesPermission(activity)
                } else {
                    downloadAndInstall(activity, info.apkUrl)
                }
            }
            .setNegativeButton("Nanti", null)
            .show()
    }

    private fun promptUnknownSourcesPermission(activity: Activity) {
        AlertDialog.Builder(activity)
            .setTitle("Izin Instalasi Diperlukan")
            .setMessage("Izinkan Ex-TV memasang aplikasi pembaruan di Pengaturan STB, lalu klik Update lagi.")
            .setPositiveButton("Buka Pengaturan") { _, _ ->
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}")
                )
                activity.startActivity(intent)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun downloadAndInstall(activity: Activity, apkUrl: String) {
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val container = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        val tvStatus = android.widget.TextView(activity).apply {
            text = "Menyiapkan unduhan..."
            textSize = 15f
            setTextColor(android.graphics.Color.WHITE)
        }
        val progressBar = android.widget.ProgressBar(
            activity,
            null,
            android.R.attr.progressBarStyleHorizontal
        ).apply {
            isIndeterminate = true
            max = 100
            val lp = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = (12 * activity.resources.displayMetrics.density).toInt()
            layoutParams = lp
        }
        container.addView(tvStatus)
        container.addView(progressBar)

        val progressDialog = AlertDialog.Builder(activity)
            .setTitle("Mengunduh Pembaruan")
            .setView(container)
            .setCancelable(false)
            .create()
        progressDialog.show()

        Thread {
            var conn: HttpURLConnection? = null
            try {
                val updatesDir = File(activity.cacheDir, "updates").apply { mkdirs() }
                val apkFile = File(updatesDir, "extv-update.apk")

                conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 60000
                    setRequestProperty("User-Agent", "Ex-TV/1.0.8")
                    instanceFollowRedirects = true
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("HTTP $code")
                }

                val totalBytes = conn.contentLengthLong
                conn.inputStream.use { input ->
                    FileOutputStream(apkFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var downloaded = 0L
                        var lastUiUpdate = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastUiUpdate >= 150L || (totalBytes > 0 && downloaded >= totalBytes)) {
                                lastUiUpdate = now
                                val dlMb = String.format("%.1f", downloaded / (1024.0 * 1024.0))
                                val msg = if (totalBytes > 0) {
                                    val pct = ((downloaded * 100) / totalBytes).toInt().coerceIn(0, 100)
                                    val totMb = String.format("%.1f", totalBytes / (1024.0 * 1024.0))
                                    "Mengunduh: $pct% ($dlMb MB / $totMb MB)" to pct
                                } else {
                                    "Mengunduh: $dlMb MB..." to -1
                                }
                                activity.runOnUiThread {
                                    if (!activity.isFinishing && !activity.isDestroyed && progressDialog.isShowing) {
                                        tvStatus.text = msg.first
                                        if (msg.second >= 0) {
                                            progressBar.isIndeterminate = false
                                            progressBar.progress = msg.second
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                activity.runOnUiThread {
                    if (progressDialog.isShowing) progressDialog.dismiss()
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    val contentUri = FileProvider.getUriForFile(
                        activity,
                        "${activity.packageName}.fileprovider",
                        apkFile
                    )
                    val installIntent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(contentUri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    activity.startActivity(installIntent)
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    if (progressDialog.isShowing) progressDialog.dismiss()
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        Toast.makeText(
                            activity,
                            "Gagal mengunduh APK: ${e.message ?: "Error"}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            } finally {
                conn?.disconnect()
            }
        }.start()
    }
}
