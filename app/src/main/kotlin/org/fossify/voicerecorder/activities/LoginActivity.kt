package org.fossify.voicerecorder.activities

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import androidx.core.net.toUri
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.getContrastColor
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.extensions.setDebouncedClickListener
import org.fossify.commons.extensions.toast
import org.fossify.commons.extensions.updateTextColors
import org.fossify.commons.extensions.value
import org.fossify.voicerecorder.R
import org.fossify.voicerecorder.databinding.ActivityLoginBinding
import org.fossify.voicerecorder.extensions.config
import org.fossify.voicerecorder.helpers.ConversaApi
import org.fossify.voicerecorder.helpers.ConversaException

/** Signs the user in to the Audit AI platform. The main screen opens only after a successful sign in. */
class LoginActivity : SimpleActivity() {
    private lateinit var binding: ActivityLoginBinding
    private var isSigningIn = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupEdgeToEdge(padTopSystem = listOf(binding.loginScroll), padBottomImeAndSystem = listOf(binding.loginScroll))

        binding.loginSubmit.setDebouncedClickListener { submit() }
        binding.loginForgot.setOnClickListener { openForgotPassword() }
        binding.loginPassword.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit()
                true
            } else {
                false
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateTextColors(binding.loginScroll)
        val primary = getProperPrimaryColor()
        binding.loginSubmit.backgroundTintList = ColorStateList.valueOf(primary)
        binding.loginSubmit.setTextColor(primary.getContrastColor())
        binding.loginForgot.setTextColor(primary)
    }

    private fun submit() {
        if (isSigningIn) {
            return
        }

        val email = binding.loginEmail.value.trim()
        val password = binding.loginPassword.value
        binding.loginEmailLayout.error = if (email.isEmpty()) getString(R.string.conversa_enter_email) else null
        binding.loginPasswordLayout.error =
            if (password.isEmpty()) getString(R.string.conversa_enter_password) else null
        binding.loginError.beGone()
        if (email.isEmpty() || password.isEmpty()) {
            return
        }

        hideKeyboard()
        setSigningIn(true)
        ConversaApi.login(this, email, password, binding.loginRemember.isChecked) { result ->
            setSigningIn(false)
            result.onSuccess { openMain() }.onFailure { showError(it) }
        }
    }

    private fun setSigningIn(signingIn: Boolean) {
        isSigningIn = signingIn
        binding.loginSubmit.isEnabled = !signingIn
        binding.loginSubmit.setText(if (signingIn) R.string.conversa_signing_in else R.string.conversa_sign_in)
    }

    private fun showError(error: Throwable) {
        binding.loginError.text = (error as? ConversaException)?.message ?: getString(R.string.conversa_error_generic)
        binding.loginError.beVisible()
    }

    private fun openMain() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        finish()
    }

    private fun openForgotPassword() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, ConversaApi.FORGOT_PASSWORD_URL.toUri()))
        } catch (ignored: ActivityNotFoundException) {
            toast(org.fossify.commons.R.string.no_app_found)
        }
    }

    override fun onBackPressedCompat(): Boolean {
        // there is nothing behind the login screen, so leave the app
        finishAffinity()
        return true
    }

    companion object {
        /** Opens the login screen on its own, closing everything else. */
        fun start(activity: android.app.Activity) {
            activity.config.clearSession()
            activity.startActivity(
                Intent(activity, LoginActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            activity.finish()
        }
    }
}
