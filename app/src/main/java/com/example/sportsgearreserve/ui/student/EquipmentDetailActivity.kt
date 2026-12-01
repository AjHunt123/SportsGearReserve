package com.example.sportsgearreserve.ui.student

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.sportsgearreserve.data.SessionManager
import com.example.sportsgearreserve.data.SportsRepository
import com.example.sportsgearreserve.databinding.ActivityEquipmentDetailBinding
import com.example.sportsgearreserve.models.Equipment
import com.example.sportsgearreserve.models.User
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class EquipmentDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivityEquipmentDetailBinding
    private lateinit var sessionManager: SessionManager
    private var currentUser: User? = null
    private var equipment: Equipment? = null

    private val selectedCalendar = Calendar.getInstance()
    private var startHour = 14
    private var startMinute = 0
    private var endHour = 16
    private var endMinute = 0

    private fun formatDate(date: Date): String = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(date)
    private fun parseDate(dateStr: String): Date = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).parse(dateStr)!!

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityEquipmentDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        sessionManager = SessionManager(this)
        currentUser = sessionManager.getUser()

        val equipmentId = intent.getStringExtra("EXTRA_EQUIPMENT_ID") ?: intent.getStringExtra("EQUIPMENT_ID")
        equipment = equipmentId?.let { SportsRepository.getEquipmentById(it) }

        if (equipment == null) {
            Toast.makeText(this, "Equipment not found.", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        setupToolbar()
        populateEquipmentDetails()
        setupDefaultTimes()
        setupPickers()
        setupTextWatchers()
        setupSubmitButton()
        recalculateAndCheckAvailability()
    }

    // Re-check availability live when other students book or cancel
    private val repoChangeListener: () -> Unit = {
        if (!isFinishing) recalculateAndCheckAvailability()
    }

    override fun onResume() {
        super.onResume()
        SportsRepository.addChangeListener(repoChangeListener)
        recalculateAndCheckAvailability()
    }

    override fun onPause() {
        super.onPause()
        SportsRepository.removeChangeListener(repoChangeListener)
    }

    private fun setSubmitting(submitting: Boolean) {
        binding.btnSubmitReservation.isEnabled = !submitting
        binding.btnSubmitReservation.text = if (submitting) "Saving…" else submitButtonText
    }

    private var submitButtonText: CharSequence = "Reserve"

    private fun setupToolbar() {
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }
    }

    private fun populateEquipmentDetails() {
        val eq = equipment ?: return
        binding.tvEqName.text = eq.name
        binding.tvEqCategory.text = "Category: ${eq.category}"
        binding.tvEqDescription.text = eq.description
        binding.tvTotalStock.text = "Total Inventory Quantity: ${eq.totalQuantity} units"
        binding.tvLimits.text = "Limits: Max ${eq.maxPerStudent} units per student | Max duration ${eq.maxDurationHours} hours"
    }

    private fun setupDefaultTimes() {
        // Default: 2 hours from now
        selectedCalendar.timeInMillis = System.currentTimeMillis()
        startHour = selectedCalendar.get(Calendar.HOUR_OF_DAY) + 1
        startMinute = 0
        endHour = (startHour + 2) % 24
        endMinute = 0

        binding.etDate.setText(formatDate(selectedCalendar.time))
        binding.etStartTime.setText(String.format(Locale.getDefault(), "%02d:00", startHour))
        binding.etEndTime.setText(String.format(Locale.getDefault(), "%02d:00", endHour))
    }

    private fun setupPickers() {
        binding.etDate.setOnClickListener {
            val dateSetListener = DatePickerDialog.OnDateSetListener { _, year, month, dayOfMonth ->
                selectedCalendar.set(Calendar.YEAR, year)
                selectedCalendar.set(Calendar.MONTH, month)
                selectedCalendar.set(Calendar.DAY_OF_MONTH, dayOfMonth)
                binding.etDate.setText(formatDate(selectedCalendar.time))
            }
            DatePickerDialog(
                this,
                dateSetListener,
                selectedCalendar.get(Calendar.YEAR),
                selectedCalendar.get(Calendar.MONTH),
                selectedCalendar.get(Calendar.DAY_OF_MONTH)
            ).show()
        }

        binding.etStartTime.setOnClickListener {
            TimePickerDialog(this, { _, hourOfDay, minute ->
                startHour = hourOfDay
                startMinute = minute
                binding.etStartTime.setText(String.format(Locale.getDefault(), "%02d:%02d", hourOfDay, minute))
            }, startHour, startMinute, true).show()
        }

        binding.etEndTime.setOnClickListener {
            TimePickerDialog(this, { _, hourOfDay, minute ->
                endHour = hourOfDay
                endMinute = minute
                binding.etEndTime.setText(String.format(Locale.getDefault(), "%02d:%02d", hourOfDay, minute))
            }, endHour, endMinute, true).show()
        }

        binding.btnCheckAvailability.setOnClickListener {
            val window = recalculateAndCheckAvailability()
            if (window != null) {
                val available = window[2].toInt()
                Toast.makeText(this, "Real-time check: $available unit(s) available for selected time window.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun setupTextWatchers() {
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                recalculateAndCheckAvailability()
            }
            override fun afterTextChanged(s: Editable?) {}
        }

        binding.etDate.addTextChangedListener(watcher)
        binding.etStartTime.addTextChangedListener(watcher)
        binding.etEndTime.addTextChangedListener(watcher)
        binding.etQuantity.addTextChangedListener(watcher)
    }

    private fun recalculateAndCheckAvailability(): LongArray? {
        val dateStr = binding.etDate.text.toString().trim()
        val eq = equipment ?: return null

        if (dateStr.isBlank()) {
            binding.tvAvailabilityResult.text = "Available Units: Select date & time"
            return null
        }

        try {
            val calStart = Calendar.getInstance()
            calStart.time = parseDate(dateStr)
            calStart.set(Calendar.HOUR_OF_DAY, startHour)
            calStart.set(Calendar.MINUTE, startMinute)
            calStart.set(Calendar.SECOND, 0)
            calStart.set(Calendar.MILLISECOND, 0)

            val calEnd = Calendar.getInstance()
            calEnd.time = parseDate(dateStr)
            calEnd.set(Calendar.HOUR_OF_DAY, endHour)
            calEnd.set(Calendar.MINUTE, endMinute)
            calEnd.set(Calendar.SECOND, 0)
            calEnd.set(Calendar.MILLISECOND, 0)

            val startAt = calStart.timeInMillis
            var endAt = calEnd.timeInMillis

            if (endAt <= startAt) {
                endAt += 24 * 3600_000L
            }

            val availableStock = SportsRepository.calculateAvailableQuantity(eq.equipmentId, startAt, endAt)
            binding.tvAvailabilityResult.text = "Available Units for Selected Window: $availableStock of ${eq.totalQuantity}"

            if (availableStock > 0) {
                binding.tvAvailabilityResult.setTextColor(Color.parseColor("#15803D")) // Green
            } else {
                binding.tvAvailabilityResult.setTextColor(Color.parseColor("#C62828")) // Red
            }

            return longArrayOf(startAt, endAt, availableStock.toLong())
        } catch (_: Exception) {
            binding.tvAvailabilityResult.text = "Available Units: Invalid date or time format"
            return null
        }
    }

    private fun setupSubmitButton() {
        submitButtonText = binding.btnSubmitReservation.text
        binding.btnSubmitReservation.setOnClickListener {
            val user = currentUser
            val eq = equipment
            if (user == null || eq == null) return@setOnClickListener

            val timeWindow = recalculateAndCheckAvailability()
            if (timeWindow == null) {
                Toast.makeText(this, "Please select valid reservation date and times.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val startAt = timeWindow[0]
            val endAt = timeWindow[1]

            val qtyStr = binding.etQuantity.text.toString().trim()

            val qty = qtyStr.toIntOrNull()
            if (qty == null) {
                Toast.makeText(this, "Please enter a whole-number quantity.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            // Disable the button while the server re-checks stock and saves (FR-05)
            setSubmitting(true)
            SportsRepository.createReservation(
                userId = user.userId,
                ownerUid = user.authUid,
                studentName = user.fullName,
                equipmentId = eq.equipmentId,
                quantity = qty,
                startAt = startAt,
                endAt = endAt
            ) { result ->
                if (isFinishing || isDestroyed) return@createReservation
                setSubmitting(false)
                result.fold(
                    onSuccess = {
                        Toast.makeText(this, "Reservation created successfully!", Toast.LENGTH_SHORT).show()
                        val intent = Intent(this, StudentMainActivity::class.java)
                        intent.putExtra("NAVIGATE_TO_TAB", "MY_RESERVATIONS")
                        intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                        startActivity(intent)
                        finish()
                    },
                    onFailure = { error ->
                        recalculateAndCheckAvailability()
                        Toast.makeText(this, error.message ?: "Failed to create reservation.", Toast.LENGTH_LONG).show()
                    }
                )
            }
        }
    }
}
