package com.mymijia.phone.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.mymijia.phone.R
import com.mymijia.phone.databinding.ItemDeviceBinding
import com.mymijia.phone.model.HomeDevice

class DeviceAdapter(
    private val onPick: (HomeDevice) -> Unit,
) : RecyclerView.Adapter<DeviceAdapter.Holder>() {

    private val data = ArrayList<HomeDevice>()
    private var boundDid: String? = null

    fun submit(items: List<HomeDevice>, boundDid: String?) {
        this.boundDid = boundDid
        data.clear()
        data.addAll(items)
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = data.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(ItemDeviceBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(data[position])

    inner class Holder(
        private val binding: ItemDeviceBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: HomeDevice) {
            val context = binding.root.context
            binding.name.text = item.device.name.ifBlank { item.device.model }
            binding.subtitle.text = buildString {
                if (item.homeName.isNotBlank()) append(item.homeName).append(" · ")
                append(item.device.model)
                if (!item.device.isOnline) {
                    append(" · ").append(context.getString(R.string.device_offline))
                }
            }
            binding.badge.visibility =
                if (item.device.did == boundDid) View.VISIBLE else View.GONE
            binding.card.setOnClickListener { onPick(item) }
        }
    }
}
