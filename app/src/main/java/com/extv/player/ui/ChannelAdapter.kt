package com.extv.player.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.extv.player.R
import com.extv.player.model.Channel
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

class ChannelAdapter(
    private val onPlay: (Channel) -> Unit,
    private val onEdit: (Channel) -> Unit
) : RecyclerView.Adapter<ChannelAdapter.VH>() {

    private var items: List<Channel> = emptyList()

    companion object {
        private val logoCache = LruCache<String, Bitmap>(200)
        private val executor = Executors.newFixedThreadPool(4)
        private val mainHandler = Handler(Looper.getMainLooper())

        fun preloadDiskLogos(context: android.content.Context, channels: List<Channel>) {
            val logoDir = File(context.filesDir, "logos")
            if (!logoDir.exists()) return
            executor.execute {
                for (ch in channels) {
                    val url = ch.logoUrl.trim()
                    if (url.isEmpty() || logoCache.get(url) != null) continue
                    val diskFile = File(logoDir, sha256(url))
                    if (diskFile.exists() && diskFile.length() > 0L) {
                        try {
                            BitmapFactory.decodeFile(diskFile.absolutePath)?.let {
                                logoCache.put(url, it)
                            }
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        }

        private fun sha256(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }

    fun submitList(channels: List<Channel>) {
        if (items == channels) return
        items = channels
        notifyDataSetChanged()
    }

    fun indexOfChannel(id: String?): Int {
        if (id == null) return -1
        return items.indexOfFirst { it.id == id }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_channel, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val ch = items[position]
        holder.tvNumber.text = String.format("%02d", ch.number)
        holder.tvName.text = ch.name
        holder.tvFavorite.visibility = if (ch.isFavorite) View.VISIBLE else View.GONE

        bindLogo(holder, ch)

        holder.itemView.setOnClickListener { onPlay(ch) }
        holder.itemView.setOnLongClickListener {
            onEdit(ch)
            true
        }
        holder.itemView.setOnKeyListener { v, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                val pos = holder.bindingAdapterPosition
                if (pos >= 0 && items.isNotEmpty()) {
                    if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && pos / 5 == (items.size - 1) / 5) {
                        return@setOnKeyListener true
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_UP && pos < 5) {
                        v.rootView.findViewById<View>(R.id.btnDonate)?.requestFocus()
                        return@setOnKeyListener true
                    }
                }
                if (keyCode == KeyEvent.KEYCODE_MENU) {
                    onEdit(ch)
                    return@setOnKeyListener true
                }
            }
            false
        }
        holder.itemView.setOnFocusChangeListener { v, hasFocus ->
            v.animate()
                .scaleX(if (hasFocus) 1.04f else 1.0f)
                .scaleY(if (hasFocus) 1.04f else 1.0f)
                .setDuration(120)
                .start()
        }
    }

    private fun bindLogo(holder: VH, ch: Channel) {
        holder.tvLogoFallback.text = ch.name.trim().ifEmpty { "TV" }

        val url = ch.logoUrl.trim()
        holder.ivLogo.tag = url

        if (url.isEmpty()) {
            holder.ivLogo.visibility = View.GONE
            holder.tvLogoFallback.visibility = View.VISIBLE
            return
        }

        val cached = logoCache.get(url)
        if (cached != null) {
            holder.ivLogo.setImageBitmap(cached)
            holder.ivLogo.visibility = View.VISIBLE
            holder.tvLogoFallback.visibility = View.GONE
            return
        }

        holder.ivLogo.visibility = View.GONE
        holder.tvLogoFallback.visibility = View.VISIBLE

        val logoDir = File(holder.itemView.context.filesDir, "logos")
        executor.execute {
            val bmp = fetchBitmap(url, logoDir)
            if (bmp != null) {
                logoCache.put(url, bmp)
                mainHandler.post {
                    if (holder.ivLogo.tag == url) {
                        holder.ivLogo.setImageBitmap(bmp)
                        holder.ivLogo.visibility = View.VISIBLE
                        holder.tvLogoFallback.visibility = View.GONE
                    }
                }
            }
        }
    }

    private fun fetchBitmap(urlStr: String, logoDir: File): Bitmap? {
        val diskFile = File(logoDir, sha256(urlStr))
        if (diskFile.exists() && diskFile.length() > 0L) {
            try {
                BitmapFactory.decodeFile(diskFile.absolutePath)?.let { return it }
            } catch (_: Exception) {
            }
        }
        for (attempt in 0..1) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000
                    readTimeout = 8000
                    setRequestProperty("User-Agent", "ExTV/1.0.8 (AndroidTV; https://extv.kantai.web.id)")
                    instanceFollowRedirects = true
                }
                val code = conn.responseCode
                if (code == 429 && attempt == 0) {
                    conn.disconnect()
                    Thread.sleep(300)
                    continue
                }
                if (code in 200..299) {
                    val bytes = conn.inputStream.use { it.readBytes() }
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (bmp != null) {
                        try {
                            if (!logoDir.exists()) logoDir.mkdirs()
                            diskFile.writeBytes(bytes)
                        } catch (_: Exception) {
                        }
                    }
                    return bmp
                }
                return null
            } catch (_: Exception) {
                return null
            } finally {
                conn?.disconnect()
            }
        }
        return null
    }

    override fun getItemCount(): Int = items.size

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val tvNumber: TextView = view.findViewById(R.id.tvChannelNumber)
        val tvFavorite: TextView = view.findViewById(R.id.tvFavorite)
        val ivLogo: ImageView = view.findViewById(R.id.ivChannelLogo)
        val tvLogoFallback: TextView = view.findViewById(R.id.tvLogoFallback)
        val tvName: TextView = view.findViewById(R.id.tvChannelName)
    }
}
