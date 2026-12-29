package com.extv.player

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.extv.player.data.AppUpdater
import com.extv.player.data.ChannelRepository
import com.extv.player.data.M3uParser
import com.extv.player.model.Channel
import com.extv.player.security.AppShield
import com.extv.player.security.CryptoVault
import com.extv.player.ui.CategoryAdapter
import com.extv.player.ui.ChannelAdapter

class MainActivity : AppCompatActivity() {

    private lateinit var repo: ChannelRepository
    private lateinit var categoryAdapter: CategoryAdapter
    private lateinit var channelAdapter: ChannelAdapter

    private lateinit var rvCategories: RecyclerView
    private lateinit var rvChannels: RecyclerView
    private lateinit var emptyState: View
    private lateinit var tvEmptyTitle: TextView
    private lateinit var tvEmptySubtitle: TextView
    private lateinit var tvChannelCount: TextView
    private lateinit var btnDonate: Button
    private lateinit var btnCheckUpdate: Button

    private var selectedCategory: String = "Semua"
    private var pendingReplaceOnFileImport: Boolean = false
    private var isOpeningPlayer: Boolean = false
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val heartbeatRunnable = object : Runnable {
        override fun run() {
            if (!isFinishing && !isDestroyed) {
                repo.sendHeartbeat("Beranda")
                mainHandler.postDelayed(this, 25_000L)
            }
        }
    }

    private val openM3uFileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            importM3uFromUri(uri, pendingReplaceOnFileImport)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!AppShield.verifyOrExit(this)) return
        setContentView(R.layout.activity_main)

        repo = ChannelRepository(this)
        bindViews()
        setupRecyclerViews()
        setupButtons()
        loadBundledChannelsIfUpdated()
        ChannelAdapter.preloadDiskLogos(this, repo.getAll())
        refreshUi()

        val savedUpdateUrl = repo.getUpdateUrl()
        if (savedUpdateUrl.isNotEmpty() || AppUpdater.DEFAULT_UPDATE_URL.isNotEmpty()) {
            AppUpdater.checkForUpdate(this, savedUpdateUrl, silentIfUpToDate = true)
        }
        syncNasPlaylist()
        repo.sendHeartbeat("Beranda")
    }

    override fun onResume() {
        super.onResume()
        isOpeningPlayer = false
        refreshUi()
        restoreLastChannelFocus()
        mainHandler.removeCallbacks(heartbeatRunnable)
        repo.sendHeartbeat("Beranda")
        mainHandler.postDelayed(heartbeatRunnable, 25_000L)
    }

    override fun onStop() {
        super.onStop()
        mainHandler.removeCallbacks(heartbeatRunnable)
        if (!isOpeningPlayer && !isChangingConfigurations) {
            repo.sendOffline()
        }
    }

    private fun restoreLastChannelFocus(targetId: String? = repo.getLastChannelId()) {
        val count = channelAdapter.itemCount
        if (count <= 0) return
        val rawPos = channelAdapter.indexOfChannel(targetId)
        val pos = if (rawPos >= 0) rawPos else 0
        rvChannels.post {
            rvChannels.scrollToPosition(pos)
            rvChannels.post {
                rvChannels.findViewHolderForAdapterPosition(pos)?.itemView?.requestFocus()
            }
        }
    }

    private fun bindViews() {
        rvCategories = findViewById(R.id.rvCategories)
        rvChannels = findViewById(R.id.rvChannels)
        emptyState = findViewById(R.id.emptyState)
        tvEmptyTitle = findViewById(R.id.tvEmptyTitle)
        tvEmptySubtitle = findViewById(R.id.tvEmptySubtitle)
        tvChannelCount = findViewById(R.id.tvChannelCount)
        btnDonate = findViewById(R.id.btnDonate)
        btnCheckUpdate = findViewById(R.id.btnCheckUpdate)
        findViewById<TextView>(R.id.tvAppVersion).text = "v${AppUpdater.getCurrentVersionName(this)}"
    }

    private fun setupRecyclerViews() {
        categoryAdapter = CategoryAdapter { category ->
            selectedCategory = category
            refreshChannelsOnly()
        }
        rvCategories.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.VERTICAL, false)
        rvCategories.itemAnimator = null
        rvCategories.adapter = categoryAdapter

        channelAdapter = ChannelAdapter(
            onPlay = { channel -> openPlayer(channel) },
            onEdit = { channel -> showChannelDialog(channel) }
        )
        rvChannels.layoutManager = GridLayoutManager(this, 5)
        rvChannels.itemAnimator = null
        rvChannels.adapter = channelAdapter
    }

    private fun setupButtons() {
        btnDonate.setOnClickListener { showDonasiDialog() }
        btnCheckUpdate.setOnClickListener {
            AppUpdater.checkForUpdate(this, AppUpdater.DEFAULT_UPDATE_URL, silentIfUpToDate = false)
        }
    }

    private fun showDonasiDialog() {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_donasi, null)
        val ivQris = view.findViewById<android.widget.ImageView>(R.id.ivQrisDonasi)
        val btnClose = view.findViewById<Button>(R.id.btnCloseDonasi)
        val dialog = AlertDialog.Builder(this)
            .setView(view)
            .create()
        btnClose.setOnClickListener { dialog.dismiss() }
        dialog.show()
        btnClose.requestFocus()

        Thread {
            var conn: java.net.HttpURLConnection? = null
            try {
                val qrisUrl = "https://extv.kantai.web.id/qris.jpg?t=${System.currentTimeMillis()}"
                conn = (java.net.URL(qrisUrl).openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 6000
                    readTimeout = 8000
                    useCaches = false
                    setRequestProperty("Cache-Control", "no-cache")
                    instanceFollowRedirects = true
                }
                if (conn.responseCode in 200..299) {
                    val bmp = conn.inputStream.use { android.graphics.BitmapFactory.decodeStream(it) }
                    if (bmp != null) {
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed && dialog.isShowing) {
                                ivQris.setImageBitmap(bmp)
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Tetap tampilkan gambar bawaan jika sedang offline
            } finally {
                conn?.disconnect()
            }
        }.start()
    }

    private fun showUpdateConfigDialog() {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_update_config, null)
        val tvCurrent = view.findViewById<TextView>(R.id.tvCurrentVersion)
        val etUrl = view.findViewById<EditText>(R.id.etUpdateUrl)
        val btnCancel = view.findViewById<Button>(R.id.btnCancelUpdate)
        val btnCheck = view.findViewById<Button>(R.id.btnCheckNow)

        tvCurrent.text = "Versi terpasang: v${AppUpdater.getCurrentVersionName(this)}"
        val currentUrl = repo.getUpdateUrl().ifEmpty { AppUpdater.DEFAULT_UPDATE_URL }
        if (currentUrl.isNotEmpty()) {
            etUrl.setText(currentUrl)
        }

        val dialog = AlertDialog.Builder(this)
            .setView(view)
            .create()

        btnCancel.setOnClickListener { dialog.dismiss() }
        btnCheck.setOnClickListener {
            val url = etUrl.text.toString().trim()
            repo.setUpdateUrl(url)
            dialog.dismiss()
            AppUpdater.checkForUpdate(this, url, silentIfUpToDate = false)
        }
        dialog.show()
    }

    private fun refreshUi() {
        val all = repo.getAll()
        tvChannelCount.text = "${all.size} Saluran"

        val categories = mutableListOf(
            "★ Favorit",
            "Semua",
            "TV Nasional",
            "TV Daerah",
            "Berita Dunia",
            "Sports",
            "Otomotif & Balap",
            "Pacu Kuda & Berkuda",
            "Movies",
            "Klasik & Retro",
            "Kids",
            "Anime & Animasi",
            "Entertainment",
            "Komedi",
            "Dunia Hewan & Alam",
            "Dunia Laut & Outdoor",
            "Sains & Sejarah",
            "Edukasi",
            "Travel & Wisata",
            "Kuliner & Lifestyle",
            "Musik",
            "Religi",
            "Korea & Jepang",
            "Malaysia",
            "Singapura",
            "Timur Tengah",
            "Luar Negeri",
            "Radio"
        )
        all.map { it.category }.distinct().sorted().forEach { cat ->
            if (categories.none { it.equals(cat, ignoreCase = true) }) {
                categories.add(cat)
            }
        }
        if (!categories.contains(selectedCategory)) {
            selectedCategory = "Semua"
        }
        categoryAdapter.submitList(categories, selectedCategory)
        refreshChannelsOnly()

        if (all.isEmpty()) {
            btnCheckUpdate.requestFocus()
        }
    }

    private fun refreshChannelsOnly() {
        val all = repo.getAll()
        val filtered = when (selectedCategory) {
            "Semua" -> all
            "★ Favorit" -> all.filter { it.isFavorite }
            else -> all.filter { it.category.equals(selectedCategory, ignoreCase = true) }
        }
        channelAdapter.submitList(filtered)

        val isEmpty = filtered.isEmpty()
        if (isEmpty) {
            if (selectedCategory == "★ Favorit") {
                tvEmptyTitle.text = "Belum Ada Saluran Favorit"
                tvEmptySubtitle.text = "Pilih Saluran Lalu Tahan Tombol OK dan Pilih Jadikan Favorit, untuk menambah Saluran Favorit Anda."
            } else {
                tvEmptyTitle.setText(R.string.empty_title)
                tvEmptySubtitle.setText(R.string.empty_subtitle)
            }
        }
        emptyState.visibility = if (isEmpty) View.VISIBLE else View.GONE
        rvChannels.visibility = if (isEmpty) View.GONE else View.VISIBLE
    }

    private fun loadBundledChannelsIfUpdated() {
        val currentVersionCode = AppUpdater.getCurrentVersionCode(this)
        if (repo.getLastChannelVersionCode() < currentVersionCode || repo.getAll().isEmpty()) {
            try {
                val bundled = try {
                    assets.open("channels.enc").use { stream ->
                        val decrypted = CryptoVault.decryptBundledAsset(this, stream.readBytes())
                        M3uParser.parseText(decrypted)
                    }
                } catch (_: Exception) {
                    assets.open("channels.m3u").use { stream ->
                        M3uParser.parseStream(stream)
                    }
                }
                if (bundled.isNotEmpty()) {
                        val favUrls = repo.getAll()
                            .filter { it.isFavorite }
                            .map { it.streamUrl.trim() }
                            .toHashSet()
                        val merged = bundled.map { ch ->
                            if (favUrls.contains(ch.streamUrl.trim())) ch.copy(isFavorite = true) else ch
                        }
                        repo.importChannels(merged, replaceAll = true)
                        repo.setLastChannelVersionCode(currentVersionCode)
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun syncNasPlaylist() {
        val nasUrl = "https://extv.kantai.web.id/playlist.php?t=${System.currentTimeMillis()}"
        Thread {
            try {
                val remoteChannels = M3uParser.parseFromUrl(nasUrl)
                if (remoteChannels.isNotEmpty()) {
                    val favUrls = repo.getAll()
                        .filter { it.isFavorite }
                        .map { it.streamUrl.trim() }
                        .toHashSet()
                    val merged = remoteChannels.map { ch ->
                        if (favUrls.contains(ch.streamUrl.trim())) ch.copy(isFavorite = true) else ch
                    }
                    repo.importChannels(merged, replaceAll = true)
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            val hadCategoryFocus = rvCategories.hasFocus()
                            refreshUi()
                            if (hadCategoryFocus) {
                                rvCategories.requestFocus()
                            } else {
                                restoreLastChannelFocus()
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Jika NAS offline sementara, tetap gunakan daftar saluran lokal yang tersimpan
            }
        }.start()
    }

    private fun openPlayer(channel: Channel) {
        isOpeningPlayer = true
        repo.setLastChannelId(channel.id)
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_CHANNEL_ID, channel.id)
            putExtra(PlayerActivity.EXTRA_CATEGORY, selectedCategory)
        }
        startActivity(intent)
    }

    private fun showChannelDialog(existing: Channel?) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_add_channel, null)
        val tvTitle = view.findViewById<TextView>(R.id.tvDialogTitle)
        val etName = view.findViewById<EditText>(R.id.etChannelName)
        val spCategory = view.findViewById<Spinner>(R.id.spCategory)
        val btnFav = view.findViewById<Button>(R.id.btnFavoriteToggle)
        val btnCancel = view.findViewById<Button>(R.id.btnCancel)
        val btnSave = view.findViewById<Button>(R.id.btnSave)

        val categoryOptions = listOf(
            "TV Nasional",
            "TV Daerah",
            "Sports",
            "Movies",
            "Kids",
            "Entertainment",
            "Religi",
            "Korea & Jepang",
            "Malaysia",
            "Singapura",
            "Timur Tengah",
            "Luar Negeri",
            "Radio"
        )
        val spinnerAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            categoryOptions
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spCategory.adapter = spinnerAdapter

        if (existing != null) {
            tvTitle.text = "Edit Saluran #${existing.number}"
            etName.setText(existing.name)
            val idx = categoryOptions.indexOfFirst { it.equals(existing.category, ignoreCase = true) }
            if (idx >= 0) spCategory.setSelection(idx)
            btnFav.visibility = View.VISIBLE
            btnFav.text = if (existing.isFavorite) "★ Hapus Favorit" else "☆ Jadikan Favorit"
        }

        val dialog = AlertDialog.Builder(this)
            .setView(view)
            .create()

        btnFav.setOnClickListener {
            if (existing != null) {
                val updated = repo.toggleFavorite(existing.id)
                val msg = if (updated?.isFavorite == true) "Ditambahkan ke Favorit" else "Dihapus dari Favorit"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                dialog.dismiss()
                refreshUi()
                restoreLastChannelFocus(existing.id)
            }
        }

        btnCancel.setOnClickListener { dialog.dismiss() }

        btnSave.setOnClickListener {
            val name = etName.text.toString().trim()
            val cat = spCategory.selectedItem?.toString() ?: "TV Nasional"

            if (name.isEmpty()) {
                Toast.makeText(this, "Nama saluran wajib diisi", Toast.LENGTH_SHORT).show()
                etName.requestFocus()
                return@setOnClickListener
            }

            if (existing != null) {
                repo.updateChannel(
                    existing.copy(
                        name = name,
                        category = cat
                    )
                )
                Toast.makeText(this, "Saluran diperbarui", Toast.LENGTH_SHORT).show()
            }
            dialog.dismiss()
            refreshUi()
            if (existing != null) restoreLastChannelFocus(existing.id)
        }

        dialog.show()
    }

    private fun showImportM3uDialog() {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_import_m3u, null)
        val etM3uUrl = view.findViewById<EditText>(R.id.etM3uUrl)
        val cbReplace = view.findViewById<CheckBox>(R.id.cbReplaceExisting)
        val btnCancel = view.findViewById<Button>(R.id.btnCancelImport)
        val btnPickFile = view.findViewById<Button>(R.id.btnPickM3uFile)
        val btnImportUrl = view.findViewById<Button>(R.id.btnImportFromUrl)

        val savedUrl = repo.getSavedPlaylistUrl()
        if (savedUrl.isNotEmpty()) {
            etM3uUrl.setText(savedUrl)
        }

        val dialog = AlertDialog.Builder(this)
            .setView(view)
            .create()

        btnCancel.setOnClickListener { dialog.dismiss() }

        btnPickFile.setOnClickListener {
            pendingReplaceOnFileImport = cbReplace.isChecked
            dialog.dismiss()
            openM3uFileLauncher.launch(arrayOf("*/*"))
        }

        btnImportUrl.setOnClickListener {
            val url = etM3uUrl.text.toString().trim()
            if (url.isEmpty()) {
                Toast.makeText(this, "Masukkan URL playlist M3U terlebih dahulu", Toast.LENGTH_SHORT).show()
                etM3uUrl.requestFocus()
                return@setOnClickListener
            }
            val replace = cbReplace.isChecked
            repo.setSavedPlaylistUrl(url)
            dialog.dismiss()
            importM3uFromUrl(url, replace)
        }

        dialog.show()
    }

    private fun importM3uFromUrl(url: String, replaceAll: Boolean) {
        Toast.makeText(this, "Mengunduh playlist...", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val parsed = M3uParser.parseFromUrl(url)
                val added = repo.importChannels(parsed, replaceAll = replaceAll)
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Berhasil import $added saluran (total ditemukan: ${parsed.size})",
                        Toast.LENGTH_LONG
                    ).show()
                    refreshUi()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Gagal import M3U: ${e.message ?: "Error tidak diketahui"}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }.start()
    }

    private fun importM3uFromUri(uri: Uri, replaceAll: Boolean) {
        Thread {
            try {
                val parsed = contentResolver.openInputStream(uri)?.use { stream ->
                    M3uParser.parseStream(stream)
                } ?: emptyList()
                val added = repo.importChannels(parsed, replaceAll = replaceAll)
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Berhasil import $added saluran dari file",
                        Toast.LENGTH_LONG
                    ).show()
                    refreshUi()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Gagal membaca file M3U: ${e.message ?: "Error tidak diketahui"}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }.start()
    }

    private fun confirmClearAll() {
        val all = repo.getAll()
        if (all.isEmpty()) {
            Toast.makeText(this, "Daftar saluran sudah kosong", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Kosongkan Semua Saluran?")
            .setMessage("Semua ${all.size} saluran akan dihapus dari Ex-TV.")
            .setPositiveButton("Ya, Hapus") { _, _ ->
                repo.clearAll()
                refreshUi()
                Toast.makeText(this, "Semua saluran dihapus", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }
}
