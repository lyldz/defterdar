package com.example.defterdar

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.defterdar.data.LedgerSnapshot
import com.example.defterdar.data.ParsedReceiptResult
import com.example.defterdar.ui.screens.add.AddSheetDraft
import com.example.defterdar.ui.screens.add.ReceiptScannerSection
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReceiptScannerTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun emptyReceiptAllowsAddingAndReplacingTheLastItem() {
        val draft = AddSheetDraft().apply {
            parsedResult = ParsedReceiptResult("", "Market", emptyList(), 0.0, imageFilename = "receipt.jpg")
            parseError = "Fişten otomatik ürün satırı ayıklanamadı."
        }
        rule.setContent {
            val scope = rememberCoroutineScope()
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ReceiptScannerSection(LedgerSnapshot(), draft, scope, {}, {})
            }
        }

        rule.onNodeWithText("Tüm Kalemleri Kaydet (0)").performScrollTo().assertIsNotEnabled()
        addItem("Süt", "25")
        rule.onNodeWithText("Süt").performScrollTo().assertExists()
        rule.onNodeWithText("Tüm Kalemleri Kaydet (1)").performScrollTo().assertIsEnabled()

        rule.onNodeWithContentDescription("Satırı Sil").performScrollTo().performClick()
        rule.onNodeWithText("Tüm Kalemleri Kaydet (0)").performScrollTo().assertIsNotEnabled()
        addItem("Ekmek", "10")
        rule.onNodeWithText("Ekmek").performScrollTo().assertExists()
        rule.onNodeWithText("Tüm Kalemleri Kaydet (1)").performScrollTo().assertIsEnabled()
    }

    private fun addItem(name: String, price: String) {
        rule.onNodeWithText("+ Eksik Satır Ekle").performScrollTo().performClick()
        rule.onNodeWithText("Ürün Adı").performTextInput(name)
        rule.onNodeWithText("Tutar (TRY)").performTextInput(price)
        rule.onNodeWithText("Ekle").performClick()
    }
}
