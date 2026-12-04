package dev.glyphrotator.app.ui

import android.graphics.drawable.BitmapDrawable
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import dev.glyphrotator.app.R
import dev.glyphrotator.app.data.GifItem
import dev.glyphrotator.app.databinding.ItemGifBinding
import dev.glyphrotator.app.glyph.TextScrollRenderer

class GifAdapter(
    private val onRemove: (GifItem) -> Unit,
    private val onPreview: (GifItem) -> Unit,
    private val onToggle: (GifItem, Boolean) -> Unit
) : ListAdapter<GifItem, GifAdapter.GifViewHolder>(DIFF_CALLBACK) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): GifViewHolder {
        val binding = ItemGifBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return GifViewHolder(binding)
    }

    override fun onBindViewHolder(holder: GifViewHolder, position: Int) {
        holder.bind(getItem(position), position, onRemove, onPreview, onToggle)
    }

    class GifViewHolder(private val binding: ItemGifBinding) : RecyclerView.ViewHolder(binding.root) {

        fun bind(
            item: GifItem,
            position: Int,
            onRemove: (GifItem) -> Unit,
            onPreview: (GifItem) -> Unit,
            onToggle: (GifItem, Boolean) -> Unit
        ) {
            binding.textGifIndex.text = String.format("%02d", position + 1)
            binding.textGifName.text = item.displayName
            try {
                val text = item.text
                if (text != null) {
                    // A scrolling text has no file: show how it starts, with crisp pixels.
                    val bitmap = TextScrollRenderer.preview(text.text, THUMBNAIL_SIZE, text.scale)
                    binding.imageGifPreview.setImageDrawable(
                        BitmapDrawable(binding.root.resources, bitmap).apply { isFilterBitmap = false }
                    )
                } else {
                    binding.imageGifPreview.setImageURI(item.uri)
                }
            } catch (e: Exception) {
                binding.imageGifPreview.setImageResource(R.drawable.ic_broken_image)
            }

            // Detach the listener first, or setting the state would count as a tap.
            binding.switchGifEnabled.setOnCheckedChangeListener(null)
            binding.switchGifEnabled.isChecked = item.enabled
            binding.switchGifEnabled.setOnCheckedChangeListener { _, isChecked -> onToggle(item, isChecked) }
            binding.root.alpha = if (item.enabled) 1f else DISABLED_ALPHA
            binding.buttonRemoveGif.setOnClickListener { onRemove(item) }
            // Tapping a design shows it on the Matrix right away, without waiting for the rotation.
            binding.root.setOnClickListener { onPreview(item) }
        }
    }

    private companion object {
        const val THUMBNAIL_SIZE = 25
        const val DISABLED_ALPHA = 0.45f

        val DIFF_CALLBACK = object : DiffUtil.ItemCallback<GifItem>() {
            override fun areItemsTheSame(oldItem: GifItem, newItem: GifItem) = oldItem.id == newItem.id
            override fun areContentsTheSame(oldItem: GifItem, newItem: GifItem) = oldItem == newItem
        }
    }
}
