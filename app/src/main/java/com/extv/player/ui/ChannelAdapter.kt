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
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class ChannelAdapter(
    private val onPlay: (Channel) -> Unit,
    private val onEdit: (Channel) -> Unit
) : RecyclerView.Adapter<ChannelAdapter.VH>() {

    private var items: List<Channel> = emptyList()

    companion object {
        private val logoCache = LruCache<String, Bitmap>(64)
        private val executor = Executors.newFixedThreadPool(4)
        private val mainHandler = Handler(Looper.getMainLooper())
    }

    fun submitList(channels: List<Channel>) {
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
        holder.itemView.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_MENU) {
                onEdit(ch)
                true
            } else {
                false
            }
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

        executor.execute {
            val bmp = fetchBitmap(url)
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

    private fun fetchBitmap(urlStr: String): Bitmap? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 8000
                setRequestProperty("User-Agent", "Mozilla/5.0")
                instanceFollowRedirects = true
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.use { BitmapFactory.decodeStream(it) }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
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
