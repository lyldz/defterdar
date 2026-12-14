package com.example.defterdar.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TransactionIconResolverTest {

    @Test
    fun specificCategoryResolvesDirectly() {
        assertEquals(TransactionIconKind.MARKET, TransactionIconResolver.resolve("Market"))
        assertEquals(TransactionIconKind.BAKERY, TransactionIconResolver.resolve("Fırın & Unlu Mamul"))
        assertEquals(TransactionIconKind.CAFE, TransactionIconResolver.resolve("Kafe & Kahve"))
        assertEquals(TransactionIconKind.FOOD, TransactionIconResolver.resolve("Restoran & Lokanta"))
        assertEquals(TransactionIconKind.PHARMACY, TransactionIconResolver.resolve("Eczane & İlaç"))
        assertEquals(TransactionIconKind.HEALTH, TransactionIconResolver.resolve("Hastane & Muayene"))
        assertEquals(TransactionIconKind.GAS, TransactionIconResolver.resolve("Doğalgaz Faturası"))
        assertEquals(TransactionIconKind.ELECTRICITY, TransactionIconResolver.resolve("Elektrik Faturası"))
        assertEquals(TransactionIconKind.WATER, TransactionIconResolver.resolve("Su Faturası"))
        assertEquals(TransactionIconKind.INTERNET, TransactionIconResolver.resolve("Ev İnterneti"))
        assertEquals(TransactionIconKind.FUEL, TransactionIconResolver.resolve("Akaryakıt (Benzin/Motorin/LPG)"))
        assertEquals(TransactionIconKind.TRANSPORT, TransactionIconResolver.resolve("Şehir İçi Ulaşım & Taksi"))
        assertEquals(TransactionIconKind.CLOTHING, TransactionIconResolver.resolve("Giyim & Ayakkabı"))
        assertEquals(TransactionIconKind.HOME_GOODS, TransactionIconResolver.resolve("Temizlik & Züccaciye"))
        assertEquals(TransactionIconKind.HOME, TransactionIconResolver.resolve("Bina Aidatı"))
        assertEquals(TransactionIconKind.HOME, TransactionIconResolver.resolve("Kira & Konut Kredisi"))
        assertEquals(TransactionIconKind.SUBSCRIPTION, TransactionIconResolver.resolve("Dijital Abonelikler"))
        assertEquals(TransactionIconKind.EDUCATION, TransactionIconResolver.resolve("Kitap, Kırtasiye & Eğitim"))
        assertEquals(TransactionIconKind.CARD, TransactionIconResolver.resolve("Kredi Kartı"))
        assertEquals(TransactionIconKind.DEBT_GOLD, TransactionIconResolver.resolve("Altın Borcu"))
        assertEquals(TransactionIconKind.INCOME, TransactionIconResolver.resolve("Maaş"))
        assertEquals(TransactionIconKind.SHOPPING, TransactionIconResolver.resolve("Elektronik, Telefon & PC"))
    }

    @Test
    fun specificCategoryTakesPrecedenceOverTitle() {
        assertEquals(
            TransactionIconKind.MARKET,
            TransactionIconResolver.resolve(category = "Market", title = "5L Su", merchant = "Süpermarket")
        )
        assertEquals(
            TransactionIconKind.HOME,
            TransactionIconResolver.resolve(category = "Bina Aidatı", title = "Aylık ödeme")
        )
    }

    @Test
    fun genericCategoryFallsBackToTitleAndMerchantKeywords() {
        assertEquals(TransactionIconKind.BAKERY, TransactionIconResolver.resolve("Diğer", title = "Tam buğday ekmeği"))
        assertEquals(TransactionIconKind.BAKERY, TransactionIconResolver.resolve("Genel", title = "Susamlı simit", merchant = "Mahalle Fırını"))
        assertEquals(TransactionIconKind.MARKET, TransactionIconResolver.resolve("Diğer", title = "Haftalık alışveriş", merchant = "Semt Market"))
        assertEquals(TransactionIconKind.CAFE, TransactionIconResolver.resolve("Diğer", title = "Filtre kahve"))
        assertEquals(TransactionIconKind.CAFE, TransactionIconResolver.resolve("Diğer", title = "Demli çay"))
        assertEquals(TransactionIconKind.FOOD, TransactionIconResolver.resolve("Diğer", title = "Öğle yemeği", merchant = "Esnaf Lokantası"))
        assertEquals(TransactionIconKind.PHARMACY, TransactionIconResolver.resolve("Diğer", title = "Serum ve ilaç", merchant = "Merkez Eczanesi"))
        assertEquals(TransactionIconKind.GAS, TransactionIconResolver.resolve("Diğer", title = "Doğalgaz ödemesi"))
        assertEquals(TransactionIconKind.ELECTRICITY, TransactionIconResolver.resolve("Diğer", title = "Elektrik faturası"))
        assertEquals(TransactionIconKind.WATER, TransactionIconResolver.resolve("Diğer", title = "Damacana su"))
        assertEquals(TransactionIconKind.INTERNET, TransactionIconResolver.resolve("Diğer", title = "Fiber internet"))
        assertEquals(TransactionIconKind.INTERNET, TransactionIconResolver.resolve("Diğer", title = "Telefon faturası"))
        assertEquals(TransactionIconKind.FUEL, TransactionIconResolver.resolve("Diğer", title = "Motorin dolum"))
        assertEquals(TransactionIconKind.TRANSPORT, TransactionIconResolver.resolve("Diğer", title = "Metro İstanbulkart yükleme"))
        assertEquals(TransactionIconKind.CLOTHING, TransactionIconResolver.resolve("Diğer", title = "Kışlık mont"))
        assertEquals(TransactionIconKind.HOME_GOODS, TransactionIconResolver.resolve("Diğer", title = "Ev eşyası ve tencere"))
        assertEquals(TransactionIconKind.SUBSCRIPTION, TransactionIconResolver.resolve("Diğer", title = "Aylık bulut abonelik"))
        assertEquals(TransactionIconKind.EDUCATION, TransactionIconResolver.resolve("Diğer", title = "Roman kitap ve defter"))
        assertEquals(TransactionIconKind.HEALTH, TransactionIconResolver.resolve("Diğer", title = "Hastane muayene"))
        assertEquals(TransactionIconKind.HOME, TransactionIconResolver.resolve("Diğer", title = "Apartman aidat"))
        assertEquals(TransactionIconKind.HOME, TransactionIconResolver.resolve("", title = "Ev kirası"))
        assertEquals(TransactionIconKind.CARD, TransactionIconResolver.resolve("Diğer", title = "Kredi kartı ekstresi"))
        assertEquals(TransactionIconKind.DEBT_GOLD, TransactionIconResolver.resolve("Diğer", title = "Elden borç taksiti"))
    }

    @Test
    fun umbrellaCategoriesRefineFromDetailsOrFallbackGracefully() {
        assertEquals(TransactionIconKind.GAS, TransactionIconResolver.resolve("Fatura", title = "Doğalgaz"))
        assertEquals(TransactionIconKind.WATER, TransactionIconResolver.resolve("Fatura", title = "Su faturası"))
        assertEquals(TransactionIconKind.INTERNET, TransactionIconResolver.resolve("Fatura", title = "Mobil hat"))
        assertEquals(TransactionIconKind.ELECTRICITY, TransactionIconResolver.resolve("Fatura", title = "Genel ödeme"))

        assertEquals(TransactionIconKind.CAFE, TransactionIconResolver.resolve("Yeme & İçme", title = "Latte kahve"))
        assertEquals(TransactionIconKind.FOOD, TransactionIconResolver.resolve("Yeme & İçme", title = "Akşam menüsü"))

        assertEquals(TransactionIconKind.PHARMACY, TransactionIconResolver.resolve("Sağlık", title = "Ağrı kesici", merchant = "Eczane"))
        assertEquals(TransactionIconKind.HEALTH, TransactionIconResolver.resolve("Sağlık", title = "Kontrol"))

        assertEquals(TransactionIconKind.FUEL, TransactionIconResolver.resolve("Akaryakıt & Ulaşım", title = "Benzin"))
        assertEquals(TransactionIconKind.TRANSPORT, TransactionIconResolver.resolve("Akaryakıt & Ulaşım", title = "Otopark"))
    }

    @Test
    fun turkishCaseFoldingMatchesDottedAndDotlessI() {
        assertEquals(TransactionIconKind.PHARMACY, TransactionIconResolver.resolve("Diğer", title = "İLAÇ VE SERUM"))
        assertEquals(TransactionIconKind.BAKERY, TransactionIconResolver.resolve("Diğer", title = "SİMİT VE FIRIN EKMEĞİ"))
        assertEquals(TransactionIconKind.INTERNET, TransactionIconResolver.resolve("Diğer", title = "İNTERNET FATURASI"))
        assertEquals(TransactionIconKind.FUEL, TransactionIconResolver.resolve("Diğer", title = "AKARYAKIT İSTASYONU"))
        assertEquals(TransactionIconKind.HEALTH, TransactionIconResolver.resolve("SAĞLIK", title = "MUAYENE"))
        assertEquals(TransactionIconKind.EDUCATION, TransactionIconResolver.resolve("EĞİTİM", title = "KİTAP"))
        assertEquals(TransactionIconKind.CLOTHING, TransactionIconResolver.resolve("GİYİM", title = "AYAKKABI"))
        assertEquals(TransactionIconKind.HOME, TransactionIconResolver.resolve("Diğer", title = "KİRA VE AİDAT"))
        assertEquals(TransactionIconKind.GAS, TransactionIconResolver.resolve("DOĞALGAZ", title = "ISITMA"))
        assertEquals(TransactionIconKind.CAFE, TransactionIconResolver.resolve("Diğer", title = "ÇAY VE KAHVE"))
    }

    @Test
    fun shortWordsDoNotFalseMatchInsideLongerWords() {
        // "su" başka kelimelerin içinde yanlış eşleşmemeli
        for (word in listOf("Sucuk", "Susam", "Süt", "Masum", "Sunum", "Susuz", "Taksit tutarı", "Kapsül")) {
            assertNotEquals(
                "\"$word\" su olarak eşleşmemeli",
                TransactionIconKind.WATER,
                TransactionIconResolver.resolve("Diğer", title = word)
            )
        }
        // "su" bağımsız kelime olduğunda eşleşmeli
        assertEquals(TransactionIconKind.WATER, TransactionIconResolver.resolve("Diğer", title = "Su"))
        assertEquals(TransactionIconKind.WATER, TransactionIconResolver.resolve("Diğer", title = "5L Su"))
        assertEquals(TransactionIconKind.WATER, TransactionIconResolver.resolve("Diğer", title = "İçme suyu"))

        // "çay" çaydanlık içinde kafe olarak eşleşmemeli
        assertEquals(TransactionIconKind.HOME_GOODS, TransactionIconResolver.resolve("Diğer", title = "Çaydanlık"))

        // "kira" kiraz içinde kira olarak eşleşmemeli
        assertEquals(TransactionIconKind.DEFAULT, TransactionIconResolver.resolve("Diğer", title = "Kiraz"))

        // "ev" mevsim/çevre içinde ev olarak eşleşmemeli
        assertEquals(TransactionIconKind.DEFAULT, TransactionIconResolver.resolve("Diğer", title = "Mevsimlik ürün"))
        assertEquals(TransactionIconKind.DEFAULT, TransactionIconResolver.resolve("Diğer", title = "Çevre düzeni"))

        // "diş" dışarıda içinde sağlık olarak eşleşmemeli
        assertEquals(TransactionIconKind.FOOD, TransactionIconResolver.resolve("Dışarıda Yeme & Kafe", title = "Akşam"))

        // "İstanbulkart" ulaşım olmalı, kredi kartı değil
        assertEquals(TransactionIconKind.TRANSPORT, TransactionIconResolver.resolve("Diğer", title = "İstanbulkart"))

        // "taksi" taksit içinde ulaşım olarak eşleşmemeli
        assertEquals(TransactionIconKind.TRANSPORT, TransactionIconResolver.resolve("Diğer", title = "Taksi ücreti"))
        assertEquals(TransactionIconKind.DEBT_GOLD, TransactionIconResolver.resolve("Diğer", title = "Taksit ödemesi"))
    }

    @Test
    fun incomesAndBankDeductionsResolveConsistently() {
        assertEquals(TransactionIconKind.INCOME, TransactionIconResolver.resolve("Maaş", title = "Aylık maaş", isIncome = true))
        assertEquals(TransactionIconKind.INCOME, TransactionIconResolver.resolve("Kira Geliri", title = "Kira geliri", isIncome = true))
        assertEquals(TransactionIconKind.INCOME, TransactionIconResolver.resolve("Diğer", title = "Ek ödeme", isIncome = true))

        assertEquals(TransactionIconKind.CARD, TransactionIconResolver.resolve("Ek Hesap (KMH) Kesintisi / Faizi", title = "KMH", merchant = "Banka"))
        assertEquals(TransactionIconKind.CARD, TransactionIconResolver.resolve("Vergi / Harç / EFT Ücreti", title = "EFT ücreti", merchant = "Banka"))
        assertEquals(TransactionIconKind.CARD, TransactionIconResolver.resolve("Banka Kesintisi / Masraf", title = "Hesap işletim ücreti", merchant = "Banka"))
    }

    @Test
    fun unknownGenericExpenseFallsBackToDefaultNeutral() {
        val kind = TransactionIconResolver.resolve("Diğer", title = "Bilinmeyen harcama", merchant = "Genel")
        assertEquals(TransactionIconKind.DEFAULT, kind)
        assertEquals(BadgeTone.NEUTRAL, kind.tone)
    }
}
