package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.SmsOriginValidator
import com.example.data.AccountModel
import com.example.data.DebtModel
import com.example.data.FinanceCalculator
import com.example.data.JsonImportPreview
import com.example.ui.i18n.Strings
import com.example.ui.theme.LocalNaqdiPalette

@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    danger: Boolean = false,
    lang: String,
    confirmLabel: String? = null,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val pal = LocalNaqdiPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = pal.card,
        title = { Text(title, color = if (danger) pal.danger else pal.text, fontWeight = FontWeight.Bold) },
        text = { Text(message, color = pal.text) },
        confirmButton = {
            NaqdiPrimaryButton(
                text = confirmLabel ?: Strings.confirm(lang),
                containerColor = if (danger) pal.danger else pal.primary,
                onClick = onConfirm
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(Strings.cancel(lang), color = pal.muted)
            }
        }
    )
}

@Composable
fun JsonRestorePreviewDialog(
    preview: JsonImportPreview,
    fileName: String,
    lang: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    val pal = LocalNaqdiPalette.current
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = pal.card,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = Strings.tr(lang, "معاينة النسخة الاحتياطية (JSON)", "Backup Import Preview"),
                    fontWeight = FontWeight.Bold,
                    color = pal.text
                )
                SmallChip(
                    label = "Schema v${preview.schemaVersionOriginal} • $fileName",
                    bgColor = pal.primarySoft,
                    textColor = pal.primary
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                NaqdiCard(backgroundColor = pal.cardAlt) {
                    PreviewRow(
                        label = Strings.tr(lang, "الحسابات", "Accounts"),
                        value = "${preview.totalAccounts} (${preview.activeAccounts} ${Strings.tr(lang, "نشط", "active")} / ${preview.archivedAccounts} ${Strings.tr(lang, "مؤرشف", "arch")} / ${preview.deletedAccounts} ${Strings.tr(lang, "محذوف", "bin")})"
                    )
                    PreviewRow(Strings.tr(lang, "المعاملات", "Transactions"), preview.totalTransactions.toString())
                    PreviewRow(Strings.tr(lang, "الديون", "Debts"), preview.totalDebts.toString())
                    PreviewRow(Strings.tr(lang, "أهداف الادخار", "Savings Goals"), preview.totalGoals.toString())
                    PreviewRow(Strings.tr(lang, "العملاء", "Customers"), preview.totalCustomers.toString())
                    PreviewRow(Strings.tr(lang, "المرفقات", "Attachments"), preview.totalAttachments.toString())
                    if (preview.mtAccountsCount > 0 || preview.mtTxCount > 0) {
                        PreviewRow(
                            Strings.tr(lang, "حسابات المتتبع البنكي", "Bank Tracker Accounts"),
                            "${preview.mtAccountsCount} (${preview.mtTxCount} ${Strings.tr(lang, "حركة", "entries")})"
                        )
                    }
                    if (preview.upgradedLegacyTransfers > 0) {
                        PreviewRow(
                            Strings.tr(lang, "تحويلات قديمة تمت ترقيتها", "Upgraded legacy transfers"),
                            preview.upgradedLegacyTransfers.toString()
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = pal.warningSoft,
                    border = BorderStroke(1.dp, pal.warning.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = Strings.tr(
                            lang,
                            "تنبيه: سيستبدل الاستيراد بيانات التطبيق الحالية بهذه النسخة بالكامل مع الحفاظ على جميع الفئات والمرفقات والأرصدة.",
                            "Warning: Restoring will replace your current in-app data with this backup snapshot cleanly."
                        ),
                        modifier = Modifier.padding(10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.text
                    )
                }
            }
        },
        confirmButton = {
            NaqdiPrimaryButton(
                text = Strings.tr(lang, "تأكيد الاستيراد", "Restore Now"),
                onClick = onConfirm
            )
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(Strings.cancel(lang), color = pal.muted)
            }
        }
    )
}

@Composable
private fun PreviewRow(label: String, value: String) {
    val pal = LocalNaqdiPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = pal.muted)
        Text(value, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold), color = pal.text)
    }
}

@Composable
fun ReconcileDialog(
    accountName: String,
    currentLedgerBal: Double,
    lang: String,
    onConfirm: (Double) -> Unit,
    onDismiss: () -> Unit
) {
    val pal = LocalNaqdiPalette.current
    var amountStr by remember { mutableStateOf(currentLedgerBal.toString()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = pal.card,
        title = { Text(Strings.tr(lang, "تسوية رصيد: $accountName", "Reconcile: $accountName"), fontWeight = FontWeight.Bold, color = pal.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = Strings.tr(
                        lang,
                        "الرصيد المحسوب حالياً: ${FinanceCalculator.moneyFormat(currentLedgerBal)} ج.م\nأدخل الرصيد الفعلي الحالي في يدك أو البنك:",
                        "Current ledger balance: ${FinanceCalculator.moneyFormat(currentLedgerBal)} EGP\nEnter your actual current balance:"
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = pal.muted
                )
                OutlinedTextField(
                    value = amountStr,
                    onValueChange = { amountStr = it },
                    label = { Text(Strings.tr(lang, "الرصيد الفعلي", "Actual balance")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            NaqdiPrimaryButton(
                text = Strings.tr(lang, "تسوية الرصيد", "Apply Reconciliation"),
                onClick = {
                    val v = com.example.data.MiniCalcEvaluator.normalize(amountStr).toDoubleOrNull()
                    if (v != null && v.isFinite()) {
                        onConfirm(v)
                    }
                }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(Strings.cancel(lang), color = pal.muted) }
        }
    )
}

@Composable
fun AccountFormDialog(
    editingAccount: AccountModel?,
    banks: List<SmsOriginValidator.BankRecord>,
    lang: String,
    onSave: (
        editingId: String?,
        name: String,
        accountType: String,
        bankId: String?,
        last4: String,
        smsSyncEnabled: Boolean,
        autoReconcile: Boolean,
        openingBalance: Double
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val pal = LocalNaqdiPalette.current
    var name by remember(editingAccount) { mutableStateOf(editingAccount?.name ?: "") }
    var accountType by remember(editingAccount) { mutableStateOf(editingAccount?.accountType ?: "manual") }
    var selectedBankId by remember(editingAccount, banks) {
        mutableStateOf(editingAccount?.bankId ?: banks.firstOrNull()?.id)
    }
    var last4 by remember(editingAccount) { mutableStateOf(editingAccount?.last4 ?: "") }
    var smsSync by remember(editingAccount) { mutableStateOf(editingAccount?.smsSyncEnabled ?: true) }
    var autoRec by remember(editingAccount) { mutableStateOf(editingAccount?.autoReconcile ?: true) }
    var openingBal by remember(editingAccount) { mutableStateOf("") }
    var bankMenuOpen by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = pal.card,
        title = {
            Text(
                text = if (editingAccount != null) Strings.tr(lang, "تعديل الحساب", "Edit Account") else Strings.tr(lang, "حساب / محفظة جديدة", "New Account / Wallet"),
                fontWeight = FontWeight.Bold,
                color = pal.text
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(Strings.tr(lang, "اسم الحساب (مثلاً: كاش، بنك مصر)", "Account Name")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "manual" to Strings.tr(lang, "يدوي / نقدي", "Manual / Cash"),
                        "bank_wallet" to Strings.tr(lang, "بنكي / محفظة SMS", "Bank / SMS Wallet")
                    ).forEach { (typeKey, lbl) ->
                        val active = accountType == typeKey
                        Surface(
                            modifier = Modifier.weight(1f).clickable { accountType = typeKey },
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) pal.primarySoft else pal.cardAlt,
                            border = BorderStroke(1.dp, if (active) pal.primary else pal.border)
                        ) {
                            Text(
                                text = lbl,
                                modifier = Modifier.padding(10.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) pal.primary else pal.muted
                            )
                        }
                    }
                }

                if (accountType == "bank_wallet") {
                    val curBank = banks.firstOrNull { it.id == selectedBankId } ?: banks.firstOrNull()
                    Column {
                        Surface(
                            modifier = Modifier.fillMaxWidth().clickable { bankMenuOpen = true },
                            shape = RoundedCornerShape(10.dp),
                            color = pal.cardAlt,
                            border = BorderStroke(1.dp, pal.border)
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${Strings.tr(lang, "البنك / المحفظة", "Bank")}: ${curBank?.name ?: "-"}",
                                    color = pal.text
                                )
                                Text("▾", color = pal.muted)
                            }
                        }
                        DropdownMenu(expanded = bankMenuOpen, onDismissRequest = { bankMenuOpen = false }) {
                            banks.forEach { b ->
                                DropdownMenuItem(
                                    text = { Text("${b.name} (${b.canonicalSender})") },
                                    onClick = {
                                        selectedBankId = b.id
                                        if (name.isBlank()) name = b.name
                                        bankMenuOpen = false
                                    }
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = last4,
                        onValueChange = { raw ->
                            val digits = com.example.data.MiniCalcEvaluator.normalize(raw).filter { ch -> ch in '0'..'9' }
                            if (digits.length <= 4) last4 = digits
                        },
                        label = { Text(Strings.tr(lang, "آخر 4 أرقام للبطاقة/الحساب (اختياري)", "Last 4 digits (optional)")) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(Strings.tr(lang, "تسجيل رسائل SMS تلقائياً", "Auto-read Bank SMS"), color = pal.text, style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = smsSync, onCheckedChange = { smsSync = it })
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(Strings.tr(lang, "تسوية فرق الرصيد تلقائياً", "Auto-reconcile balance"), color = pal.text, style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = autoRec, onCheckedChange = { autoRec = it })
                    }
                }

                if (editingAccount == null) {
                    OutlinedTextField(
                        value = openingBal,
                        onValueChange = { openingBal = it },
                        label = { Text(Strings.tr(lang, "الرصيد الافتتاحي (اختياري)", "Opening Balance (optional)")) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            NaqdiPrimaryButton(
                text = Strings.save(lang),
                onClick = {
                    if (name.isNotBlank()) {
                        onSave(
                            editingAccount?.id,
                            name,
                            accountType,
                            selectedBankId,
                            last4,
                            smsSync,
                            autoRec,
                            com.example.data.MiniCalcEvaluator.normalize(openingBal).toDoubleOrNull() ?: 0.0
                        )
                    }
                }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(Strings.cancel(lang), color = pal.muted) }
        }
    )
}

@Composable
fun SmsDisclosureDialog(
    lang: String,
    onAccept: () -> Unit,
    onDismiss: () -> Unit
) {
    val pal = LocalNaqdiPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = pal.card,
        title = { Text(Strings.tr(lang, "خصوصية وأذونات رسائل البنك", "Bank SMS Privacy Disclosure"), fontWeight = FontWeight.Bold, color = pal.text) },
        text = {
            Text(
                text = Strings.tr(
                    lang,
                    "يطلب تطبيق نقدي إذن استقبال الرسائل (RECEIVE_SMS) فقط لقراءة إشعارات البنوك والمحافظ لحظة وصولها محلياً على جهازك.\n\n• لا يقرأ التطبيق رسائلك القديمة (بدون READ_SMS).\n• لا يرفع التطبيق أي نصوص رسائل إلى الإنترنت أو أي خادم خارجي.\n• تتم المعالجة بالكامل محلياً داخل هاتفك.",
                    "Naqdi requests RECEIVE_SMS strictly to detect incoming bank/wallet alerts locally on your device.\n\n• We never read your old SMS inbox (no READ_SMS).\n• Zero SMS content leaves your device or is uploaded to any server.\n• All parsing runs 100% offline."
                ),
                color = pal.text,
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = {
            NaqdiPrimaryButton(
                text = Strings.tr(lang, "موافق — منح الإذن", "Agree & Grant Permission"),
                onClick = onAccept
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(Strings.cancel(lang), color = pal.muted) }
        }
    )
}

@Composable
fun RawSmsPreviewDialog(
    rawBody: String,
    lang: String,
    onDismiss: () -> Unit
) {
    val pal = LocalNaqdiPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = pal.card,
        title = { Text(Strings.tr(lang, "نص الرسالة الأصلي", "Original SMS Text"), fontWeight = FontWeight.Bold, color = pal.text) },
        text = {
            Text(
                text = rawBody.ifBlank { Strings.tr(lang, "النص غير متاح محلياً", "Raw SMS text is not retained") },
                color = pal.text,
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = {
            NaqdiPrimaryButton(text = Strings.close(lang), onClick = onDismiss)
        }
    )
}

@Composable
fun ManageBanksDialog(
    banks: List<SmsOriginValidator.BankRecord>,
    lang: String,
    onSaveBank: (id: String?, name: String, sendersCsv: String, currency: String) -> Unit,
    onDeleteBank: (id: String) -> Unit,
    onAddPresetBank: (SmsOriginValidator.BankPreset) -> Unit = {},
    onDismiss: () -> Unit
) {
    val pal = LocalNaqdiPalette.current
    var editingId by remember { mutableStateOf<String?>(null) }
    var bankName by remember { mutableStateOf("") }
    var sendersCsv by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf("EGP") }
    val unaddedPresets = remember(banks) {
        SmsOriginValidator.EGYPTIAN_FINANCIAL_PRESETS.filter { p ->
            banks.none { it.id.equals(p.id, ignoreCase = true) }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = pal.card,
        title = { Text(Strings.tr(lang, "إدارة البنوك والمحافظ والمرسلين", "Manage Egyptian Banks & Senders"), fontWeight = FontWeight.Bold, color = pal.text) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (unaddedPresets.isNotEmpty()) {
                    Text(
                        text = Strings.tr(lang, "إضافة سريعة للبنوك والمحافظ المصرية:", "Quick-Add Egyptian Banks & Wallets:"),
                        style = MaterialTheme.typography.labelMedium,
                        color = pal.primary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        unaddedPresets.forEach { preset ->
                            Surface(
                                modifier = Modifier.clickable { onAddPresetBank(preset) },
                                shape = RoundedCornerShape(10.dp),
                                color = pal.primarySoft,
                                border = BorderStroke(1.dp, pal.primary)
                            ) {
                                Text(
                                    text = "+ ${if (lang == "en") preset.nameEn else preset.nameAr}",
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = pal.primary
                                )
                            }
                        }
                    }
                }

                banks.forEach { b ->
                    val kwCount = b.extraKeywords.credit.size + b.extraKeywords.debit.size + b.extraKeywords.transfer.size + b.extraKeywords.payment.size
                    NaqdiCard(backgroundColor = pal.cardAlt) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(b.name, fontWeight = FontWeight.Bold, color = pal.text)
                                Text(
                                    text = "${b.boundSenders.joinToString(", ")} • ${if (b.trusted) Strings.tr(lang, "موثوق", "Trusted") else "${b.confirmedCount}/5"}" +
                                        if (kwCount > 0) " • $kwCount ${Strings.tr(lang, "كلمات مدرّبة", "trained kw")}" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = pal.muted
                                )
                            }
                            Row {
                                TextButton(onClick = {
                                    editingId = b.id
                                    bankName = b.name
                                    sendersCsv = b.boundSenders.joinToString(", ")
                                    currency = b.currency
                                }) {
                                    Text(Strings.edit(lang), color = pal.primary)
                                }
                                if (!b.builtIn) {
                                    IconButton(onClick = { onDeleteBank(b.id) }) {
                                        Icon(Icons.Default.Delete, contentDescription = null, tint = pal.danger)
                                    }
                                }
                            }
                        }
                    }
                }

                NaqdiCard {
                    Text(
                        text = if (editingId != null) Strings.tr(lang, "تعديل البنك", "Edit Bank") else Strings.tr(lang, "إضافة بنك جديد", "Add Custom Bank"),
                        style = MaterialTheme.typography.titleMedium,
                        color = pal.text
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = bankName,
                        onValueChange = { bankName = it },
                        label = { Text(Strings.tr(lang, "اسم البنك", "Bank Name")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = sendersCsv,
                        onValueChange = { sendersCsv = it },
                        label = { Text(Strings.tr(lang, "أسماء المرسلين (مفصولة بفاصلة)", "Sender IDs (comma-separated)")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (editingId != null) {
                            NaqdiSecondaryButton(
                                text = Strings.cancel(lang),
                                onClick = {
                                    editingId = null
                                    bankName = ""
                                    sendersCsv = ""
                                    currency = "EGP"
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        NaqdiPrimaryButton(
                            text = if (editingId != null) Strings.save(lang) else Strings.tr(lang, "إضافة البنك", "Add Bank"),
                            modifier = Modifier.weight(1.4f),
                            onClick = {
                                if (bankName.isNotBlank()) {
                                    onSaveBank(editingId, bankName, sendersCsv, currency)
                                    editingId = null
                                    bankName = ""
                                    sendersCsv = ""
                                    currency = "EGP"
                                }
                            }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(Strings.close(lang), color = pal.primary) }
        }
    )
}

@Composable
fun DebtFormDialog(
    editing: DebtModel?,
    lang: String,
    onSave: (id: String?, type: String, who: String, amount: Double, paid: Double, due: String, rem: Boolean, note: String) -> Unit,
    onDismiss: () -> Unit
) {
    val pal = LocalNaqdiPalette.current
    var type by remember(editing) { mutableStateOf(editing?.type ?: "on") }
    var who by remember(editing) { mutableStateOf(editing?.who ?: "") }
    var amount by remember(editing) { mutableStateOf(editing?.amount?.takeIf { it > 0 }?.toString() ?: "") }
    var paid by remember(editing) { mutableStateOf(editing?.paid?.takeIf { it > 0 }?.toString() ?: "0") }
    var due by remember(editing) { mutableStateOf(editing?.due ?: FinanceCalculator.todayIso()) }
    var rem by remember(editing) { mutableStateOf(editing?.rem ?: false) }
    var note by remember(editing) { mutableStateOf(editing?.note ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = pal.card,
        title = {
            Text(
                text = if (editing != null) Strings.tr(lang, "تعديل الدين", "Edit Debt") else Strings.tr(lang, "تسجيل دين جديد", "New Debt"),
                fontWeight = FontWeight.Bold,
                color = pal.text
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "on" to Strings.tr(lang, "عليّ (التزام)", "Owed by me"),
                        "for" to Strings.tr(lang, "لي (مستحق)", "Owed to me")
                    ).forEach { (k, lbl) ->
                        val active = type == k
                        Surface(
                            modifier = Modifier.weight(1f).clickable { type = k },
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) (if (k == "on") pal.dangerSoft else pal.primarySoft) else pal.cardAlt,
                            border = BorderStroke(1.dp, if (active) (if (k == "on") pal.danger else pal.primary) else pal.border)
                        ) {
                            Text(
                                text = lbl,
                                modifier = Modifier.padding(10.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) (if (k == "on") pal.danger else pal.primary) else pal.muted
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = who,
                    onValueChange = { who = it },
                    label = { Text(Strings.tr(lang, "اسم الشخص / الجهة", "Person / Party")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it },
                    label = { Text(Strings.amountLabel(lang)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = paid,
                    onValueChange = { paid = it },
                    label = { Text(Strings.tr(lang, "المدفوع حتى الآن", "Paid so far")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = due,
                    onValueChange = { due = it },
                    label = { Text(Strings.tr(lang, "تاريخ الاستحقاق (YYYY-MM-DD)", "Due date")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = rem, onCheckedChange = { rem = it })
                    Text(Strings.tr(lang, "تذكير عند الاستحقاق", "Reminder notification"), color = pal.text)
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(Strings.noteLabel(lang)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            NaqdiPrimaryButton(
                text = Strings.save(lang),
                onClick = {
                    val amt = com.example.data.MiniCalcEvaluator.normalize(amount).toDoubleOrNull() ?: 0.0
                    val pd = com.example.data.MiniCalcEvaluator.normalize(paid).toDoubleOrNull() ?: 0.0
                    if (who.isNotBlank() && amt > 0.0) {
                        onSave(editing?.id, type, who, amt, pd, com.example.data.MiniCalcEvaluator.normalize(due), rem, note)
                        onDismiss()
                    }
                }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(Strings.cancel(lang), color = pal.muted) }
        }
    )
}
