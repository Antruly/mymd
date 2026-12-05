package com.mymd.app.ui

import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.mymd.app.crypto.BiometricPromptResult
import com.mymd.app.ui.components.a11yButton
import com.mymd.app.ui.theme.Palette
import javax.crypto.Cipher

/**
 * Biometric unlock availability: a secure lock screen plus an enrolled
 * biometric strong enough for a Keystore `CryptoObject`. Callers recompute
 * this when the vault screen is (re)entered so a fingerprint enrolled in
 * system settings shows up without restarting the app.
 */
fun biometricUnlockAvailable(context: Context): Boolean {
    val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
    if (keyguard?.isDeviceSecure != true) return false
    val result = BiometricManager.from(context).canAuthenticate(
        BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.BIOMETRIC_STRONG,
    )
    return result == BiometricManager.BIOMETRIC_SUCCESS
}

/**
 * Thin wrapper over [BiometricPrompt] with the vault's copy. The prompt host
 * is the activity (`MainActivity : FragmentActivity`); the result callback
 * always runs on the main thread and hands back the cipher that the system
 * authorized, which is the only cipher allowed to touch the vault key.
 */
class BiometricPromptRunner(private val activity: FragmentActivity) {

    private var prompt: BiometricPrompt? = null

    fun authenticate(
        cipher: Cipher,
        title: String,
        subtitle: String,
        onResult: (BiometricPromptResult, Cipher?) -> Unit,
    ) {
        if (activity.isFinishing || activity.isDestroyed) {
            onResult(BiometricPromptResult.UNAVAILABLE, null)
            return
        }
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                // The system returns the authorized cipher; without it there
                // is nothing the caller may decrypt.
                val authorized = result.cryptoObject?.cipher
                if (authorized == null) {
                    onResult(BiometricPromptResult.FAILED, null)
                } else {
                    onResult(BiometricPromptResult.SUCCESS, authorized)
                }
            }

            override fun onAuthenticationFailed() {
                // Not terminal: the sheet stays up for another try. Cancel it
                // so the password field is reachable right away.
                prompt?.cancelAuthentication()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                onResult(errorToResult(errorCode), null)
            }
        }
        val biometricPrompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            callback,
        )
        prompt = biometricPrompt
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setNegativeButtonText("使用密码")
            .setConfirmationRequired(false)
            // The Keystore key only accepts biometrics; offering device
            // credentials here would fail the cipher anyway.
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()
        runCatching { biometricPrompt.authenticate(info, BiometricPrompt.CryptoObject(cipher)) }
            .onFailure { onResult(BiometricPromptResult.UNAVAILABLE, null) }
    }

    private fun errorToResult(errorCode: Int): BiometricPromptResult = when (errorCode) {
        BiometricPrompt.ERROR_USER_CANCELED,
        BiometricPrompt.ERROR_NEGATIVE_BUTTON,
        BiometricPrompt.ERROR_CANCELED,
        -> BiometricPromptResult.CANCELLED
        else -> BiometricPromptResult.UNAVAILABLE
    }
}

/** Resolves the hosting [FragmentActivity], unwrapping context wrappers. */
fun Context.findFragmentActivity(): FragmentActivity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is FragmentActivity) return current
        current = current.baseContext
    }
    return null
}

@Composable
fun rememberBiometricPromptRunner(): BiometricPromptRunner? {
    val context = LocalContext.current
    return remember(context) {
        context.findFragmentActivity()?.let { BiometricPromptRunner(it) }
    }
}

/**
 * Fingerprint affordance above the password field. 48 dp hit area, 64 dp
 * visual, palette violet so it reads as part of the vault.
 */
@Composable
fun BiometricUnlockButton(onTap: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Palette.Vault.copy(alpha = 0.16f))
                .border(1.dp, Palette.Line, RoundedCornerShape(22.dp))
                .clickable(onClick = onTap)
                .a11yButton("使用指纹解锁", onTap = onTap),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Fingerprint,
                contentDescription = null,
                tint = Palette.Vault,
                modifier = Modifier.size(34.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "触摸指纹解锁",
            style = MaterialTheme.typography.bodySmall,
            color = Palette.Muted,
        )
    }
}

/**
 * `指纹解锁` switch shown inside the unlocked vault. Turning it on needs the
 * master in memory, so it can only be flipped from this unlocked view.
 */
@Composable
fun BiometricSettingRow(
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Surface)
            .border(1.dp, Palette.Line, RoundedCornerShape(12.dp))
            .padding(start = 14.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.Fingerprint,
            contentDescription = null,
            tint = if (enabled) Palette.Vault else Palette.Muted,
            modifier = Modifier.size(20.dp),
        )
        Column(
            Modifier
                .weight(1f)
                .padding(start = 10.dp, top = 8.dp, bottom = 8.dp),
        ) {
            Text(
                text = "指纹解锁",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.Ink,
            )
            Text(
                text = if (enabled) "已开启 · 仍可用密码解锁" else "开启后可用指纹代替密码",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Muted,
            )
        }
        Switch(
            checked = enabled,
            onCheckedChange = onToggle,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Palette.OnAccent,
                checkedTrackColor = Palette.Vault,
                uncheckedThumbColor = Palette.Muted,
                uncheckedTrackColor = Palette.SurfaceHi,
            ),
        )
    }
}
