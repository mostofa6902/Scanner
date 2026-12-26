package com.example

import com.example.domain.classifier.SmartContentClassifier
import com.example.domain.model.BarcodeFormatType
import com.example.domain.model.SmartContentType
import com.example.scanner.barcode.ScanDeduplicator
import com.example.scanner.nid.BangladeshNidParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartScanUnitTests {

    @Test
    fun `classify https website url as non-suspicious`() {
        val result = SmartContentClassifier.classify(
            "https://www.bangladesh.gov.bd/services",
            BarcodeFormatType.QR_CODE
        )
        assertEquals(SmartContentType.WEBSITE_URL, result.contentType)
        assertNotNull(result.urlSecurityReport)
        assertFalse(result.urlSecurityReport!!.isSuspicious)
    }

    @Test
    fun `flag suspicious http ip and javascript urls`() {
        val httpIp = SmartContentClassifier.classify(
            "http://192.168.1.10/login.apk",
            BarcodeFormatType.QR_CODE
        )
        assertEquals(SmartContentType.WEBSITE_URL, httpIp.contentType)
        assertTrue(httpIp.urlSecurityReport!!.isSuspicious)
        assertTrue(httpIp.urlSecurityReport.warningReasons.size >= 2)

        val jsPayload = SmartContentClassifier.classify(
            "javascript:alert(1)",
            BarcodeFormatType.QR_CODE
        )
        assertEquals(SmartContentType.WEBSITE_URL, jsPayload.contentType)
        assertTrue(jsPayload.urlSecurityReport!!.isSuspicious)
    }

    @Test
    fun `classify wifi qr payload accurately`() {
        val result = SmartContentClassifier.classify(
            "WIFI:S:Office_5G;T:WPA;P:S3cr3t\\;Pass;H:true;;",
            BarcodeFormatType.QR_CODE
        )
        assertEquals(SmartContentType.WIFI_CONFIG, result.contentType)
        assertEquals("Office_5G", result.wifiDetails?.ssid)
        assertEquals("WPA", result.wifiDetails?.securityType)
        assertEquals("S3cr3t;Pass", result.wifiDetails?.password)
        assertTrue(result.wifiDetails?.isHidden == true)
    }

    @Test
    fun `classify vcard contact payload accurately`() {
        val vcard = """
            BEGIN:VCARD
            VERSION:3.0
            FN:Tariq Rahman
            TEL:+8801711000000
            EMAIL:tariq@example.com
            ORG:Dhaka Tech
            END:VCARD
        """.trimIndent()
        val result = SmartContentClassifier.classify(vcard, BarcodeFormatType.QR_CODE)
        assertEquals(SmartContentType.CONTACT_VCARD, result.contentType)
        assertEquals("Tariq Rahman", result.contactDetails?.name)
        assertEquals("+8801711000000", result.contactDetails?.phone)
        assertEquals("tariq@example.com", result.contactDetails?.email)
    }

    @Test
    fun `classify banglaqr emvco payment payload`() {
        val emv = "00020101021129370016A000000677010111011300880170000005303050540550.005802BD5910bKash Shop6005Dhaka6304ABCD"
        val result = SmartContentClassifier.classify(emv, BarcodeFormatType.QR_CODE)
        assertEquals(SmartContentType.PAYMENT_QR, result.contentType)
        assertEquals("BDT", result.paymentDetails?.currency)
        assertEquals("50.00", result.paymentDetails?.amount)
        assertEquals("bKash Shop", result.paymentDetails?.merchantOrPayee)
    }

    @Test
    fun `classify product barcode ean13 and distinguish 1d tracking from phone`() {
        val ean = SmartContentClassifier.classify("8901058852127", BarcodeFormatType.EAN_13)
        assertEquals(SmartContentType.PRODUCT_BARCODE, ean.contentType)
        assertTrue(ean.productOriginHint?.contains("India") == true)

        val code128Numeric = SmartContentClassifier.classify("123456789012", BarcodeFormatType.CODE_128)
        assertEquals(SmartContentType.PLAIN_TEXT, code128Numeric.contentType)

        val bdPhone = SmartContentClassifier.classify("01711223344", BarcodeFormatType.QR_CODE)
        assertEquals(SmartContentType.PHONE_NUMBER, bdPhone.contentType)
    }

    @Test
    fun `parse bangladesh smart nid ocr text in bengali and english`() {
        val ocrSample = """
            গণপ্রজাতন্ত্রী বাংলাদেশ সরকার
            জাতীয় পরিচয় পত্র
            নাম: তারিকুর রহমান
            Name: TARIQUR RAHMAN
            পিতা: আব্দুল করিম
            মাতা: সালেহা বেগম
            Date of Birth: 14 Aug 1994
            NID No: ৫৬৮১২৩৪৯০১
            ঠিকানা: বাসা ১২, রোড ৫, ধানমন্ডি, ঢাকা-১২০৫
            Blood Group: O+
        """.trimIndent()

        val parsed = BangladeshNidParser.parse(ocrSample)
        assertEquals("TARIQUR RAHMAN", parsed.nameEnglish)
        assertEquals("তারিকুর রহমান", parsed.nameBangla)
        assertEquals("568 123 4901", parsed.nidNumber)
        assertEquals("14 Aug 1994", parsed.dateOfBirth)
        assertEquals("O+", parsed.bloodGroup)
        assertEquals("আব্দুল করিম", parsed.fatherName)
        assertEquals("সালেহা বেগম", parsed.motherName)
        assertTrue(parsed.address.contains("ধানমন্ডি"))
    }

    @Test
    fun `parse smart nid with visarga colons, multiline labels, and ocr digit confusions`() {
        val noisyOcr = """
            Government of the People's Republic of Bangladesh
            NATIONAL ID CARD
            নামঃ
            সাবিনা ইয়াসমিন
            Name
            SABINA EASMIN
            পিতাঃ
            আলী আকবর
            মাতাঃ
            রোকেয়া বেগম
            Date of Birth: O5 Sep 1997
            NID No.
            78O 45l 9S23
            Blood Group: 0+
        """.trimIndent()

        assertTrue(BangladeshNidParser.looksLikeBangladeshNid(noisyOcr))
        val parsed = BangladeshNidParser.parse(noisyOcr)
        assertEquals("SABINA EASMIN", parsed.nameEnglish)
        assertEquals("সাবিনা ইয়াসমিন", parsed.nameBangla)
        assertEquals("780 451 9523", parsed.nidNumber)
        assertEquals("05 Sep 1997", parsed.dateOfBirth)
        assertEquals("O+", parsed.bloodGroup)
        assertEquals("আলী আকবর", parsed.fatherName)
        assertEquals("রোকেয়া বেগম", parsed.motherName)
    }

    @Test
    fun `live nid detector rejects unrelated text`() {
        assertFalse(BangladeshNidParser.looksLikeBangladeshNid("Receipt #42\nCoffee 150 BDT\nThank you"))
    }

    @Test
    fun `deduplicator blocks rapid duplicates within cooldown`() {
        val dedup = ScanDeduplicator(cooldownMillis = 2000L)
        assertTrue(dedup.shouldEmit("QR_CODE:hello", now = 1000L))
        assertFalse(dedup.shouldEmit("QR_CODE:hello", now = 2500L))
        assertTrue(dedup.shouldEmit("QR_CODE:hello", now = 3500L))
    }

    @Test
    fun `parse smart nid back side td1 mrz and address`() {
        val backOcr = """
            ঠিকানা: বাসা/হোল্ডিং: ১৪, গ্রাম/রাস্তা: মিরপুর ১০, ডাকঘর: মিরপুর-১২১৬, ঢাকা
            Blood Group: B+ Place of Birth: DHAKA
            Issue Date: 12 Jan 2020
            I<BGD568123490<1<<<<<<<<<<<<<<
            9408145M3001012BGD<<<<<<<<<<<8
            RAHMAN<<TARIQUR<<<<<<<<<<<<<<<
        """.trimIndent()

        assertTrue(BangladeshNidParser.looksLikeBangladeshNid(backOcr))
        val parsed = BangladeshNidParser.parse(backOcr)
        assertEquals("568 123 4901", parsed.nidNumber)
        assertEquals("14 Aug 1994", parsed.dateOfBirth)
        assertEquals("TARIQUR RAHMAN", parsed.nameEnglish)
        assertEquals("B+", parsed.bloodGroup)
        assertTrue(parsed.address.contains("মিরপুর"))
        assertEquals("Smart NID Card (Back)", parsed.cardTypeHint)
    }

    @Test
    fun `parse legacy pdf417 xml payload stripping binary fp and ds tags`() {
        val xmlPayload = "<pin>19902692512000123</pin><name>MD KAMRUL HASAN</name><DOB>1990-05-12</DOB><FP>RAWBINARYGARBAGE123</FP><ds>SIGNBYTES</ds>"
        assertTrue(BangladeshNidParser.looksLikeBangladeshNid("", xmlPayload))

        val classified = SmartContentClassifier.classify(xmlPayload, BarcodeFormatType.PDF417)
        assertEquals(SmartContentType.NID_SMART_CARD, classified.contentType)
        assertEquals("19902692512000123", classified.nidData?.nidNumber)
        assertEquals("MD KAMRUL HASAN", classified.nidData?.nameEnglish)
        assertEquals("12 May 1990", classified.nidData?.dateOfBirth)
    }

    @Test
    fun `parse standalone blood group followed by space or newline`() {
        val text = "Name: ARIF HOSSAIN\nB+ \nDate of Birth: 03Mar1996\nNID No. 123 456 7890"
        val parsed = BangladeshNidParser.parse(text)
        assertEquals("B+", parsed.bloodGroup)
        assertEquals("03 Mar 1996", parsed.dateOfBirth)
        assertEquals("123 456 7890", parsed.nidNumber)
    }

    @Test
    fun `parent name lines do not overwrite cardholder name and noised mrz parses`() {
        val ocr = """
            পিতার নাম: মোঃ করিম উদ্দিন
            মাতার নাম: ফাতেমা বেগম
            Father's Name: MD KARIM UDDIN
            Mother's Name: FATEMA BEGUM
            1<8GD234567890<1<<<<<<<<<<<<<<
            9201053M3001012BGD<<<<<<<<<<<8
            ISLAM<<RAFIQUL<<<<<<<<<<<<<<<<
        """.trimIndent()
        val parsed = BangladeshNidParser.parse(ocr)
        assertEquals("", parsed.nameBangla)
        assertEquals("RAFIQUL ISLAM", parsed.nameEnglish)
        assertEquals("234 567 8901", parsed.nidNumber)
        assertEquals("05 Jan 1992", parsed.dateOfBirth)
        assertEquals("মোঃ করিম উদ্দিন", parsed.fatherName)
        assertEquals("ফাতেমা বেগম", parsed.motherName)
    }

    @Test
    fun `sanitizeReadableBarcode hides binary fp and ds blobs while preserving readable nid tags`() {
        val raw = "<pin>19953214567890123</pin><name>MD MOSTOFA</name><DOB>1995-03-10</DOB><FP>%%%BINARY\u0003NOISE%%%</FP><ds>SIG\u0004DATA</ds>"
        val clean = BangladeshNidParser.sanitizeReadableBarcode(raw)
        assertTrue(clean.contains("<pin>19953214567890123</pin>"))
        assertTrue(clean.contains("<name>MD MOSTOFA</name>"))
        assertTrue(clean.contains("[binary omitted]"))
        assertTrue(clean.contains("[signature omitted]"))
        assertTrue(!clean.contains("%%%BINARY"))
        assertTrue(!clean.contains("SIG"))
    }

    @Test
    fun `classify pipe delimited keyed nid pdf417 payload`() {
        val payload = "PIN:19982612345678901|NM:HASAN MAHMUD|DB:1998-07-21|BG:A+"
        val classified = SmartContentClassifier.classify(payload, BarcodeFormatType.PDF417)
        assertEquals(SmartContentType.NID_SMART_CARD, classified.contentType)
        assertEquals("19982612345678901", classified.nidData?.nidNumber)
        assertEquals("HASAN MAHMUD", classified.nidData?.nameEnglish)
        assertEquals("21 Jul 1998", classified.nidData?.dateOfBirth)
        assertEquals("A+", classified.nidData?.bloodGroup)
    }
}
