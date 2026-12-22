package com.toshgate.filebrowser.security

import android.content.Context
import android.os.SystemClock
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.toshgate.filebrowser.data.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Bloqueio da app com impressão digital, rosto ou o PIN/padrão do telemóvel.
 *
 * Pede autenticação ao abrir a app e ao voltar a ela depois de [TIMEOUT_MS] fora. As
 * transferências continuam a correr em segundo plano enquanto a app está bloqueada.
 */
class AppLock(private val settings: AppSettings) {
    private val _locked = MutableStateFlow(settings.appLockEnabled)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    val enabled: Boolean get() = settings.appLockEnabled

    private var backgroundedAt = 0L
    private var allowNextReturn = false

    fun setEnabled(value: Boolean) {
        settings.appLockEnabled = value
        if (!value) _locked.value = false
    }

    fun unlock() {
        _locked.value = false
    }

    fun onBackground() {
        backgroundedAt = SystemClock.elapsedRealtime()
    }

    fun onForeground() {
        val wasAway = backgroundedAt > 0 && SystemClock.elapsedRealtime() - backgroundedAt > TIMEOUT_MS
        if (enabled && wasAway && !allowNextReturn) _locked.value = true
        allowNextReturn = false
        backgroundedAt = 0
    }

    /** Antes de abrir um selector de ficheiros do sistema: voltar dele não volta a bloquear. */
    fun allowNextReturn() {
        allowNextReturn = true
    }

    companion object {
        const val TIMEOUT_MS = 60_000L

        /**
         * Impressão digital/rosto, com o PIN ou padrão do telemóvel como alternativa. Esta
         * combinação funciona em todas as versões do Android suportadas pela app.
         */
        private const val AUTHENTICATORS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

        /** O telemóvel tem algum bloqueio configurado (biometria ou PIN/padrão)? */
        fun isAvailable(context: Context): Boolean =
            BiometricManager.from(context).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

        fun authenticate(
            activity: FragmentActivity,
            title: String,
            onSuccess: () -> Unit,
            onError: (String) -> Unit = {},
        ) {
            val prompt = BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        // Cancelar não é erro a mostrar: o ecrã de bloqueio tem o botão para tentar de novo.
                        if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                            errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                            errorCode != BiometricPrompt.ERROR_CANCELED
                        ) onError(errString.toString())
                    }
                },
            )
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle("Usa a impressão digital ou o bloqueio do telemóvel")
                .setAllowedAuthenticators(AUTHENTICATORS)
                .build()
            prompt.authenticate(info)
        }
    }
}
