package com.example.sportsgearreserve.ui.staff

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.example.sportsgearreserve.R
import com.example.sportsgearreserve.data.FirebaseManager
import com.example.sportsgearreserve.data.SessionManager
import com.example.sportsgearreserve.data.SportsRepository
import com.example.sportsgearreserve.models.UserRole
import com.example.sportsgearreserve.databinding.ActivityStaffMainBinding
import com.example.sportsgearreserve.ui.auth.LoginActivity

class StaffMainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityStaffMainBinding
    private lateinit var sessionManager: SessionManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityStaffMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        sessionManager = SessionManager(this)
        val user = sessionManager.getUser()

        // Only continue if Firebase still has this user signed in with the right role
        if (user == null || user.role != UserRole.STAFF || FirebaseManager.currentUid() != user.authUid) {
            logout()
            return
        }
        SportsRepository.startSession(user)

        binding.toolbar.subtitle = "Staff: ${user.fullName}"
        binding.toolbar.setOnMenuItemClickListener { menuItem ->
            if (menuItem.itemId == R.id.action_logout) {
                logout()
                true
            } else {
                false
            }
        }

        binding.bottomNavigation.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_staff_queue -> {
                    loadFragment(StaffDashboardFragment())
                    true
                }
                R.id.nav_manage_equipment -> {
                    loadFragment(ManageEquipmentFragment())
                    true
                }
                else -> false
            }
        }

        if (savedInstanceState == null) {
            loadFragment(StaffDashboardFragment())
        }
    }

    override fun onResume() {
        super.onResume()
        SportsRepository.onSyncError = { message ->
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
    }

    override fun onPause() {
        super.onPause()
        SportsRepository.onSyncError = null
    }

    private fun logout() {
        SportsRepository.endSession()
        FirebaseManager.signOut()
        sessionManager.logout()
        val intent = Intent(this, LoginActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
        finish()
    }

    private fun loadFragment(fragment: Fragment) {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragmentContainer, fragment)
            .commit()
    }
}
