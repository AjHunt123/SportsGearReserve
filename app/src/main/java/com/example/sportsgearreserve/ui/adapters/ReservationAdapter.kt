package com.example.sportsgearreserve.ui.adapters

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.example.sportsgearreserve.databinding.ItemReservationBinding
import com.example.sportsgearreserve.models.Reservation
import com.example.sportsgearreserve.models.ReservationStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ReservationAdapter(
    private var reservationList: List<Reservation>,
    private val isStaffMode: Boolean,
    private val onIssueClick: ((Reservation) -> Unit)? = null,
    private val onReturnClick: ((Reservation) -> Unit)? = null,
    private val onCancelClick: ((Reservation) -> Unit)? = null,
    private val onDeleteClick: ((Reservation) -> Unit)? = null
) : RecyclerView.Adapter<ReservationAdapter.ReservationViewHolder>() {

    private fun formatDate(timestamp: Long): String {
        return SimpleDateFormat("MMM dd, h:mm a", Locale.getDefault()).format(Date(timestamp))
    }

    class ReservationViewHolder(val binding: ItemReservationBinding) :
        RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ReservationViewHolder {
        val binding = ItemReservationBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ReservationViewHolder(binding)
    }

    override fun getItemCount(): Int = reservationList.size

    override fun onBindViewHolder(holder: ReservationViewHolder, position: Int) {
        val item = reservationList[position]
        with(holder.binding) {
            tvEquipmentName.text = item.equipmentName
            tvStudentInfo.text = "Student: ${item.studentName}"
            tvQuantity.text = "Reserved Qty: ${item.quantity} unit(s)"
            tvReservationId.text = "ID: ${item.reservationId}"

            val startStr = formatDate(item.startAt)
            val endStr = formatDate(item.endAt)
            tvTimeWindow.text = "Window: $startStr – $endStr"

            // Status Badge Formatting & Colors (Court Energy Palette)
            if (item.isOverdue) {
                tvStatusBadge.text = "OVERDUE"
                tvStatusBadge.setBackgroundColor(Color.parseColor("#FFEBEE"))
                tvStatusBadge.setTextColor(Color.parseColor("#C62828"))
                cardReservation.strokeColor = Color.parseColor("#E53935")
            } else {
                cardReservation.strokeColor = Color.parseColor("#E3E7EE")
                when (item.status) {
                    ReservationStatus.RESERVED -> {
                        tvStatusBadge.text = "RESERVED"
                        tvStatusBadge.setBackgroundColor(Color.parseColor("#E0F2FE"))
                        tvStatusBadge.setTextColor(Color.parseColor("#0369A1"))
                    }
                    ReservationStatus.ISSUED -> {
                        tvStatusBadge.text = "ISSUED"
                        tvStatusBadge.setBackgroundColor(Color.parseColor("#FEF3C7"))
                        tvStatusBadge.setTextColor(Color.parseColor("#B45309"))
                    }
                    ReservationStatus.RETURNED -> {
                        tvStatusBadge.text = "RETURNED"
                        tvStatusBadge.setBackgroundColor(Color.parseColor("#DCFCE7"))
                        tvStatusBadge.setTextColor(Color.parseColor("#15803D"))
                    }
                    ReservationStatus.CANCELLED -> {
                        tvStatusBadge.text = "CANCELLED"
                        tvStatusBadge.setBackgroundColor(Color.parseColor("#F1F5F9"))
                        tvStatusBadge.setTextColor(Color.parseColor("#5B6678"))
                    }
                }
            }

            // Cancellation Reason Display
            if (item.status == ReservationStatus.CANCELLED && !item.cancelReason.isNullOrBlank()) {
                tvCancelReason.visibility = View.VISIBLE
                tvCancelReason.text = "Reason: ${item.cancelReason}"
            } else {
                tvCancelReason.visibility = View.GONE
            }

            // Action Buttons Visibility
            btnIssue.visibility = View.GONE
            btnReturn.visibility = View.GONE
            btnCancel.visibility = View.GONE
            btnDelete.visibility = View.GONE
            layoutActions.visibility = View.GONE

            if (isStaffMode) {
                if (item.status == ReservationStatus.RESERVED) {
                    layoutActions.visibility = View.VISIBLE
                    btnIssue.visibility = View.VISIBLE
                    btnCancel.visibility = View.VISIBLE

                    btnIssue.setOnClickListener { onIssueClick?.invoke(item) }
                    btnCancel.setOnClickListener { onCancelClick?.invoke(item) }
                } else if (item.status == ReservationStatus.ISSUED) {
                    layoutActions.visibility = View.VISIBLE
                    btnReturn.visibility = View.VISIBLE
                    btnReturn.setOnClickListener { onReturnClick?.invoke(item) }
                } else if (item.status == ReservationStatus.RETURNED || item.status == ReservationStatus.CANCELLED) {
                    layoutActions.visibility = View.VISIBLE
                    btnDelete.visibility = View.VISIBLE
                    btnDelete.setOnClickListener { onDeleteClick?.invoke(item) }
                }
            } else {
                // Student mode: Allow student to cancel RESERVED before start time
                val now = System.currentTimeMillis()
                if (item.status == ReservationStatus.RESERVED && item.startAt > now) {
                    layoutActions.visibility = View.VISIBLE
                    btnCancel.visibility = View.VISIBLE
                    btnCancel.setOnClickListener { onCancelClick?.invoke(item) }
                }
            }
        }
    }

    fun updateList(newList: List<Reservation>) {
        reservationList = newList
        notifyDataSetChanged()
    }
}
