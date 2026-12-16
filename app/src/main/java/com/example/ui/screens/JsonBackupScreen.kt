package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.NaqdiAppState
import com.example.platform.BackupEntryInfo
import com.example.platform.BackupStorageManager
import com.example.platform.BackupStorageStatus
import com.example.ui.components.CloudSyncCard
import com.example.ui.components.CloudSyncUiState
import com.example.ui.components.ConfirmDialog
import com.example.ui.components.NaqdiCard
import com.example.ui.components.NaqdiPrimaryButton
import com.example.ui.components.NaqdiSecondaryButton
import com.example.ui.components.SmallChip
import com.example.ui.i18n.Strings
import com.example.ui.theme.LocalNaqdiPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun JsonBackupScreen(
    state: NaqdiAppState,
    storageStatus: BackupStorageStatus,
    backups: List<BackupEntryInfo>,
    cloudState: CloudSyncUiState = CloudSyncUiState(),
    onBack: () -> Unit,
    onSignInGoogle: () -> Unit = {},
    onSignOutCloud: () -> Unit = {},
    onSyncCloudNow: () -> Unit = {},
    onRestoreCloudNow: () -> Unit = {},
    onMergeCloudNow: () -> Unit = {},
    onToggleAutoCloudSync: (Boolean) -> Unit = {},
    onExportDevice: () -> Unit,
    onExportSaveAs: () -> Unit,
    onShareJson: () -> Unit,
    onImportJsonFile: () -> Unit,
    onPickSafFolder: () -> Unit,
    onSetAutoMode: (String) -> Unit,
    onPruneOldAutoBackups: () -> Unit,
    onRefresh: () -> Unit,
    onRestoreEntry: (BackupEntryInfo) -> Unit,
    onShareEntry: (BackupEntryInfo) -> Unit,
    onDeleteEntry: (BackupEntryInfo) -> Unit
) {
    val pal = LocalNaqdiPalette.current
    val lang = state.lang
    var pendingDelete by remember { mutableStateOf<BackupEntryInfo?>(null) }

    pendingDelete?.let { entry ->
        ConfirmDialog(
            title = Strings.tr(lang, "حذف النسخة الاحتياطية", "Delete Backup File"),
            message = Strings.tr(lang, "هل تريد حذف ${entry.name}؟", "Delete ${entry.name}?"),
            danger = true,
            lang = lang,
            onConfirm = {
                onDeleteEntry(entry)
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = pal.text)
                    }
                    Column {
                        Text(
                            text = Strings.secBackup(lang),
                            style = MaterialTheme.typography.titleLarge,
                            color = pal.text
                        )
                        Text(
                            text = Strings.tr(lang, "نسخ احتياطي كامل بصيغة JSON متوافق مع جميع الإصدارات", "Full lossless v1/v2/v3 JSON backup & import"),
                            style = MaterialTheme.typography.bodySmall,
                            color = pal.muted
                        )
                    }
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Default.Refresh, contentDescription = null, tint = pal.primary)
                }
            }
        }

        // Cloud Sync & Backup Card (Firebase)
        item {
            CloudSyncCard(
                cloudState = cloudState,
                lang = lang,
                compact = false,
                onSignInGoogle = onSignInGoogle,
                onSignOut = onSignOutCloud,
                onSyncNow = onSyncCloudNow,
                onRestoreCloud = onRestoreCloudNow,
                onMergeCloud = onMergeCloudNow,
                onToggleAutoSync = onToggleAutoCloudSync
            )
        }

        // Storage & Last Backup Status Card
        item {
            NaqdiCard(backgroundColor = pal.primarySoft, borderColor = pal.primary.copy(alpha = 0.35f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Default.Backup, contentDescription = null, tint = pal.primary, modifier = Modifier.size(28.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = Strings.tr(lang, "حالة الحفظ المحلي", "Backup Storage Status"),
                            style = MaterialTheme.typography.titleMedium,
                            color = pal.primary
                        )
                        val folderText = if (storageStatus.hasSafFolder) {
                            "${storageStatus.downloadsFolder} + ${storageStatus.safFolderLabel}"
                        } else {
                            storageStatus.downloadsFolder
                        }
                        Text(
                            text = "${Strings.tr(lang, "مجلد الحفظ:", "Location:")} $folderText",
                            style = MaterialTheme.typography.bodySmall,
                            color = pal.text
                        )
                        if (state.lastBackup > 0L) {
                            Text(
                                text = "${Strings.tr(lang, "آخر نسخة يدوية:", "Last manual backup:")} ${formatTs(state.lastBackup)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = pal.muted
                            )
                        }
                        if (state.lastAutoBackup > 0L) {
                            Text(
                                text = "${Strings.tr(lang, "آخر نسخة تلقائية:", "Last auto-backup:")} ${formatTs(state.lastAutoBackup)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = pal.muted
                            )
                        }
                    }
                }
            }
        }

        // IMPORT JSON Section (prominent for migrating existing backup!)
        item {
            NaqdiCard {
                Text(
                    text = Strings.tr(lang, "استيراد بيانات من ملف JSON", "Import Existing JSON Backup"),
                    style = MaterialTheme.typography.titleMedium,
                    color = pal.text
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = Strings.tr(
                        lang,
                        "استرجع بياناتك الحالية من أي ملف JSON احتياطي (v1 / v2 / v3) بما فيها الحسابات، المعاملات، المرفقات، الديون، الأهداف، والعملاء مع معاينة قبل الاستبدال.",
                        "Import any v1/v2/v3 Naqdi JSON backup cleanly with full preview before applying."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = pal.muted
                )
                Spacer(Modifier.height(10.dp))
                NaqdiPrimaryButton(
                    text = "📥 ${Strings.tr(lang, "اختيار ملف JSON واستيراده", "Choose & Import JSON Backup")}",
                    onClick = onImportJsonFile,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // EXPORT JSON Section
        item {
            NaqdiCard {
                Text(
                    text = Strings.tr(lang, "تصدير نسخة احتياطية (JSON)", "Export JSON Backup"),
                    style = MaterialTheme.typography.titleMedium,
                    color = pal.text
                )
                Spacer(Modifier.height(10.dp))
                NaqdiPrimaryButton(
                    text = "💾 ${Strings.tr(lang, "حفظ نسخة على الجهاز (Downloads / المجلد)", "Save to Device (Downloads / Folder)")}",
                    onClick = onExportDevice,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NaqdiSecondaryButton(
                        text = Strings.tr(lang, "حفظ باسم في مكان آخر", "Save As..."),
                        onClick = onExportSaveAs,
                        modifier = Modifier.weight(1f)
                    )
                    NaqdiSecondaryButton(
                        text = Strings.tr(lang, "مشاركة ملف JSON", "Share JSON"),
                        onClick = onShareJson,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(8.dp))
                NaqdiSecondaryButton(
                    text = if (storageStatus.hasSafFolder) {
                        "📁 ${Strings.tr(lang, "تغيير المجلد المخصص (${storageStatus.safFolderLabel})", "Change Custom Folder (${storageStatus.safFolderLabel})")}"
                    } else {
                        "📁 ${Strings.tr(lang, "اختيار مجلد نسخ تلقائي (SAF)", "Pick Custom Auto-Backup Folder (SAF)")}"
                    },
                    onClick = onPickSafFolder,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Auto-backup schedule & retention policy
        item {
            val autoCount = backups.count { BackupStorageManager.isAutoBackupFileName(it.name) }
            val maxKeep = BackupStorageManager.MAX_AUTO_BACKUPS
            NaqdiCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = Strings.tr(lang, "جدولة النسخ الاحتياطي التلقائي", "Auto-Backup Schedule"),
                        style = MaterialTheme.typography.titleMedium,
                        color = pal.text
                    )
                    SmallChip(
                        label = Strings.tr(lang, "التلقائي: $autoCount / $maxKeep", "Auto: $autoCount / $maxKeep"),
                        bgColor = if (autoCount > maxKeep) pal.dangerSoft else pal.primarySoft,
                        textColor = if (autoCount > maxKeep) pal.danger else pal.primary
                    )
                }
                Spacer(Modifier.height(8.dp))
                val modes = listOf(
                    "daily" to Strings.tr(lang, "يومياً", "Daily"),
                    "weekly" to Strings.tr(lang, "أسبوعياً", "Weekly"),
                    "on_change" to Strings.tr(lang, "مع كل تعديل", "Every Edit"),
                    "off" to Strings.tr(lang, "إيقاف", "Off")
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    modes.forEach { (mKey, lbl) ->
                        val active = state.autoBackupMode == mKey
                        Surface(
                            modifier = Modifier.weight(1f).clickable { onSetAutoMode(mKey) },
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) pal.primarySoft else pal.cardAlt,
                            border = BorderStroke(1.dp, if (active) pal.primary else pal.border)
                        ) {
                            Text(
                                text = lbl,
                                modifier = Modifier.padding(vertical = 9.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) pal.primary else pal.muted
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = Strings.tr(
                        lang,
                        "نسخة يومية واحدة تُحدَّث خلال نفس اليوم • يُحتفظ بآخر $maxKeep نسخ تلقائية فقط ويُحذف الأقدم تلقائياً (النسخ اليدوية لا تُحذف).",
                        "1 daily snapshot updated in place • Keeps latest $maxKeep auto-backups and automatically prunes older ones (manual backups are kept)."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = pal.muted
                )
                Spacer(Modifier.height(8.dp))
                NaqdiSecondaryButton(
                    text = "🧹 ${Strings.tr(lang, "تنظيف النسخ التلقائية القديمة الآن", "Clean Up Old Auto-Backups Now")}",
                    onClick = onPruneOldAutoBackups,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Backup files history
        item {
            Text(
                text = Strings.tr(lang, "النسخ المحفوظة على الجهاز (${backups.size})", "Saved Backups on Device (${backups.size})"),
                style = MaterialTheme.typography.titleMedium,
                color = pal.text
            )
        }

        if (backups.isEmpty()) {
            item {
                NaqdiCard {
                    Text(
                        text = Strings.tr(lang, "لا توجد نسخ احتياطية محفوظة بعد. اضغط \"حفظ نسخة على الجهاز\" لإنشاء أول نسخة.", "No saved backups yet. Tap Save to Device to create one."),
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.muted
                    )
                }
            }
        } else {
            items(backups, key = { it.name }) { entry ->
                NaqdiCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val isAuto = BackupStorageManager.isAutoBackupFileName(entry.name)
                            Text(entry.name, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = pal.text)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                SmallChip(
                                    label = if (isAuto) Strings.tr(lang, "تلقائي", "AUTO") else Strings.tr(lang, "يدوي", "MANUAL"),
                                    bgColor = if (isAuto) pal.cardAlt else pal.primarySoft,
                                    textColor = if (isAuto) pal.muted else pal.primary
                                )
                                SmallChip(
                                    label = entry.source.uppercase(),
                                    bgColor = if (entry.persistent) pal.primarySoft else pal.cardAlt,
                                    textColor = if (entry.persistent) pal.primary else pal.muted
                                )
                                Text(
                                    text = "${formatSize(entry.size)} • ${formatTs(entry.time)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = pal.muted
                                )
                            }
                        }
                        Row {
                            IconButton(onClick = { onRestoreEntry(entry) }) {
                                Icon(Icons.Default.Restore, contentDescription = Strings.restore(lang), tint = pal.primary)
                            }
                            IconButton(onClick = { onShareEntry(entry) }) {
                                Icon(Icons.Default.Share, contentDescription = Strings.share(lang), tint = pal.transfer)
                            }
                            IconButton(onClick = { pendingDelete = entry }) {
                                Icon(Icons.Default.Delete, contentDescription = Strings.delete(lang), tint = pal.danger)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatTs(ms: Long): String {
    if (ms <= 0L) return "-"
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))
}

private fun formatSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    return if (kb < 1024.0) String.format(Locale.US, "%.1f KB", kb)
    else String.format(Locale.US, "%.2f MB", kb / 1024.0)
}
