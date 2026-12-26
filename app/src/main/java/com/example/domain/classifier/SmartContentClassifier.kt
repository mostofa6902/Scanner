package com.example.domain.classifier

import com.example.domain.model.BangladeshNidData
import com.example.domain.model.BarcodeFormatType
import com.example.domain.model.ContactDetails
import com.example.domain.model.EmailDetails
import com.example.domain.model.PaymentDetails
import com.example.domain.model.ScannedCodeResult
import com.example.domain.model.SmartContentType
import com.example.domain.model.SmsDetails
import com.example.domain.model.UrlSecurityReport
import com.example.domain.model.WifiDetails
import com.example.scanner.nid.BangladeshNidParser
import com.google.mlkit.vision.barcode.common.Barcode
import java.net.URI

object SmartContentClassifier {

    fun mapMlKitFormat(mlKitFormat: Int): BarcodeFormatType = when (mlKitFormat) {
        Barcode.FORMAT_QR_CODE -> BarcodeFormatType.QR_CODE
        Barcode.FORMAT_EAN_13 -> BarcodeFormatType.EAN_13
        Barcode.FORMAT_EAN_8 -> BarcodeFormatType.EAN_8
        Barcode.FORMAT_UPC_A -> BarcodeFormatType.UPC_A
        Barcode.FORMAT_UPC_E -> BarcodeFormatType.UPC_E
        Barcode.FORMAT_CODE_128 -> BarcodeFormatType.CODE_128
        Barcode.FORMAT_CODE_39 -> BarcodeFormatType.CODE_39
        Barcode.FORMAT_CODE_93 -> BarcodeFormatType.CODE_93
        Barcode.FORMAT_ITF -> BarcodeFormatType.ITF
        Barcode.FORMAT_CODABAR -> BarcodeFormatType.CODABAR
        Barcode.FORMAT_PDF417 -> BarcodeFormatType.PDF417
        Barcode.FORMAT_DATA_MATRIX -> BarcodeFormatType.DATA_MATRIX
        Barcode.FORMAT_AZTEC -> BarcodeFormatType.AZTEC
        else -> BarcodeFormatType.UNKNOWN
    }

    fun classify(rawValue: String, format: BarcodeFormatType): ScannedCodeResult {
        val trimmed = rawValue.trim()

        // 1. Check Wi-Fi QR
        if (trimmed.startsWith("WIFI:", ignoreCase = true)) {
            val wifi = parseWifi(trimmed)
            return ScannedCodeResult(
                rawValue = trimmed,
                displayTitle = wifi.ssid.ifBlank { "Wi-Fi Network" },
                format = format,
                contentType = SmartContentType.WIFI_CONFIG,
                wifiDetails = wifi
            )
        }

        // 2. Check vCard or MeCard Contact
        if (trimmed.startsWith("BEGIN:VCARD", ignoreCase = true) ||
            trimmed.startsWith("MECARD:", ignoreCase = true)
        ) {
            val contact = parseContact(trimmed)
            return ScannedCodeResult(
                rawValue = trimmed,
                displayTitle = contact.name.ifBlank { contact.phone.ifBlank { "Contact Card" } },
                format = format,
                contentType = SmartContentType.CONTACT_VCARD,
                contactDetails = contact
            )
        }

        // 3. Check Payment QR (BanglaQR / EMVCo Merchant QR, UPI, bKash/Nagad/PayPal/Crypto)
        parsePayment(trimmed)?.let { payment ->
            return ScannedCodeResult(
                rawValue = trimmed,
                displayTitle = "${payment.providerHint}${if (payment.merchantOrPayee.isNotBlank()) " · ${payment.merchantOrPayee}" else ""}",
                format = format,
                contentType = SmartContentType.PAYMENT_QR,
                paymentDetails = payment
            )
        }

        // 4. Check NID / Smart Card structured or raw card text (PDF417 / XML / EC NID markers)
        if (looksLikeNidPayload(trimmed, format)) {
            val nidData = BangladeshNidParser.parse(ocrText = trimmed, barcodeText = trimmed, barcodeFormat = format.displayName)
            return ScannedCodeResult(
                rawValue = trimmed,
                displayTitle = nidData.nameEnglish.ifBlank {
                    nidData.nidNumber.ifBlank { "Bangladesh NID / Card Payload" }
                },
                format = format,
                contentType = SmartContentType.NID_SMART_CARD,
                nidData = nidData
            )
        }

        // 5. Check SMS
        if (trimmed.startsWith("SMSTO:", ignoreCase = true) ||
            trimmed.startsWith("SMS:", ignoreCase = true)
        ) {
            val sms = parseSms(trimmed)
            return ScannedCodeResult(
                rawValue = trimmed,
                displayTitle = "SMS: ${sms.phoneNumber}",
                format = format,
                contentType = SmartContentType.SMS_MESSAGE,
                smsDetails = sms
            )
        }

        // 6. Check Product Barcodes (EAN-8, EAN-13, UPC-A, UPC-E) before raw digit phone heuristic
        if (format in setOf(
                BarcodeFormatType.EAN_13,
                BarcodeFormatType.EAN_8,
                BarcodeFormatType.UPC_A,
                BarcodeFormatType.UPC_E
            )
        ) {
            return ScannedCodeResult(
                rawValue = trimmed,
                displayTitle = trimmed,
                format = format,
                contentType = SmartContentType.PRODUCT_BARCODE,
                productOriginHint = gs1OriginHint(trimmed, format)
            )
        }

        // 7. Check Email
        parseEmail(trimmed)?.let { email ->
            return ScannedCodeResult(
                rawValue = trimmed,
                displayTitle = email.address,
                format = format,
                contentType = SmartContentType.EMAIL_ADDRESS,
                emailDetails = email
            )
        }

        // 8. Check Phone Number
        parsePhone(trimmed, format)?.let { phone ->
            return ScannedCodeResult(
                rawValue = trimmed,
                displayTitle = phone,
                format = format,
                contentType = SmartContentType.PHONE_NUMBER
            )
        }

        // 9. Check Website URL (including dangerous schemes flagged as suspicious)
        parseUrl(trimmed)?.let { urlReport ->
            return ScannedCodeResult(
                rawValue = trimmed,
                displayTitle = urlReport.normalizedUrl,
                format = format,
                contentType = SmartContentType.WEBSITE_URL,
                urlSecurityReport = urlReport
            )
        }

        // 10. Plain Text fallback
        return ScannedCodeResult(
            rawValue = trimmed,
            displayTitle = trimmed.lineSequence().firstOrNull()?.take(60) ?: "Text",
            format = format,
            contentType = SmartContentType.PLAIN_TEXT
        )
    }

    fun parseWifi(raw: String): WifiDetails {
        val body = raw.removePrefix("WIFI:").removePrefix("wifi:")
        var ssid = ""
        var security = "Open"
        var password = ""
        var hidden = false

        // Split unescaped semicolons
        val tokens = splitUnescaped(body, ';')
        for (token in tokens) {
            when {
                token.startsWith("S:", ignoreCase = true) -> ssid = unescapeWifi(token.substring(2))
                token.startsWith("T:", ignoreCase = true) -> security = token.substring(2).ifBlank { "Open" }
                token.startsWith("P:", ignoreCase = true) -> password = unescapeWifi(token.substring(2))
                token.startsWith("H:", ignoreCase = true) -> hidden = token.substring(2).equals("true", ignoreCase = true)
            }
        }
        return WifiDetails(ssid = ssid, securityType = security, password = password, isHidden = hidden)
    }

    private fun splitUnescaped(input: String, delimiter: Char): List<String> {
        val list = mutableListOf<String>()
        val current = StringBuilder()
        var escaped = false
        for (ch in input) {
            if (escaped) {
                current.append('\\').append(ch)
                escaped = false
            } else if (ch == '\\') {
                escaped = true
            } else if (ch == delimiter) {
                list.add(current.toString())
                current.clear()
            } else {
                current.append(ch)
            }
        }
        if (current.isNotEmpty()) list.add(current.toString())
        return list
    }

    private fun unescapeWifi(value: String): String =
        value.replace("\\;", ";")
            .replace("\\,", ",")
            .replace("\\:", ":")
            .replace("\\\\", "\\")

    fun parseContact(raw: String): ContactDetails {
        var name = ""
        var phone = ""
        var email = ""
        var org = ""
        var addr = ""

        if (raw.startsWith("MECARD:", ignoreCase = true)) {
            val parts = splitUnescaped(raw.substring(7), ';')
            for (part in parts) {
                when {
                    part.startsWith("N:", true) -> name = part.substring(2).replace(",", " ").trim()
                    part.startsWith("TEL:", true) -> if (phone.isBlank()) phone = part.substring(4)
                    part.startsWith("EMAIL:", true) -> if (email.isBlank()) email = part.substring(6)
                    part.startsWith("ORG:", true) -> org = part.substring(4)
                    part.startsWith("ADR:", true) -> addr = part.substring(4).replace(",", ", ").trim()
                }
            }
        } else {
            val lines = raw.lines()
            for (line in lines) {
                val idx = line.indexOf(':')
                if (idx <= 0) continue
                val key = line.substring(0, idx).uppercase()
                val value = line.substring(idx + 1).trim()
                when {
                    key == "FN" -> name = value
                    key.startsWith("N") && key.substringBefore(';') == "N" && name.isBlank() -> {
                        name = value.split(";").filter { it.isNotBlank() }.reversed().joinToString(" ")
                    }
                    key.startsWith("TEL") && phone.isBlank() -> phone = value
                    key.startsWith("EMAIL") && email.isBlank() -> email = value
                    key.startsWith("ORG") && org.isBlank() -> org = value.replace(";", " ")
                    key.startsWith("ADR") && addr.isBlank() -> addr = value.split(";").filter { it.isNotBlank() }.joinToString(", ")
                }
            }
        }
        return ContactDetails(name = name, phone = phone, email = email, organization = org, address = addr)
    }

    private fun parseSms(raw: String): SmsDetails {
        val stripped = raw.replaceFirst(Regex("^(SMSTO:|SMS:)", RegexOption.IGNORE_CASE), "")
        val parts = stripped.split(":", limit = 2)
        return SmsDetails(
            phoneNumber = parts.getOrNull(0)?.trim().orEmpty(),
            message = parts.getOrNull(1)?.trim().orEmpty()
        )
    }

    private fun parseEmail(raw: String): EmailDetails? {
        if (raw.startsWith("mailto:", ignoreCase = true)) {
            val withoutScheme = raw.substring(7)
            val addr = withoutScheme.substringBefore("?").trim()
            val query = withoutScheme.substringAfter("?", "")
            val subject = Regex("subject=([^&]+)", RegexOption.IGNORE_CASE).find(query)?.groupValues?.getOrNull(1).orEmpty()
            val body = Regex("body=([^&]+)", RegexOption.IGNORE_CASE).find(query)?.groupValues?.getOrNull(1).orEmpty()
            return EmailDetails(address = addr, subject = decodePercent(subject), body = decodePercent(body))
        }
        if (raw.startsWith("MATMSG:", ignoreCase = true)) {
            val to = Regex("TO:([^;]+)", RegexOption.IGNORE_CASE).find(raw)?.groupValues?.getOrNull(1).orEmpty()
            val sub = Regex("SUB:([^;]+)", RegexOption.IGNORE_CASE).find(raw)?.groupValues?.getOrNull(1).orEmpty()
            val body = Regex("BODY:([^;]+)", RegexOption.IGNORE_CASE).find(raw)?.groupValues?.getOrNull(1).orEmpty()
            if (to.isNotBlank()) return EmailDetails(to, sub, body)
        }
        val emailRegex = Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")
        if (emailRegex.matches(raw)) {
            return EmailDetails(address = raw)
        }
        return null
    }

    private fun decodePercent(input: String): String =
        runCatching { java.net.URLDecoder.decode(input, "UTF-8") }.getOrDefault(input)

    private fun parsePhone(raw: String, format: BarcodeFormatType): String? {
        if (raw.startsWith("tel:", ignoreCase = true)) {
            val num = raw.substring(4).trim()
            if (num.isNotBlank()) return num
        }
        val phoneRegex = Regex("^(\\+?\\d[\\d\\s\\-()]{6,17}\\d)$")
        if (phoneRegex.matches(raw) && !raw.contains("http", ignoreCase = true)) {
            val digitsOnly = raw.filter { it.isDigit() }
            if (digitsOnly.length !in 7..15) return null
            val hasPhoneFormatting = raw.startsWith("+") || raw.any { it == ' ' || it == '-' || it == '(' }
            val isBdMobile = digitsOnly.length == 11 && digitsOnly.startsWith("01") && digitsOnly[2] in '3'..'9'
            if (hasPhoneFormatting || isBdMobile || format.is2D) {
                return raw
            }
        }
        return null
    }

    fun parsePayment(raw: String): PaymentDetails? {
        // EMVCo / BanglaQR (starts with Payload Format Indicator 000201)
        if (raw.startsWith("000201") && raw.length >= 24) {
            val emvTags = parseEmvTags(raw)
            val merchant = emvTags["59"].orEmpty()
            val amount = emvTags["54"].orEmpty()
            val currencyCode = emvTags["53"].orEmpty()
            val currency = when (currencyCode) {
                "050" -> "BDT"
                "840" -> "USD"
                "356" -> "INR"
                else -> currencyCode
            }
            val lower = raw.lowercase()
            val provider = when {
                "bkash" in lower -> "bKash / BanglaQR"
                "nagad" in lower -> "Nagad / BanglaQR"
                "rocket" in lower || "dbbl" in lower -> "Rocket / BanglaQR"
                "upay" in lower -> "Upay / BanglaQR"
                "banglaqr" in lower || currencyCode == "050" -> "BanglaQR (EMVCo)"
                else -> "EMVCo Payment QR"
            }
            return PaymentDetails(
                providerHint = provider,
                merchantOrPayee = merchant,
                amount = amount,
                currency = currency,
                rawPayload = raw
            )
        }

        if (raw.startsWith("upi://pay", ignoreCase = true)) {
            val payee = Regex("pn=([^&]+)").find(raw)?.groupValues?.getOrNull(1)?.let(::decodePercent).orEmpty()
            val pa = Regex("pa=([^&]+)").find(raw)?.groupValues?.getOrNull(1)?.let(::decodePercent).orEmpty()
            val am = Regex("am=([^&]+)").find(raw)?.groupValues?.getOrNull(1).orEmpty()
            return PaymentDetails(
                providerHint = "UPI Payment",
                merchantOrPayee = payee.ifBlank { pa },
                amount = am,
                currency = "INR",
                rawPayload = raw
            )
        }

        if (raw.startsWith("bitcoin:", ignoreCase = true) ||
            raw.startsWith("ethereum:", ignoreCase = true)
        ) {
            val provider = if (raw.startsWith("bitcoin:", true)) "Bitcoin" else "Ethereum"
            val addr = raw.substringAfter(":").substringBefore("?")
            return PaymentDetails(providerHint = "$provider Payment", merchantOrPayee = addr, rawPayload = raw)
        }

        val lower = raw.lowercase()
        if (lower.startsWith("bkash://") || lower.startsWith("nagad://") || lower.contains("bkash.com/pay")) {
            return PaymentDetails(providerHint = "Mobile Financial Payment", rawPayload = raw)
        }

        return null
    }

    private fun parseEmvTags(payload: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        var idx = 0
        while (idx + 4 <= payload.length) {
            val tag = payload.substring(idx, idx + 2)
            val lenStr = payload.substring(idx + 2, idx + 4)
            val len = lenStr.toIntOrNull() ?: break
            val valueStart = idx + 4
            val valueEnd = valueStart + len
            if (valueEnd > payload.length) break
            result[tag] = payload.substring(valueStart, valueEnd)
            idx = valueEnd
        }
        return result
    }

    fun parseUrl(raw: String): UrlSecurityReport? {
        val lower = raw.lowercase()
        // Explicitly flag dangerous non-web executable/script schemes
        if (lower.startsWith("javascript:") ||
            lower.startsWith("data:") ||
            lower.startsWith("vbscript:") ||
            lower.startsWith("intent:") ||
            lower.startsWith("file:")
        ) {
            return UrlSecurityReport(
                normalizedUrl = raw,
                isSuspicious = true,
                warningReasons = listOf("Dangerous or non-HTTP scheme detected (${raw.substringBefore(":")})")
            )
        }

        val hasScheme = lower.startsWith("http://") || lower.startsWith("https://")
        val domainPattern = Regex("^(www\\.)?[a-zA-Z0-9-]+(\\.[a-zA-Z0-9-]+)+(/.*)?$")
        if (!hasScheme && !domainPattern.matches(raw)) return null

        val normalized = if (hasScheme) raw else "https://$raw"
        val reasons = mutableListOf<String>()

        if (normalized.startsWith("http://", ignoreCase = true)) {
            reasons.add("Unencrypted HTTP connection (not HTTPS)")
        }

        val uri = runCatching { URI(normalized) }.getOrNull()
        val host = uri?.host?.lowercase().orEmpty()
        val authority = uri?.rawAuthority.orEmpty()

        if (host.isBlank()) {
            reasons.add("Malformed or missing domain host")
        }
        if ("@" in authority) {
            reasons.add("URL contains embedded '@' userinfo which can disguise the real domain")
        }
        if (host.startsWith("xn--") || host.contains(".xn--")) {
            reasons.add("Internationalized Punycode domain (check carefully for look-alike characters)")
        }
        val ipv4Regex = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
        if (ipv4Regex.matches(host) || host.startsWith("[")) {
            reasons.add("Direct IP address host instead of a verified domain name")
        }
        val shorteners = setOf("bit.ly", "tinyurl.com", "t.co", "goo.gl", "is.gd", "rb.gy", "cutt.ly", "ow.ly")
        if (host in shorteners) {
            reasons.add("Shortened link hides final destination URL")
        }
        val dangerousExt = listOf(".apk", ".exe", ".msi", ".bat", ".sh", ".scr")
        if (dangerousExt.any { uri?.path?.lowercase()?.endsWith(it) == true }) {
            reasons.add("Points directly to a downloadable executable or installer file")
        }

        return UrlSecurityReport(
            normalizedUrl = normalized,
            isSuspicious = reasons.isNotEmpty(),
            warningReasons = reasons
        )
    }

    private fun looksLikeNidPayload(raw: String, format: BarcodeFormatType): Boolean {
        val upper = raw.uppercase()
        if (format.is2D) {
            if ("<PIN>" in upper || "</PIN>" in upper ||
                "<NAME>" in upper || "<DOB>" in upper || "<NID>" in upper ||
                "<FATHER>" in upper || "<MOTHER>" in upper || "<ADDRESS>" in upper ||
                "I<BGD" in upper.replace(" ", "") ||
                ("PIN:" in upper && "DB:" in upper) ||
                ("NM:" in upper && "DB:" in upper) ||
                ("NID" in upper && "DOB" in upper)
            ) return true
        }
        return ("NATIONAL ID" in upper || ("NID" in upper && "DOB" in upper))
    }

    private fun gs1OriginHint(code: String, format: BarcodeFormatType): String {
        val digits = code.filter { it.isDigit() }
        if (digits.length < 3) return format.displayName
        val prefix = digits.take(3).toIntOrNull() ?: return format.displayName
        val region = when (prefix) {
            in 0..19, in 30..39, in 60..139 -> "USA / Canada (GS1)"
            in 300..379 -> "France"
            in 400..440 -> "Germany"
            in 450..459, in 490..499 -> "Japan"
            471 -> "Taiwan"
            489 -> "Hong Kong"
            in 500..509 -> "United Kingdom"
            in 690..699 -> "China"
            880 -> "South Korea"
            885 -> "Thailand"
            888 -> "Singapore"
            890 -> "India"
            893 -> "Vietnam"
            896 -> "Pakistan"
            899 -> "Indonesia"
            else -> "Global GS1 Retail Product"
        }
        return "${format.displayName} · $region"
    }
}
