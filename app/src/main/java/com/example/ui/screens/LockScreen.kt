package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.PinUnlockResult
import com.example.ui.i18n.Strings
import com.example.ui.theme.LocalNaqdiPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun LockScreen(
    lang: String,
    hasPin: Boolean,
    biometricEnabled: Boolean,
    lockoutUntilMs: Long,
    onUnlockPin: suspend (String) -> PinUnlockResult,
    onRequestBiometric: () -> Unit
) {
    val pal = LocalNaqdiPalette.current
    val scope = rememberCoroutineScope()
    var entered by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf("") }
    var verifying by remember { mutableStateOf(false) }
    var remainingLockSec by remember { mutableIntStateOf(0) }

    LaunchedEffect(lockoutUntilMs) {
        while (true) {
            val diff = lockoutUntilMs - System.currentTimeMillis()
            if (diff <= 0L) {
                remainingLockSec = 0
                break
            }
            remainingLockSec = ((diff + 999L) / 1000L).toInt().coerceAtLeast(1)
            delay(500L)
        }
    }

    LaunchedEffect(biometricEnabled) {
        if (biometricEnabled) {
            onRequestBiometric()
        }
    }

    val isLockedOut = remainingLockSec > 0
    val canSubmit = entered.length >= 4 && !verifying && !isLockedOut

    fun submitPin() {
        if (!canSubmit) return
        val candidate = entered
        verifying = true
        errorMsg = ""
        scope.launch {
            when (val res = onUnlockPin(candidate)) {
                PinUnlockResult.Success -> {
                    entered = ""
                }
                is PinUnlockResult.LockedOut -> {
                    entered = ""
                    errorMsg = Strings.tr(
                        lang,
                        "تم إيقاف المحاولات مؤقتاً — انتظر ${res.remainingSec} ثانية",
                        "Too many attempts — wait ${res.remainingSec}s"
                    )
                }
                is PinUnlockResult.WrongPin -> {
                    entered = ""
                    errorMsg = if (res.lockoutUntilMs > System.currentTimeMillis()) {
                        val sec = (((res.lockoutUntilMs - System.currentTimeMillis()) + 999L) / 1000L).toInt().coerceAtLeast(1)
                        Strings.tr(
                            lang,
                            "محاولات خاطئة متكررة — انتظر $sec ثانية",
                            "Too many wrong attempts — wait ${sec}s"
                        )
                    } else {
                        Strings.tr(lang, "كود خاطئ، حاول مرة أخرى", "Incorrect PIN, try again")
                    }
                }
            }
            verifying = false
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = pal.bg
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 28.dp, vertical = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(pal.primarySoft),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = pal.primary, modifier = Modifier.size(34.dp))
                }
                Text(
                    text = Strings.appName(lang),
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                    color = pal.text
                )
                Text(
                    text = if (hasPin) {
                        Strings.tr(lang, "أدخل كود القفل ثم اضغط تأكيد", "Enter PIN then tap confirm")
                    } else {
                        Strings.tr(lang, "التطبيق مقفل بالبصمة", "Unlock using Biometrics")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = pal.muted
                )
            }

            if (hasPin) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    // Never expose exact stored PIN length: show 4 base dots expanding dynamically up to 8.
                    val visibleDots = maxOf(4, entered.length).coerceAtMost(8)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        for (i in 0 until visibleDots) {
                            val filled = i < entered.length
                            Box(
                                modifier = Modifier
                                    .size(15.dp)
                                    .clip(CircleShape)
                                    .background(if (filled) pal.primary else pal.border)
                            )
                        }
                    }

                    if (isLockedOut) {
                        Text(
                            text = Strings.tr(
                                lang,
                                "مقفل مؤقتاً بسبب المحاولات الخاطئة: $remainingLockSec ث",
                                "Temporarily locked: ${remainingLockSec}s remaining"
                            ),
                            color = pal.danger,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    } else if (errorMsg.isNotEmpty()) {
                        Text(errorMsg, color = pal.danger, style = MaterialTheme.typography.bodySmall)
                    }

                    val rows = listOf(
                        listOf("1", "2", "3"),
                        listOf("4", "5", "6"),
                        listOf("7", "8", "9"),
                        listOf("del", "0", "ok")
                    )

                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.alpha(if (isLockedOut || verifying) 0.45f else 1f)
                    ) {
                        rows.forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                                row.forEach { key ->
                                    when (key) {
                                        "del" -> KeyCircle(
                                            enabled = !isLockedOut && !verifying && entered.isNotEmpty(),
                                            onClick = {
                                                if (entered.isNotEmpty()) entered = entered.dropLast(1)
                                                errorMsg = ""
                                            }
                                        ) {
                                            Icon(Icons.AutoMirrored.Filled.Backspace, contentDescription = null, tint = pal.muted, modifier = Modifier.size(24.dp))
                                        }
                                        "ok" -> KeyCircle(
                                            enabled = canSubmit,
                                            containerColor = if (canSubmit) pal.primary else pal.card,
                                            borderColor = if (canSubmit) pal.primary else pal.border,
                                            onClick = { submitPin() }
                                        ) {
                                            Icon(
                                                Icons.Default.Check,
                                                contentDescription = Strings.tr(lang, "تأكيد", "Confirm"),
                                                tint = if (canSubmit) Color.White else pal.muted,
                                                modifier = Modifier.size(26.dp)
                                            )
                                        }
                                        else -> KeyCircle(
                                            enabled = !isLockedOut && !verifying && entered.length < 8,
                                            onClick = {
                                                if (entered.length < 8) {
                                                    entered += key
                                                    errorMsg = ""
                                                }
                                            }
                                        ) {
                                            Text(key, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = pal.text)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Surface(
                    modifier = Modifier.clickable { onRequestBiometric() },
                    shape = RoundedCornerShape(16.dp),
                    color = pal.primarySoft,
                    border = BorderStroke(1.5.dp, pal.primary)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Default.Fingerprint, contentDescription = null, tint = pal.primary, modifier = Modifier.size(30.dp))
                        Text(
                            text = Strings.tr(lang, "فتح بالبصمة", "Unlock with Biometrics"),
                            style = MaterialTheme.typography.titleMedium,
                            color = pal.primary
                        )
                    }
                }
            }

            if (biometricEnabled && hasPin) {
                Surface(
                    modifier = Modifier.clickable { onRequestBiometric() },
                    shape = RoundedCornerShape(12.dp),
                    color = Color.Transparent
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Fingerprint, contentDescription = null, tint = pal.primary)
                        Text(Strings.tr(lang, "استخدام البصمة", "Use Biometrics"), color = pal.primary, fontWeight = FontWeight.SemiBold)
                    }
                }
            } else {
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun KeyCircle(
    enabled: Boolean = true,
    containerColor: Color? = null,
    borderColor: Color? = null,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    val pal = LocalNaqdiPalette.current
    Surface(
        modifier = Modifier
            .size(68.dp)
            .clickable(enabled = enabled) { onClick() },
        shape = CircleShape,
        color = containerColor ?: pal.card,
        border = BorderStroke(1.dp, borderColor ?: pal.border)
    ) {
        Box(contentAlignment = Alignment.Center) {
            content()
        }
    }
}
