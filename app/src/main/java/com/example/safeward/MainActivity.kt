package com.example.safeward

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.util.Patterns
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.Button
import android.widget.EditText
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.safeward.data.MockDataRepository
import com.example.safeward.model.User
import com.example.safeward.network.SessionManager
import com.example.safeward.ui.auth.OtpCodeView
import com.example.safeward.ui.auth.RoleRouter

class MainActivity : AppCompatActivity() {

    private lateinit var mainScroll: ScrollView
    private lateinit var mainContainer: ViewGroup
    private lateinit var emailInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var roleSpinner: Spinner
    private lateinit var otpSection: View
    private lateinit var devOtpCodeText: TextView
    private lateinit var devOtpAccountHint: TextView
    private lateinit var otpCodeView: OtpCodeView
    private lateinit var otpErrorText: TextView
    private lateinit var continueButton: Button

    private var activeOtpUser: User? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        mainScroll = findViewById(R.id.mainScroll)
        mainContainer = findViewById(R.id.main)
        val basePad = mainContainer.paddingLeft
        ViewCompat.setOnApplyWindowInsetsListener(mainContainer) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(
                systemBars.left + basePad,
                systemBars.top + basePad,
                systemBars.right + basePad,
                systemBars.bottom + basePad
            )
            insets
        }

        emailInput = findViewById(R.id.emailInput)
        passwordInput = findViewById(R.id.passwordInput)
        roleSpinner = findViewById(R.id.roleSpinner)
        otpSection = findViewById(R.id.otpSection)
        devOtpCodeText = findViewById(R.id.devOtpCodeText)
        devOtpAccountHint = findViewById(R.id.devOtpAccountHint)
        otpCodeView = findViewById(R.id.otpCodeView)
        otpErrorText = findViewById(R.id.otpErrorText)
        continueButton = findViewById(R.id.continueButton)

        // Reset OTP step if the user edits their email or changes role after clicking Sign In.
        emailInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val user = activeOtpUser ?: return
                if (!s?.toString().orEmpty().trim().equals(user.email, ignoreCase = true)) {
                    hideOtpSection()
                }
            }
        })

        roleSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                val user = activeOtpUser ?: return
                val selectedRole = roleSpinner.selectedItem.toString()
                if (!user.role.equals(selectedRole, ignoreCase = true)) {
                    hideOtpSection()
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        val fillAction = View.OnClickListener {
            activeOtpUser?.let { user ->
                otpCodeView.setCode(user.mockOtp)
                otpErrorText.visibility = View.GONE
            }
        }
        findViewById<View>(R.id.autoFillOtpButton).setOnClickListener(fillAction)
        findViewById<View>(R.id.devOtpBanner).setOnClickListener(fillAction)

        otpCodeView.onCodeChanged = {
            otpErrorText.visibility = View.GONE
        }

        continueButton.setOnClickListener { handleSignIn() }
    }

    private fun showOtpSection(user: User) {
        activeOtpUser = user
        otpCodeView.clear()
        otpErrorText.visibility = View.GONE
        devOtpCodeText.text = user.mockOtp
        devOtpAccountHint.text = "Account: ${user.name} • Role: ${user.role}"
        continueButton.text = "Verify & Sign In"

        if (otpSection.visibility != View.VISIBLE) {
            TransitionManager.beginDelayedTransition(
                mainContainer,
                AutoTransition().apply { duration = 240L }
            )
            otpSection.visibility = View.VISIBLE
        }

        mainScroll.post {
            mainScroll.smoothScrollTo(0, continueButton.bottom)
            otpCodeView.focusFirst()
        }
    }

    private fun hideOtpSection() {
        activeOtpUser = null
        if (otpSection.visibility != View.GONE) {
            TransitionManager.beginDelayedTransition(
                mainContainer,
                AutoTransition().apply { duration = 200L }
            )
            otpSection.visibility = View.GONE
        }
        otpCodeView.clear()
        otpErrorText.visibility = View.GONE
        continueButton.text = "Sign In"
    }

    private fun handleSignIn() {
        val email = emailInput.text.toString().trim()
        val password = passwordInput.text.toString()
        val selectedRole = roleSpinner.selectedItem.toString()

        if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            emailInput.error = "Enter a valid email address"
            return
        }
        if (password.isBlank()) {
            passwordInput.error = "Enter your password"
            return
        }

        val user = MockDataRepository.findByEmail(this, email)
        if (user == null) {
            emailInput.error = "No SafeWard account found for this email"
            return
        }

        if (!user.role.equals(selectedRole, ignoreCase = true)) {
            Toast.makeText(
                this,
                "This account is not registered as $selectedRole",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        // Step 1: credentials & role valid -> reveal Developer Mode OTP card & 6-digit box.
        if (otpSection.visibility != View.VISIBLE || activeOtpUser?.userId != user.userId) {
            showOtpSection(user)
            return
        }

        // Step 2: verify the 6-digit OTP code.
        val enteredOtp = otpCodeView.getCode()
        if (enteredOtp.length < OtpCodeView.DIGIT_COUNT) {
            otpErrorText.text = "Enter the 6-digit code shown above"
            otpErrorText.visibility = View.VISIBLE
            otpCodeView.showError()
            return
        }

        if (enteredOtp != user.mockOtp) {
            otpErrorText.text = "Incorrect verification code"
            otpErrorText.visibility = View.VISIBLE
            otpCodeView.showError()
            return
        }

        Toast.makeText(this, "Welcome ${user.name} (${user.role})", Toast.LENGTH_SHORT).show()
        SessionManager(this).start(user)
        RoleRouter.launchHome(this, user)
        finish()
    }
}
