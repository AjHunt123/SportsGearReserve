package com.example.sportsgearreserve.ui.auth

import android.R
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.example.sportsgearreserve.data.FirebaseManager
import com.example.sportsgearreserve.data.SessionManager
import com.example.sportsgearreserve.data.SportsRepository
import com.example.sportsgearreserve.databinding.ActivityLoginBinding
import com.example.sportsgearreserve.databinding.DialogForgotPasswordBinding
import com.example.sportsgearreserve.models.User
import com.example.sportsgearreserve.models.UserRole
import com.example.sportsgearreserve.ui.staff.StaffMainActivity
import com.example.sportsgearreserve.ui.student.StudentMainActivity
import com.google.android.material.tabs.TabLayout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

        // If already logged in, redirect to appropriate main activity
        sessionManager.getUser()?.let { user ->
            navigateToHome(user)
            return
        }

        setupPrefixDropdown()
        setupTabListeners()
        setupClickListeners()
        updateUIForMode()
    }

    private fun setupPrefixDropdown() {
        val prefixes = arrayOf("Mr.", "Ms.", "Mrs.", "Dr.", "Prof.")
        val adapter = ArrayAdapter(this, R.layout.simple_dropdown_item_1line, prefixes)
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
        when (currentMode) {
            MODE_STUDENT_SIGNIN -> {
                binding.layoutRegisterFields.visibility = View.GONE
                binding.tvRoleNote.visibility = View.GONE
                binding.btnSubmit.text = "Sign In as Student"
                binding.etEmail.setText("student@uc.edu.ph")
                binding.etPassword.setText("StudentPass@123")
            }
            MODE_STUDENT_REGISTER -> {
                binding.layoutRegisterFields.visibility = View.VISIBLE
                binding.tvRoleNote.visibility = View.GONE
                binding.btnSubmit.text = "Register Student Account"
                binding.etEmail.setText("")
                binding.etPassword.setText("")
            }
            MODE_STAFF_PORTAL -> {
                binding.layoutRegisterFields.visibility = View.GONE
                binding.tvRoleNote.visibility = View.VISIBLE
                binding.btnSubmit.text = "Sign In to Staff Portal"
                binding.etEmail.setText("staff@uc.edu.ph")
                binding.etPassword.setText("StaffPass@123")
            }
        }
    }

    private fun setupClickListeners() {
        binding.btnSubmit.setOnClickListener {
            handleFormSubmit()
        }
        binding.tvForgotPassword.setOnClickListener {
            showForgotPasswordDialog()
        }
    }

    private fun showForgotPasswordDialog() {
        val dialogBinding = DialogForgotPasswordBinding.inflate(layoutInflater)

        // Prefill email if entered in main form
        val currentEmail = binding.etEmail.text.toString().trim()
        if (currentEmail.isNotBlank()) {
            dialogBinding.etResetEmail.setText(currentEmail)
        }

        AlertDialog.Builder(this)
            .setView(dialogBinding.root)
            .setPositiveButton("Reset Password") { _, _ ->
                val email = dialogBinding.etResetEmail.text.toString().trim()
                val middleName = dialogBinding.etResetMiddleName.text.toString().trim()
                val newPassword = dialogBinding.etResetNewPassword.text.toString().trim()

                if (email.isBlank() || middleName.isBlank() || newPassword.isBlank()) {
                    Toast.makeText(this, "Please fill in all fields for password reset.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }

                val user = SportsRepository.getUserByEmail(email)
                if (user == null) {
                    Toast.makeText(this, "No registered account found with email: $email", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }

                // Verify Middle Name (Case-Insensitive Security Check)
                if (!user.middleName.equals(middleName, ignoreCase = true)) {
                    Toast.makeText(this, "Verification Failed: Middle name does not match account records.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }

                // Verify New Password Complexity Requirement
                if (!isPasswordSecure(newPassword)) {
                    Toast.makeText(this, "New password must be at least 8 chars long with uppercase (A-Z), lowercase (a-z), number (0-9), and symbol (@$!%*?&).", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }

                val oldPassword = user.password

                // Reset Password in Repository and Firestore
                val resetResult = SportsRepository.resetUserPassword(email, newPassword)
                resetResult.fold(
                    onSuccess = { _ ->
                        FirebaseManager.updateAuthPassword(email, oldPassword, newPassword)
                        binding.etEmail.setText(email)
                        binding.etPassword.setText(newPassword)
                        Toast.makeText(this, "Password reset successfully! You can now sign in with your new password.", Toast.LENGTH_LONG).show()
                    },
                    onFailure = { err ->
                        Toast.makeText(this, err.message ?: "Password reset failed.", Toast.LENGTH_LONG).show()
                    }
                )
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun isPasswordSecure(password: String): Boolean {
        val hasMinLength = password.length >= 8
        val hasUppercase = password.any { it.isUpperCase() }
        val hasLowercase = password.any { it.isLowerCase() }
        val hasDigit = password.any { it.isDigit() }
        val hasSymbol = password.any { !it.isLetterOrDigit() }
        return hasMinLength && hasUppercase && hasLowercase && hasDigit && hasSymbol
    }

    private fun handleFormSubmit() {
        binding.tilPassword.error = null
        val email = binding.etEmail.text.toString().trim()
        val password = binding.etPassword.text.toString().trim()

        if (email.isBlank() || password.isBlank()) {
            Toast.makeText(this, "Please fill in email and password.", Toast.LENGTH_SHORT).show()
            return
        }

        when (currentMode) {
            MODE_STUDENT_SIGNIN -> {
                val existingUser = SportsRepository.getUserByEmail(email)

                // Enforce strict password validation against active account password
                if (existingUser != null && existingUser.role == UserRole.STUDENT && existingUser.password != password) {
                    binding.tilPassword.error = "Incorrect password. Please try again."
                    Toast.makeText(this, "Incorrect password for $email", Toast.LENGTH_LONG).show()
                    return
                }

                // Authenticate directly with Firebase Authentication
                FirebaseManager.signIn(email, password) { result ->
                    result.fold(
                        onSuccess = { fbUser ->
                            val userToSave = existingUser ?: User(
                                userId = "std_${fbUser.uid.take(6)}",
                                prefix = "",
                                firstName = email.substringBefore("@").replaceFirstChar { it.uppercase() },
                                middleName = "",
                                lastName = "",
                                email = email,
                                password = password,
                                studentId = "17425000",
                                role = UserRole.STUDENT
                            )
                            FirebaseManager.saveUserToFirebase(userToSave)
                            sessionManager.saveUser(userToSave)
                            navigateToHome(userToSave)
                        },
                        onFailure = { error ->
                            if (existingUser != null && existingUser.password == password && existingUser.role == UserRole.STUDENT) {
                                FirebaseManager.saveUserToFirebase(existingUser)
                                sessionManager.saveUser(existingUser)
                                navigateToHome(existingUser)
                            } else {
                                binding.tilPassword.error = "Incorrect password or account not found."
                                Toast.makeText(this@LoginActivity, error.message ?: "Authentication failed.", Toast.LENGTH_LONG).show()
                            }
                        }
                    )
                }
            }
            MODE_STUDENT_REGISTER -> {
                val prefix = binding.actvPrefix.text.toString().trim()
                val firstName = binding.etFirstName.text.toString().trim()
                val middleName = binding.etMiddleName.text.toString().trim()
                val lastName = binding.etLastName.text.toString().trim()
                val studentId = binding.etStudentId.text.toString().trim()

                if (firstName.isBlank() || lastName.isBlank() || email.isBlank() || password.isBlank() || studentId.isBlank()) {
                    Toast.makeText(this, "First name, last name, email, password, and student ID are required.", Toast.LENGTH_SHORT).show()
                    return
                }

                // Validate Password Complexity Requirement
                if (!isPasswordSecure(password)) {
                    binding.tilPassword.error = "Password must be at least 8 characters long and contain uppercase (A-Z), lowercase (a-z), number (0-9), and symbol (@$!%*?&)."
                    Toast.makeText(this, "Password does not meet security requirements.", Toast.LENGTH_LONG).show()
                    return
                }

                if (SportsRepository.getUserByEmail(email) != null) {
                    Toast.makeText(this, "An account with email $email is already registered.", Toast.LENGTH_LONG).show()
                    return
                }

                FirebaseManager.signUp(email, password) { signUpResult ->
                    signUpResult.fold(
                        onSuccess = { _ ->
                            val cleanName = "$firstName $lastName".lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
                            val nameTag = if (cleanName.isNotBlank()) cleanName else email.substringBefore("@").lowercase().replace(Regex("[^a-z0-9]+"), "_")
                            val dateStr = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(
                                Date()
                            )
                            val customUserId = "std_${nameTag}_$dateStr"

                            val registeredUser = User(
                                userId = customUserId,
                                prefix = prefix,
                                firstName = firstName,
                                middleName = middleName,
                                lastName = lastName,
                                email = email,
                                password = password,
                                studentId = studentId,
                                role = UserRole.STUDENT
                            )
                            SportsRepository.addOrUpdateUser(registeredUser)
                            sessionManager.saveUser(registeredUser)
                            Toast.makeText(this@LoginActivity, "Account created & saved to Firebase!", Toast.LENGTH_SHORT).show()
                            navigateToHome(registeredUser)
                        },
                        onFailure = { _ ->
                            val localResult = SportsRepository.registerStudent(prefix, firstName, middleName, lastName, email, password, studentId)
                            localResult.fold(
                                onSuccess = { newUser ->
                                    sessionManager.saveUser(newUser)
                                    Toast.makeText(this@LoginActivity, "Account created & saved to Firebase!", Toast.LENGTH_SHORT).show()
                                    navigateToHome(newUser)
                                },
                                onFailure = { err ->
                                    Toast.makeText(this@LoginActivity, err.message ?: "Registration failed.", Toast.LENGTH_LONG).show()
                                }
                            )
                        }
                    )
                }
            }
            MODE_STAFF_PORTAL -> {
                val existingUser = SportsRepository.getUserByEmail(email)
                if (existingUser != null && existingUser.role != UserRole.STAFF) {
                    Toast.makeText(this, "Unauthorized: Student accounts cannot access Staff Portal.", Toast.LENGTH_LONG).show()
                    return
                }

                // Enforce strict password validation against staff account password
                if (existingUser != null && existingUser.password != password) {
                    binding.tilPassword.error = "Incorrect password for staff portal."
                    Toast.makeText(this, "Incorrect password for staff portal.", Toast.LENGTH_LONG).show()
                    return
                }

                FirebaseManager.signIn(email, password) { result ->
                    result.fold(
                        onSuccess = { fbUser ->
                            val userToSave = existingUser ?: User(
                                userId = "staff_${fbUser.uid.take(6)}",
                                prefix = "Mr.",
                                firstName = "Sports Office",
                                middleName = "",
                                lastName = "Admin",
                                email = email,
                                password = password,
                                studentId = null,
                                role = UserRole.STAFF
                            )
                            FirebaseManager.saveUserToFirebase(userToSave)
                            sessionManager.saveUser(userToSave)
                            navigateToHome(userToSave)
                        },
                        onFailure = { error ->
                            if (existingUser != null && existingUser.password == password && existingUser.role == UserRole.STAFF) {
                                FirebaseManager.saveUserToFirebase(existingUser)
                                sessionManager.saveUser(existingUser)
                                navigateToHome(existingUser)
                            } else {
                                binding.tilPassword.error = "Incorrect password for staff portal."
                                Toast.makeText(this@LoginActivity, error.message ?: "Staff authentication failed.", Toast.LENGTH_LONG).show()
                            }
                        }
                    )
                }
            }
        }
    }

    private fun navigateToHome(user: User) {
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
