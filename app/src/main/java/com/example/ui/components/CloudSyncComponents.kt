package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.cloud.CloudSnapshotInfo
import com.example.data.cloud.CloudUserProfile
import com.example.ui.i18n.Strings
import com.example.ui.theme.LocalNaqdiPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class CloudSyncStatus {
    IDLE,
    SIGNING_IN,
    SYNCING,
    SYNCED,
    ERROR
}

data class CloudConflictPrompt(
    val localAccountCount: Int,
    val localTxCount: Int,
    val cloudAccountCount: Int,
    val cloudTxCount: Int,
    val cloudLastSyncedAtMs: Long
)

data class CloudSyncUiState(
    val isConfigured: Boolean = false,
    val user: CloudUserProfile? = null,
    val status: CloudSyncStatus = CloudSyncStatus.IDLE,
    val autoSyncEnabled: Boolean = true,
    val lastCloudSyncAtMs: Long = 0L,
    val errorMessage: String? = null,
    val snapshots: List<CloudSnapshotInfo> = emptyList(),
    val pendingConflict: CloudConflictPrompt? = null
)

@Composable
fun CloudSyncCard(
    cloudState: CloudSyncUiState,
    lang: String,
    compact: Boolean = false,
    onSignInGoogle: () -> Unit,
    onSignOut: () -> Unit,
    onSyncNow: () -> Unit,
    onRestoreCloud: () -> Unit,
    onMergeCloud: () -> Unit,
    onToggleAutoSync: (Boolean) -> Unit
) {
    val pal = LocalNaqdiPalette.current
    var showRestoreConfirm by remember { mutableStateOf(false) }
    var showSignOutConfirm by remember { mutableStateOf(false) }

    if (showRestoreConfirm) {
        ConfirmDialog(
            title = Strings.tr(lang, "استعادة النسخة السحابية", "Restore Cloud Backup"),
            message = Strings.tr(
                lang,
                "سيتم استبدال الحسابات والمعاملات الحالية على هذا الجهاز بآخر نسخة محفوظة على السحابة (مع الاحتفاظ بقفل التطبيق وصور الإيصالات المحلية).",
                "Current local accounts and transactions will be replaced with your latest cloud backup (app lock and local receipt files are preserved)."
            ),
            danger = false,
            lang = lang,
            onConfirm = {
                showRestoreConfirm = false
                onRestoreCloud()
            },
            onDismiss = { showRestoreConfirm = false }
        )
    }

    if (showSignOutConfirm) {
        ConfirmDialog(
            title = Strings.tr(lang, "تسجيل الخروج من الحساب السحابي", "Sign Out of Cloud Account"),
            message = Strings.tr(
                lang,
                "ستبقى جميع بياناتك محفوظة محلياً على هذا الجهاز ولن يتم حذف أي شيء، لكن ستتوقف المزامنة السحابية حتى تعيد تسجيل الدخول.",
                "All your data remains safely on this device, and cloud sync will pause until you sign in again."
            ),
            danger = false,
            lang = lang,
            onConfirm = {
                showSignOutConfirm = false
                onSignOut()
            },
            onDismiss = { showSignOutConfirm = false }
        )
    }

    val isBusy = cloudState.status == CloudSyncStatus.SIGNING_IN || cloudState.status == CloudSyncStatus.SYNCING
    val user = cloudState.user

    NaqdiCard(
        backgroundColor = if (user != null) pal.card else pal.primarySoft.copy(alpha = 0.65f),
        borderColor = if (user != null) pal.primary.copy(alpha = 0.4f) else pal.primary.copy(alpha = 0.35f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (user != null) pal.primarySoft else pal.card),
                contentAlignment = Alignment.Center
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp,
                        color = pal.primary
                    )
                } else {
                    Icon(
                        imageVector = when {
                            user == null -> Icons.Default.Cloud
                            cloudState.status == CloudSyncStatus.ERROR -> Icons.Default.CloudOff
                            cloudState.lastCloudSyncAtMs > 0L -> Icons.Default.CloudDone
                            else -> Icons.Default.CloudSync
                        },
                        contentDescription = null,
                        tint = if (cloudState.status == CloudSyncStatus.ERROR) pal.danger else pal.primary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = Strings.tr(lang, "المزامنة السحابية (Firebase)", "Cloud Sync & Backup (Firebase)"),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = pal.text
                )
                Text(
                    text = if (user != null) {
                        user.email.ifBlank { user.displayName }
                    } else {
                        Strings.tr(
                            lang,
                            "سجّل الدخول بحساب Google لحفظ بياناتك المالية على السحابة ومزامنتها بين أجهزتك بأمان.",
                            "Sign in with Google to back up and sync your financial data securely across devices."
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = pal.muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (user != null) {
                IconButton(
                    onClick = { showSignOutConfirm = true },
                    enabled = !isBusy
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Logout,
                        contentDescription = Strings.tr(lang, "تسجيل الخروج", "Sign out"),
                        tint = pal.muted
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        if (user == null) {
            if (!cloudState.errorMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = pal.dangerSoft,
                    border = BorderStroke(1.dp, pal.danger.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = cloudState.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.danger,
                        modifier = Modifier.padding(10.dp)
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
            NaqdiPrimaryButton(
                text = if (cloudState.status == CloudSyncStatus.SIGNING_IN) {
                    Strings.tr(lang, "جاري تسجيل الدخول...", "Signing in...")
                } else {
                    Strings.tr(lang, "تسجيل الدخول بحساب Google", "Sign in with Google")
                },
                onClick = onSignInGoogle,
                enabled = !isBusy && cloudState.isConfigured,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = Strings.tr(
                    lang,
                    "يعمل التطبيق بكامل ميزاته بدون إنترنت، وتبقى كلمة السر وصور الإيصالات محفوظة محلياً على جهازك فقط.",
                    "Works 100% offline. App PIN lock and receipt images stay strictly on your device."
                ),
                style = MaterialTheme.typography.labelSmall,
                color = pal.muted
            )
        } else {
            if (cloudState.lastCloudSyncAtMs > 0L) {
                Text(
                    text = "${Strings.tr(lang, "آخر مزامنة سحابية:", "Last cloud sync:")} ${formatCloudTs(cloudState.lastCloudSyncAtMs)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = pal.primary
                )
                Spacer(Modifier.height(6.dp))
            }

            if (!cloudState.errorMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = pal.dangerSoft,
                    border = BorderStroke(1.dp, pal.danger.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = cloudState.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.danger,
                        modifier = Modifier.padding(10.dp)
                    )
                }
                Spacer(Modifier.height(8.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = Strings.tr(lang, "المزامنة السحابية التلقائية", "Automatic Cloud Sync"),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = pal.text
                    )
                    Text(
                        text = Strings.tr(
                            lang,
                            "رفع التعديلات تلقائياً بعد حفظ أي معاملة أو حساب",
                            "Automatically upload changes after saving transactions or accounts"
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = pal.muted
                    )
                }
                Switch(
                    checked = cloudState.autoSyncEnabled,
                    onCheckedChange = onToggleAutoSync,
                    enabled = !isBusy
                )
            }

            Spacer(Modifier.height(10.dp))

            NaqdiPrimaryButton(
                text = if (cloudState.status == CloudSyncStatus.SYNCING) {
                    Strings.tr(lang, "جاري المزامنة...", "Syncing...")
                } else {
                    Strings.tr(lang, "مزامنة ورفع البيانات الآن", "Sync & Upload Now")
                },
                onClick = onSyncNow,
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                NaqdiSecondaryButton(
                    text = Strings.tr(lang, "استعادة السحابة", "Restore Cloud"),
                    onClick = { showRestoreConfirm = true },
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f)
                )
                NaqdiSecondaryButton(
                    text = Strings.tr(lang, "دمج مع السحابة", "Merge Cloud"),
                    onClick = onMergeCloud,
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f)
                )
            }

            val latestSnap = cloudState.snapshots.firstOrNull()
            if (!compact && latestSnap != null) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = pal.border)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = Strings.tr(
                        lang,
                        "آخر نسخة سحابية محفوظة",
                        "Latest Saved Cloud Sync"
                    ),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = pal.text
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = localizeSyncLabel(latestSnap.label, lang),
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = pal.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${latestSnap.accountCount} ${Strings.tr(lang, "حساب", "acc")} • ${latestSnap.txCount} ${Strings.tr(lang, "معاملة", "tx")} • ${latestSnap.deviceName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = pal.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = formatCloudTs(latestSnap.syncedAtMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = pal.muted
                    )
                }
            }
        }
    }
}

@Composable
fun CloudConflictDialog(
    conflict: CloudConflictPrompt,
    lang: String,
    onMerge: () -> Unit,
    onRestoreCloud: () -> Unit,
    onPushLocal: () -> Unit,
    onDismiss: () -> Unit
) {
    val pal = LocalNaqdiPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = pal.card,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.AutoMirrored.Filled.MergeType, contentDescription = null, tint = pal.primary)
                Text(
                    text = Strings.tr(lang, "تم العثور على نسخة سحابية", "Cloud Backup Found"),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = pal.text
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = Strings.tr(
                        lang,
                        "يوجد بيانات محفوظة على هذا الجهاز وأخرى محفوظة في حسابك السحابي. كيف تفضّل المتابعة؟",
                        "You have data both on this device and in your cloud account. How would you like to proceed?"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = pal.muted
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = pal.cardAlt,
                    border = BorderStroke(1.dp, pal.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = Strings.tr(
                                lang,
                                "على الجهاز: ${conflict.localAccountCount} حساب • ${conflict.localTxCount} معاملة",
                                "On this device: ${conflict.localAccountCount} accounts • ${conflict.localTxCount} transactions"
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = pal.text
                        )
                        Text(
                            text = Strings.tr(
                                lang,
                                "على السحابة: ${conflict.cloudAccountCount} حساب • ${conflict.cloudTxCount} معاملة",
                                "In cloud: ${conflict.cloudAccountCount} accounts • ${conflict.cloudTxCount} transactions"
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = pal.primary
                        )
                        if (conflict.cloudLastSyncedAtMs > 0L) {
                            Text(
                                text = "${Strings.tr(lang, "آخر تحديث سحابي:", "Last cloud update:")} ${formatCloudTs(conflict.cloudLastSyncedAtMs)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = pal.muted
                            )
                        }
                    }
                }
                NaqdiPrimaryButton(
                    text = Strings.tr(lang, "دمج المحلي مع السحابة (موصى به)", "Merge Local + Cloud (Recommended)"),
                    onClick = onMerge,
                    modifier = Modifier.fillMaxWidth()
                )
                NaqdiSecondaryButton(
                    text = Strings.tr(lang, "استعادة نسخة السحابة فقط", "Restore Cloud Backup Only"),
                    onClick = onRestoreCloud,
                    modifier = Modifier.fillMaxWidth()
                )
                NaqdiSecondaryButton(
                    text = Strings.tr(lang, "الاحتفاظ بالمحلي ورفعه للسحابة", "Keep Local & Upload to Cloud"),
                    onClick = onPushLocal,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(Strings.tr(lang, "لاحقاً", "Later"), color = pal.muted)
            }
        }
    )
}

private fun formatCloudTs(ms: Long): String {
    if (ms <= 0L) return "-"
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))
}

private fun localizeSyncLabel(raw: String, lang: String): String {
    return when (raw.trim()) {
        "Auto Sync" -> Strings.tr(lang, "مزامنة تلقائية", "Auto Sync")
        "Manual Backup", "Manual Upload" -> Strings.tr(lang, "مزامنة يدوية", "Manual Sync")
        "Merged Sync" -> Strings.tr(lang, "مزامنة بعد الدمج", "Merged Sync")
        "Initial Sync" -> Strings.tr(lang, "المزامنة الأولى", "Initial Sync")
        "" -> Strings.tr(lang, "مزامنة سحابية", "Cloud Sync")
        else -> raw
    }
}

