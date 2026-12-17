package com.example.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class BarcodeFormatType(val displayName: String, val is2D: Boolean) {
    QR_CODE("QR Code", true),
    EAN_13("EAN-13", false),
    EAN_8("EAN-8", false),
    UPC_A("UPC-A", false),
    UPC_E("UPC-E", false),
    CODE_128("Code 128", false),
    CODE_39("Code 39", false),
    CODE_93("Code 93", false),
    ITF("ITF", false),
    CODABAR("Codabar", false),
    PDF417("PDF417", true),
    DATA_MATRIX("Data Matrix", true),
    AZTEC("Aztec", true),
    NID_OCR("NID OCR", true),
    UNKNOWN("Barcode", false)
}

@Serializable
enum class SmartContentType(val displayName: String, val displayNameBn: String) {
    WEBSITE_URL("Website URL", "ওয়েবসাইট লিংক"),
    PHONE_NUMBER("Phone Number", "ফোন নম্বর"),
    EMAIL_ADDRESS("Email Address", "ইমেইল"),
    WIFI_CONFIG("Wi-Fi Network", "ওয়াই-ফাই"),
    CONTACT_VCARD("Contact Card", "কন্টাক্ট কার্ড"),
    SMS_MESSAGE("SMS Message", "এসএমএস"),
    PRODUCT_BARCODE("Product Barcode", "পণ্যের বারকোড"),
    NID_SMART_CARD("BD NID / Smart Card", "বাংলাদেশ এনআইডি"),
    PAYMENT_QR("Payment QR", "পেমেন্ট QR"),
    PLAIN_TEXT("Plain Text", "সাধারণ টেক্সট")
}

@Serializable
data class WifiDetails(
    val ssid: String,
    val securityType: String,
    val password: String,
    val isHidden: Boolean = false
)

@Serializable
data class ContactDetails(
    val name: String = "",
    val phone: String = "",
    val email: String = "",
    val organization: String = "",
    val address: String = ""
)

@Serializable
data class SmsDetails(
    val phoneNumber: String,
    val message: String
)

@Serializable
data class EmailDetails(
    val address: String,
    val subject: String = "",
    val body: String = ""
)

@Serializable
data class PaymentDetails(
    val providerHint: String,
    val merchantOrPayee: String = "",
    val amount: String = "",
    val currency: String = "",
    val rawPayload: String
)

@Serializable
data class UrlSecurityReport(
    val normalizedUrl: String,
    val isSuspicious: Boolean,
    val warningReasons: List<String> = emptyList()
)

@Serializable
data class BangladeshNidData(
    val nameEnglish: String = "",
    val nameBangla: String = "",
    val nidNumber: String = "",
    val dateOfBirth: String = "",
    val bloodGroup: String = "",
    val fatherName: String = "",
    val motherName: String = "",
    val address: String = "",
    val rawOcrText: String = "",
    val rawBarcodeText: String = "",
    val barcodeFormat: String = "",
    val cardTypeHint: String = ""
) {
    fun recognizedFieldCount(): Int {
        return listOf(
            nameEnglish,
            nameBangla,
            nidNumber,
            dateOfBirth,
            bloodGroup,
            fatherName,
            motherName,
            address
        ).count { it.isNotBlank() }
    }

    fun toSummaryString(): String = buildString {
        if (nameEnglish.isNotBlank()) appendLine("Name (EN): $nameEnglish")
        if (nameBangla.isNotBlank()) appendLine("Name (BN): $nameBangla")
        if (nidNumber.isNotBlank()) appendLine("NID No: $nidNumber")
        if (dateOfBirth.isNotBlank()) appendLine("Date of Birth: $dateOfBirth")
        if (bloodGroup.isNotBlank()) appendLine("Blood Group: $bloodGroup")
        if (fatherName.isNotBlank()) appendLine("Father's Name: $fatherName")
        if (motherName.isNotBlank()) appendLine("Mother's Name: $motherName")
        if (address.isNotBlank()) appendLine("Address: $address")
        if (rawBarcodeText.isNotBlank()) appendLine("Card Code ($barcodeFormat): $rawBarcodeText")
    }.trim()
}

data class ScannedCodeResult(
    val id: String = java.util.UUID.randomUUID().toString(),
    val rawValue: String,
    val displayTitle: String,
    val format: BarcodeFormatType,
    val contentType: SmartContentType,
    val timestampMillis: Long = System.currentTimeMillis(),
    val wifiDetails: WifiDetails? = null,
    val contactDetails: ContactDetails? = null,
    val smsDetails: SmsDetails? = null,
    val emailDetails: EmailDetails? = null,
    val paymentDetails: PaymentDetails? = null,
    val urlSecurityReport: UrlSecurityReport? = null,
    val productOriginHint: String? = null,
    val nidData: BangladeshNidData? = null
)

data class ScanHistoryItem(
    val id: Long = 0,
    val rawValue: String,
    val displayTitle: String,
    val format: BarcodeFormatType,
    val contentType: SmartContentType,
    val timestampMillis: Long,
    val isFavorite: Boolean,
    val isEncrypted: Boolean,
    val detailsJson: String = ""
)
