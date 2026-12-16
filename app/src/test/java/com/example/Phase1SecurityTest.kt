package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.JsonBackupCodec
import com.example.data.NaqdiAppState
import com.example.platform.ExportManager
import com.example.security.PinSecurity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Phase1SecurityTest {

    @Test
    fun pinHashing_usesSaltedPbkdf2AndVerifiesCorrectly() {
        val h1 = PinSecurity.hashPin("2580")
        val h2 = PinSecurity.hashPin("2580")

        assertTrue("Expected pbkdf2_sha256 hash format", PinSecurity.isHashed(h1))
        assertFalse("Hash must not contain plaintext PIN", h1.contains("2580"))
        assertNotEquals("Same PIN must produce distinct salted hashes", h1, h2)

        assertTrue(PinSecurity.verifyPin("2580", h1))
        assertTrue(PinSecurity.verifyPin("2580", h2))
        assertFalse(PinSecurity.verifyPin("2581", h1))
        assertFalse(PinSecurity.verifyPin("", h1))
    }

    @Test
    fun pinVerification_supportsLegacyPlaintextAndTransparentUpgrade() {
        assertFalse(PinSecurity.isHashed("4321"))
        assertTrue(PinSecurity.verifyPin("4321", "4321"))
        assertFalse(PinSecurity.verifyPin("1234", "4321"))

        val upgraded = PinSecurity.upgradeIfLegacy("4321")
        assertTrue(PinSecurity.isHashed(upgraded))
        assertTrue(PinSecurity.verifyPin("4321", upgraded))
        assertEquals("Already hashed PIN must stay unchanged", upgraded, PinSecurity.upgradeIfLegacy(upgraded))
    }

    @Test
    fun jsonBackup_neverExportsOrImportsPin() {
        val hashed = PinSecurity.hashPin("987654")
        val state = NaqdiAppState(pin = hashed)
        val exportedJson = JsonBackupCodec.toJson(state)
        val parsedObj = JSONObject(exportedJson)

        assertEquals("Exported JSON must strip PIN", "", parsedObj.optString("pin", "UNEXPECTED"))
        assertFalse("Exported JSON must not leak PIN hash", exportedJson.contains(hashed))

        // Attempt to inject a PIN via imported JSON
        parsedObj.put("pin", "1111")
        val preview = JsonBackupCodec.parseAndSanitizeJson(parsedObj.toString()).getOrThrow()
        assertEquals("Imported backup must ignore untrusted PIN field", "", preview.state.pin)
    }

    @Test
    fun spreadsheetExport_neutralizesFormulaInjectionAndEscapesXml() {
        assertEquals("'=CMD|' /C calc'!A0", ExportManager.sanitizeSpreadsheetFormula("=CMD|' /C calc'!A0"))
        assertEquals("'+1+1", ExportManager.sanitizeSpreadsheetFormula("+1+1"))
        assertEquals("'-2+3", ExportManager.sanitizeSpreadsheetFormula("-2+3"))
        assertEquals("'@SUM(A1:A2)", ExportManager.sanitizeSpreadsheetFormula("@SUM(A1:A2)"))
        assertEquals("'  =HYPERLINK(\"http://evil\")", ExportManager.sanitizeSpreadsheetFormula("  =HYPERLINK(\"http://evil\")"))
        assertEquals("فاتورة كهرباء 250", ExportManager.sanitizeSpreadsheetFormula("فاتورة كهرباء 250"))

        val maliciousXml = "=1+1 & <tag attr=\"x\" 'y'>\u0000\u0007OK"
        val escaped = ExportManager.escapeExcelXml(maliciousXml)
        assertTrue("Formula prefix must be neutralized", escaped.startsWith("&apos;="))
        assertFalse("Illegal XML control chars must be stripped", escaped.contains('\u0000') || escaped.contains('\u0007'))
        assertTrue(escaped.contains("&amp;"))
        assertTrue(escaped.contains("&lt;tag attr=&quot;x&quot; &apos;y&apos;&gt;OK"))
    }

    @Test
    fun pinLockStatusAndBruteForceLockout_workForPinOnlyUsers() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        SmsLocalStore.setBiometricEnabled(ctx, false)
        SmsLocalStore.setPinEnabled(ctx, true)
        assertTrue("PIN-only user must report lock enabled for background re-lock", SmsLocalStore.isAnyLockEnabled(ctx))

        SmsLocalStore.resetPinFailures(ctx)
        val baseNow = 1_700_000_000_000L
        repeat(4) {
            val (_, until) = SmsLocalStore.recordPinFailure(ctx, baseNow)
            assertEquals(0L, until)
        }
        val (attempts5, until5) = SmsLocalStore.recordPinFailure(ctx, baseNow)
        assertEquals(5, attempts5)
        assertEquals(baseNow + 30_000L, until5)

        SmsLocalStore.resetPinFailures(ctx)
        assertEquals(0, SmsLocalStore.getPinFailedAttempts(ctx))
        assertEquals(0L, SmsLocalStore.getPinLockoutUntilMs(ctx))
    }
}
