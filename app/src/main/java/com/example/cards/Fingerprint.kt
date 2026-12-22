package com.example.cards

import android.content.Context
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.widget.Toast

/** Runs [onSuccess] only after a fingerprint (or other strong biometric) match. No PIN fallback. */
internal fun askFingerprint(context: Context, why: String, onSuccess: () -> Unit) {
    val executor = context.mainExecutor
    BiometricPrompt.Builder(context)
        .setTitle("Verify it's you")
        .setSubtitle(why)
        .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG)
        .setNegativeButton("Cancel", executor) { _, _ -> }
        .build()
        .authenticate(CancellationSignal(), executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED ||
                    errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                ) return
                Toast.makeText(context, errString, Toast.LENGTH_LONG).show()
            }
        })
}
