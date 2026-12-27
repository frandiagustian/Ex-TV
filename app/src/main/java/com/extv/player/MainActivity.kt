package com.extv.player

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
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
import com.extv.player.ui.CategoryAdapter
import com.extv.player.ui.ChannelAdapter

class MainActivity : AppCompatActivity() {

    private lateinit var repo: ChannelRepository
    private lateinit var categoryAdapter: CategoryAdapter
    private lateinit var channelAdapter: ChannelAdapter

    private lateinit var rvCategories: RecyclerView
    private lateinit var rvChannels: RecyclerView
    private lateinit var emptyState: View
    private lateinit var tvChannelCount: TextView
    private lateinit var btnCheckUpdate: Button

    private var selectedCategory: String = "Semua"
    private var pendingReplaceOnFileImport: Boolean = false

    private val openM3uFileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            importM3uFromUri(uri, pendingReplaceOnFileImport)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        repo = ChannelRepository(this)
        bindViews()
        setupRecyclerViews()
        setupButtons()
        if (repo.getAll().isEmpty()) {
            try {
                assets.open("channels.m3u").use { stream ->
                    val initial = M3uParser.parseStream(stream)
                    if (initial.isNotEmpty()) repo.importChannels(initial, replaceAll = true)
                }
            } catch (_: Exception) {
            }
        }
        refreshUi()

        val savedUpdateUrl = repo.getUpdateUrl()
        if (savedUpdateUrl.isNotEmpty() || AppUpdater.DEFAULT_UPDATE_URL.isNotEmpty()) {
            AppUpdater.checkForUpdate(this, savedUpdateUrl, silentIfUpToDate = true)
        }
        syncRemotePlaylist()
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun bindViews() {
        rvCategories = findViewById(R.id.rvCategories)
        rvChannels = findViewById(R.id.rvChannels)
        emptyState = findViewById(R.id.emptyState)
        tvChannelCount = findViewById(R.id.tvChannelCount)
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
        rvCategories.adapter = categoryAdapter

        channelAdapter = ChannelAdapter(
            onPlay = { channel -> openPlayer(channel) },
            onEdit = { channel -> showChannelDialog(channel) }
        )
        rvChannels.layoutManager = GridLayoutManager(this, 5)
        rvChannels.adapter = channelAdapter
    }

    private fun setupButtons() {
        btnCheckUpdate.setOnClickListener {
            AppUpdater.checkForUpdate(this, AppUpdater.DEFAULT_UPDATE_URL, silentIfUpToDate = false)
        }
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
            "Semua",
            "★ Favorit",
            "TV Nasional",
            "TV Daerah",
            "Sports",
            "Movies",
            "Religi",
            "Luar Negeri"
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
        emptyState.visibility = if (isEmpty) View.VISIBLE else View.GONE
        rvChannels.visibility = if (isEmpty) View.GONE else View.VISIBLE
    }

    private fun syncRemotePlaylist() {
        val playlistUrl = "https://raw.githubusercontent.com/frandiagustian/Ex-TV/main/channels.m3u"
        Thread {
            try {
                val remoteChannels = M3uParser.parseFromUrl(playlistUrl)
                if (remoteChannels.isNotEmpty()) {
                    val favUrls = repo.getAll().filter { it.isFavorite }.map { it.streamUrl.trim() }.toHashSet()
                    val merged = remoteChannels.map { ch ->
                        if (favUrls.contains(ch.streamUrl.trim())) ch.copy(isFavorite = true) else ch
                    }
                    repo.importChannels(merged, replaceAll = true)
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            refreshUi()
                        }
                    }
                }
            } catch (_: Exception) {
                // Keep existing local channels if offline or remote playlist not yet published
            }
        }.start()
    }

    private fun openPlayer(channel: Channel) {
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
        val etUrl = view.findViewById<EditText>(R.id.etStreamUrl)
        val etLogoUrl = view.findViewById<EditText>(R.id.etLogoUrl)
        val etCategory = view.findViewById<EditText>(R.id.etCategory)
        val btnPresetIndonesia = view.findViewById<Button>(R.id.btnPresetIndonesia)
        val btnPresetLuarNegeri = view.findViewById<Button>(R.id.btnPresetLuarNegeri)
        val btnFav = view.findViewById<Button>(R.id.btnFavoriteToggle)

        btnPresetIndonesia.setOnClickListener { etCategory.setText("Indonesia") }
        btnPresetLuarNegeri.setOnClickListener { etCategory.setText("Luar Negeri") }
        val btnDelete = view.findViewById<Button>(R.id.btnDeleteChannel)
        val btnCancel = view.findViewById<Button>(R.id.btnCancel)
        val btnSave = view.findViewById<Button>(R.id.btnSave)

        if (existing != null) {
            tvTitle.text = "Edit Saluran #${existing.number}"
            etName.setText(existing.name)
            etUrl.setText(existing.streamUrl)
            etLogoUrl.setText(existing.logoUrl)
            etCategory.setText(existing.category)
            btnFav.visibility = View.VISIBLE
            btnFav.text = if (existing.isFavorite) "★ Hapus Favorit" else "☆ Jadikan Favorit"
            btnDelete.visibility = View.VISIBLE
        } else {
            tvTitle.text = "Tambah Saluran TV"
            etCategory.setText(
                if (selectedCategory != "Semua" && selectedCategory != "★ Favorit") {
                    selectedCategory
                } else {
                    "Indonesia"
                }
            )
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
            }
        }

        btnDelete.setOnClickListener {
            if (existing != null) {
                repo.deleteChannel(existing.id)
                Toast.makeText(this, "Saluran dihapus", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
                refreshUi()
            }
        }

        btnCancel.setOnClickListener { dialog.dismiss() }

        btnSave.setOnClickListener {
            val name = etName.text.toString().trim()
            val url = etUrl.text.toString().trim()
            val logoUrl = etLogoUrl.text.toString().trim()
            val cat = etCategory.text.toString().trim().ifBlank { "Umum" }

            if (name.isEmpty()) {
                Toast.makeText(this, "Nama saluran wajib diisi", Toast.LENGTH_SHORT).show()
                etName.requestFocus()
                return@setOnClickListener
            }
            if (url.isEmpty()) {
                Toast.makeText(this, "URL stream wajib diisi", Toast.LENGTH_SHORT).show()
                etUrl.requestFocus()
                return@setOnClickListener
            }

            if (existing != null) {
                repo.updateChannel(
                    existing.copy(
                        name = name,
                        streamUrl = url,
                        category = cat,
                        logoUrl = logoUrl
                    )
                )
                Toast.makeText(this, "Saluran diperbarui", Toast.LENGTH_SHORT).show()
            } else {
                repo.addChannel(name = name, streamUrl = url, category = cat, logoUrl = logoUrl)
                Toast.makeText(this, "Saluran ditambahkan", Toast.LENGTH_SHORT).show()
            }
            dialog.dismiss()
            refreshUi()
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
