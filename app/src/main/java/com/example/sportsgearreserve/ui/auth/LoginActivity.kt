package com.example.sportsgearreserve.ui.auth

import android.content.Intent
import android.os.Bundle
import android.util.Patterns
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.sportsgearreserve.data.FirebaseManager
import com.example.sportsgearreserve.data.SessionManager
import com.example.sportsgearreserve.data.SportsRepository
import com.example.sportsgearreserve.databinding.ActivityLoginBinding
import com.example.sportsgearreserve.models.User
import com.example.sportsgearreserve.models.UserRole
import com.example.sportsgearreserve.ui.staff.StaffMainActivity
import com.example.sportsgearreserve.ui.student.StudentMainActivity
import com.google.android.material.tabs.TabLayout

/**
 * Sign in, register, and staff portal (FR-01).
 *
 * - Every sign-in goes through Firebase Authentication. There is no local password check.
 * - The role comes from the user's Firestore profile (users/user_<lastname>_<studentid>). Users cannot choose
 *   or grant themselves the STAFF role; staff accounts are set up by a trusted admin
 *   (see README).
 * - After sign-in, users are routed by their assigned role.
 */
class LoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoginBinding
    private lateinit var sessionManager: SessionManager
    private var currentMode = MODE_STUDENT_SIGNIN

    companion object {
        private const val MODE_STUDENT_SIGNIN = 0
        private const val MODE_STUDENT_REGISTER = 1
        private const val MODE_STAFF_PORTAL = 2
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)

        sessionManager = SessionManager(this)

        setupPrefixDropdown()
        setupTabListeners()
        binding.btnSubmit.setOnClickListener { handleFormSubmit() }
        updateUIForMode()

        // Resume a saved session only if Firebase still has the same user signed in.
        // The role is re-read from Firestore every time, so a role changed in the console
        // (e.g. STUDENT -> STAFF) takes effect the next time the app opens.
        val savedUser = sessionManager.getUser()
        val uid = FirebaseManager.currentUid()
        if (savedUser != null && uid != null && uid == savedUser.authUid) {
            setLoading(true)
            FirebaseManager.fetchUserProfile(uid) { result ->
                if (isFinishing || isDestroyed) return@fetchUserProfile
                result.fold(
                    onSuccess = { freshUser -> completeLogin(freshUser) },
                    onFailure = { e ->
                        FirebaseManager.signOut()
                        sessionManager.logout()
                        setLoading(false)
                        showError(e.message ?: "Please sign in again.")
                    }
                )
            }
        } else if (savedUser != null) {
            sessionManager.logout()
        }
    }

    private fun setupPrefixDropdown() {
        val prefixes = arrayOf("Mr.", "Ms.", "Mrs.", "Dr.", "Prof.")
        val adapter = ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, prefixes)
        binding.actvPrefix.setAdapter(adapter)
    }

    private fun setupTabListeners() {
        binding.tabLayoutMode.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                currentMode = tab?.position ?: MODE_STUDENT_SIGNIN
                updateUIForMode()
            }

            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })
    }

    private fun updateUIForMode() {
        binding.tilPassword.error = null
        binding.etPassword.setText("")
        when (currentMode) {
            MODE_STUDENT_SIGNIN -> {
                binding.layoutRegisterFields.visibility = View.GONE
                binding.tvRoleNote.visibility = View.GONE
                binding.btnSubmit.text = "Sign In as Student"
            }
            MODE_STUDENT_REGISTER -> {
                binding.layoutRegisterFields.visibility = View.VISIBLE
                binding.tvRoleNote.visibility = View.GONE
                binding.btnSubmit.text = "Register Student Account"
            }
            MODE_STAFF_PORTAL -> {
                binding.layoutRegisterFields.visibility = View.GONE
                binding.tvRoleNote.visibility = View.VISIBLE
                binding.tvRoleNote.text =
                    "Note: Staff accounts are created and authorized by the sports office administration. They cannot be registered in the app."
                binding.btnSubmit.text = "Sign In to Staff Portal"
            }
        }
    }

    private fun isPasswordSecure(password: String): Boolean {
        return password.length >= 8 &&
            password.any { it.isUpperCase() } &&
            password.any { it.isLowerCase() } &&
            password.any { it.isDigit() } &&
            password.any { !it.isLetterOrDigit() }
    }

    private fun setLoading(loading: Boolean) {
        binding.btnSubmit.isEnabled = !loading
        binding.tabLayoutMode.isEnabled = !loading
        if (loading) {
            binding.btnSubmit.text = "Please wait…"
        } else {
            updateButtonTextOnly()
        }
    }

    private fun updateButtonTextOnly() {
        binding.btnSubmit.text = when (currentMode) {
            MODE_STUDENT_REGISTER -> "Register Student Account"
            MODE_STAFF_PORTAL -> "Sign In to Staff Portal"
            else -> "Sign In as Student"
        }
    }

    private fun showError(message: String) {
        binding.tilPassword.error = message
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun handleFormSubmit() {
        binding.tilPassword.error = null
        val email = binding.etEmail.text.toString().trim()
        val password = binding.etPassword.text.toString()

        if (email.isBlank() || password.isBlank()) {
            Toast.makeText(this, "Please fill in email and password.", Toast.LENGTH_SHORT).show()
            return
        }
        if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            Toast.makeText(this, "Please enter a valid email address.", Toast.LENGTH_SHORT).show()
            return
        }

        when (currentMode) {
            MODE_STUDENT_REGISTER -> register(email, password)
            else -> signIn(email, password, staffPortal = currentMode == MODE_STAFF_PORTAL)
        }
    }

    private fun signIn(email: String, password: String, staffPortal: Boolean) {
        setLoading(true)
        FirebaseManager.signIn(email, password) { signInResult ->
            signInResult.fold(
                onSuccess = { uid ->
                    FirebaseManager.fetchUserProfile(uid) { profileResult ->
                        setLoading(false)
                        profileResult.fold(
                            onSuccess = { user ->
                                // Each tab accepts only its own role (FR-01)
                                if (staffPortal && user.role != UserRole.STAFF) {
                                    FirebaseManager.signOut()
                                    showError("This account is not authorized for the Staff Portal.")
                                } else if (!staffPortal && user.role == UserRole.STAFF) {
                                    FirebaseManager.signOut()
                                    showError("Staff accounts must sign in through the Staff Portal tab.")
                                } else {
                                    completeLogin(user)
                                }
                            },
                            onFailure = { e ->
                                FirebaseManager.signOut()
                                showError(e.message ?: "Could not load your profile.")
                            }
                        )
                    }
                },
                onFailure = { e ->
                    setLoading(false)
                    showError(e.message ?: "Sign-in failed.")
                }
            )
        }
    }

    private fun register(email: String, password: String) {
        val prefix = binding.actvPrefix.text.toString().trim()
        val firstName = binding.etFirstName.text.toString().trim()
        val middleName = binding.etMiddleName.text.toString().trim()
        val lastName = binding.etLastName.text.toString().trim()
        val studentId = binding.etStudentId.text.toString().trim()

        if (firstName.isBlank() || lastName.isBlank() || studentId.isBlank()) {
            Toast.makeText(this, "First name, last name, and student ID are required.", Toast.LENGTH_SHORT).show()
            return
        }
        if (!isPasswordSecure(password)) {
            binding.tilPassword.error =
                "Password must be at least 8 characters with uppercase, lowercase, number, and symbol."
            return
        }

        setLoading(true)
        FirebaseManager.registerStudent(
            prefix, firstName, middleName, lastName, email, password, studentId
        ) { result ->
            setLoading(false)
            result.fold(
                onSuccess = { user ->
                    Toast.makeText(this, "Account created. Welcome, ${user.firstName}!", Toast.LENGTH_SHORT).show()
                    completeLogin(user)
                },
                onFailure = { e -> showError(e.message ?: "Registration failed.") }
            )
        }
    }

    private fun completeLogin(user: User) {
        sessionManager.saveUser(user)
        openHome(user)
    }

    private fun openHome(user: User) {
        SportsRepository.startSession(user)
        val intent = if (user.role == UserRole.STAFF) {
            Intent(this, StaffMainActivity::class.java)
        } else {
            Intent(this, StudentMainActivity::class.java)
        }
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
        finish()
    }
}
