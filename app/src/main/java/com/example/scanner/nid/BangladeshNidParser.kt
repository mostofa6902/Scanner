package com.example.scanner.nid

import com.example.domain.model.BangladeshNidData

/**
 * High-accuracy parser for Bangladesh Old/Laminated NID, Smart NID cards (front & back),
 * Smart NID TD1 MRZ zones, E-NID / online PDF printouts, and XML/key-value PDF417 barcodes.
 */
object BangladeshNidParser {

    private val bengaliToAsciiDigits = mapOf(
        '০' to '0', '১' to '1', '২' to '2', '৩' to '3', '৪' to '4',
        '৫' to '5', '৬' to '6', '৭' to '7', '৮' to '8', '৯' to '9'
    )

    private val bengaliMonths = mapOf(
        "জানুয়ারি" to "Jan", "জানুয়ারি" to "Jan", "জানু" to "Jan",
        "ফেব্রুয়ারি" to "Feb", "ফেব্রুয়ারি" to "Feb",
        "মার্চ" to "Mar",
        "এপ্রিল" to "Apr",
        "মে" to "May",
        "জুন" to "Jun",
        "জুলাই" to "Jul",
        "আগস্ট" to "Aug", "আগষ্ট" to "Aug",
        "সেপ্টেম্বর" to "Sep",
        "অক্টোবর" to "Oct",
        "নভেম্বর" to "Nov",
        "ডিসেম্বর" to "Dec"
    )

    private val monthNamesShort = listOf(
        "Jan", "Feb", "Mar", "Apr", "May", "Jun",
        "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
    )

    fun normalizeDigits(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            sb.append(bengaliToAsciiDigits[ch] ?: ch)
        }
        return sb.toString()
    }

    private fun fixOcrDigitsInNumericToken(token: String): String {
        val sb = StringBuilder(token.length)
        for (ch in token) {
            val mapped = when (ch) {
                'O', 'o', 'D', 'Q' -> '0'
                'I', 'l', '|', '!' -> '1'
                'Z', 'z' -> '2'
                'S', 's' -> '5'
                'G' -> '6'
                'B' -> '8'
                else -> bengaliToAsciiDigits[ch] ?: ch
            }
            sb.append(mapped)
        }
        return sb.toString()
    }

    private fun normalizeLabelLine(line: String): String {
        return line.trim()
            .replace('：', ':')
            // Convert Bengali visarga (ঃ) used as a colon separator while preserving honorifics like মোঃ and ডঃ
            .replace(Regex("(?<!মো)(?<!ড)\u0983"), ":")
            .replace(Regex("\\s+"), " ")
    }

    /**
     * Strips binary/signature tags (<FP>, <ds>) from legacy BD NID PDF417 payloads so garbage bytes
     * do not pollute name, parent, or address regex extraction.
     */
    private fun stripBinaryBarcodeTags(raw: String): String {
        return raw
            .replace(Regex("<FP\\s*>.*?(?:</FP\\s*>|$)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<ds\\s*>.*?(?:</ds\\s*>|$)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<F\\s*>.*?(?:</F\\s*>|$)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<photo\\s*>.*?(?:</photo\\s*>|$)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<sign\\s*>.*?(?:</sign\\s*>|$)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
    }

    /**
     * Returns a clean, human-readable version of a decoded NID PDF417/QR barcode payload,
     * omitting raw binary fingerprint (<FP>) and signature (<ds>) byte blobs and control characters.
     */
    fun sanitizeReadableBarcode(raw: String): String {
        if (raw.isBlank()) return ""
        return raw
            .replace(Regex("<FP\\s*>.*?(?:</FP\\s*>|$)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "<FP>[binary omitted]</FP>")
            .replace(Regex("<ds\\s*>.*?(?:</ds\\s*>|$)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "<ds>[signature omitted]</ds>")
            .replace(Regex("<photo\\s*>.*?(?:</photo\\s*>|$)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "<photo>[binary omitted]</photo>")
            .replace(Regex("<sign\\s*>.*?(?:</sign\\s*>|$)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "<sign>[binary omitted]</sign>")
            .replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\uFFFD]"), " ")
            .replace(Regex(" {2,}"), " ")
            .trim()
    }

    /**
     * Fast check used by live camera ImageAnalysis to detect whether a Bangladesh NID or Smart Card
     * (front OR back, old laminated OR Smart Card) is currently visible in the camera frame.
     */
    fun looksLikeBangladeshNid(ocrText: String, barcodeText: String = ""): Boolean {
        val upper = normalizeDigits("$ocrText\n$barcodeText").uppercase()
        if (barcodeText.isNotBlank()) {
            val bcUpper = barcodeText.uppercase()
            if ("<PIN>" in bcUpper || "</PIN>" in bcUpper ||
                "<NAME>" in bcUpper || "<DOB>" in bcUpper || "<NID>" in bcUpper ||
                ("NID" in bcUpper && "DOB" in bcUpper) ||
                ("PIN:" in bcUpper && "DB:" in bcUpper) ||
                ("NM:" in bcUpper && "DB:" in bcUpper) ||
                "I<BGD" in bcUpper
            ) {
                return true
            }
        }
        // Smart NID back side ICAO TD1 MRZ line
        if (Regex("(?:I|1|\\|)<(?:B|8)(?:G|6)D\\d{6,}").containsMatchIn(upper.replace(" ", ""))) {
            return true
        }
        var score = 0
        val strongMarkers = listOf(
            "NATIONAL ID", "IDENTITY CARD", "BANGLADESH", "PEOPLE'S REPUBLIC",
            "NID NO", "ID NO", "DATE OF BIRTH", "BLOOD GROUP", "PLACE OF BIRTH",
            "ISSUE DATE", "SMART NID", "ELECTION COMMISSION",
            "জাতীয় পরিচয়", "জাতীয় পরিচয়", "গণপ্রজাতন্ত্রী", "বাংলাদেশ সরকার",
            "জন্ম তারিখ", "রক্তের গ্রুপ", "জন্মস্থান", "প্রদানের তারিখ", "পরিচয়পত্র", "পরিচয়পত্র"
        )
        for (marker in strongMarkers) {
            if (marker in upper) score += 2
        }
        val weakMarkers = listOf(
            "NAME", "FATHER", "MOTHER", "ADDRESS", "HOLDING", "POST OFFICE",
            "নাম", "পিতা", "মাতা", "স্বামী", "ঠিকানা", "বাসা", "গ্রাম", "ডাকঘর", "উপজেলা", "জেলা"
        )
        for (marker in weakMarkers) {
            if (marker in upper) score += 1
        }
        if (Regex("\\b(?:\\d[\\s-]?){10,17}\\b").containsMatchIn(upper)) {
            score += 2
        }
        return score >= 4
    }

    private data class MrzParsed(
        val nidNumber: String = "",
        val dateOfBirth: String = "",
        val nameEnglish: String = ""
    )

    /**
     * Parses visibly printed ICAO 9303 TD1 3-line MRZ on the back of Bangladesh Smart NID cards.
     * Example:
     *   I<BGD123456789<0<<<<<<<<<<<<<<
     *   9408145M3001012BGD<<<<<<<<<<<8
     *   RAHMAN<<TARIQUR<<<<<<<<<<<<<<<
     */
    private fun parseSmartNidMrz(ocrText: String): MrzParsed {
        val compactLines = ocrText.lines()
            .map { it.trim().uppercase().replace(" ", "") }
            .filter { it.length >= 16 }

        var nid = ""
        var dob = ""
        var name = ""

        for (i in compactLines.indices) {
            val line = compactLines[i]
            val mrzHeader = Regex("(?:I|1|\\|)<(?:B|8)(?:G|6)D").find(line)
            if (mrzHeader != null) {
                val afterCountry = line.substring(mrzHeader.range.last + 1)
                val digits = fixOcrDigitsInNumericToken(afterCountry.replace("<", "")).filter { it.isDigit() }
                if (digits.length >= 10) {
                    nid = formatNidDigits(digits.take(10))
                } else if (digits.length >= 9) {
                    nid = digits
                }

                // Line 2: YYMMDD...
                val line2 = compactLines.getOrNull(i + 1)
                if (line2 != null && line2.length >= 7) {
                    val yyMmDd = fixOcrDigitsInNumericToken(line2.take(6))
                    if (yyMmDd.length == 6 && yyMmDd.all { it.isDigit() }) {
                        val yy = yyMmDd.substring(0, 2).toInt()
                        val mm = yyMmDd.substring(2, 4).toInt()
                        val dd = yyMmDd.substring(4, 6).toInt()
                        if (mm in 1..12 && dd in 1..31) {
                            val year = if (yy <= 29) 2000 + yy else 1900 + yy
                            dob = "${dd.toString().padStart(2, '0')} ${monthNamesShort[mm - 1]} $year"
                        }
                    }
                }

                // Line 3: SURNAME<<GIVEN<NAMES<<<<
                val line3 = compactLines.getOrNull(i + 2)
                if (line3 != null && line3.contains("<<")) {
                    val parts = line3.split("<<", limit = 2)
                    val surname = parts.getOrNull(0)?.replace("<", " ")?.trim().orEmpty()
                    val given = parts.getOrNull(1)?.replace("<", " ")?.trim().orEmpty()
                    val combined = listOf(given, surname)
                        .filter { it.isNotBlank() }
                        .joinToString(" ")
                        .replace(Regex("\\s+"), " ")
                    if (combined.length >= 3 && combined.all { it.isLetter() || it == ' ' || it == '.' }) {
                        name = combined
                    }
                }
                break
            }
        }
        return MrzParsed(nidNumber = nid, dateOfBirth = dob, nameEnglish = name)
    }

    fun parse(
        ocrText: String,
        barcodeText: String = "",
        barcodeFormat: String = ""
    ): BangladeshNidData {
        val sanitizedBarcode = stripBinaryBarcodeTags(barcodeText)
        val combinedLines = (ocrText.lines() + sanitizedBarcode.lines())
            .map(::normalizeLabelLine)
            .filter { it.isNotBlank() }

        val joined = combinedLines.joinToString("\n")
        val normalizedJoined = normalizeDigits(joined)

        // Check XML/tagged PDF417 barcode payload (<pin>...</pin>, <name>...</name>, NM:, etc.)
        val xmlPin = extractXmlTag(sanitizedBarcode, "pin") ?: extractXmlTag(sanitizedBarcode, "nid")
            ?: extractKeyedToken(sanitizedBarcode, listOf("PIN", "NID", "ID"))
        val xmlName = extractXmlTag(sanitizedBarcode, "name")
            ?: extractKeyedToken(sanitizedBarcode, listOf("NM", "NAME"))
        val xmlDob = extractXmlTag(sanitizedBarcode, "DOB") ?: extractXmlTag(sanitizedBarcode, "dob")
            ?: extractKeyedToken(sanitizedBarcode, listOf("DB", "DOB"))
        val xmlFather = extractXmlTag(sanitizedBarcode, "father")
            ?: extractKeyedToken(sanitizedBarcode, listOf("FN", "FATHER"))
        val xmlMother = extractXmlTag(sanitizedBarcode, "mother")
            ?: extractKeyedToken(sanitizedBarcode, listOf("MN", "MOTHER"))
        val xmlAddress = extractXmlTag(sanitizedBarcode, "address")
            ?: extractKeyedToken(sanitizedBarcode, listOf("AD", "ADDRESS"))
        val xmlBlood = extractXmlTag(sanitizedBarcode, "blood")
            ?: extractKeyedToken(sanitizedBarcode, listOf("BG", "BLOOD"))

        // Check Smart NID back-side TD1 MRZ lines
        val mrz = parseSmartNidMrz(ocrText)

        val isRetailFormat = barcodeFormat.uppercase() in setOf(
            "EAN-13", "EAN-8", "UPC-A", "UPC-E", "ITF", "CODABAR"
        )
        val hasNidMarker = looksLikeBangladeshNid(ocrText, sanitizedBarcode)
        val isPlainNumericBarcode = ocrText.isBlank() &&
            !hasNidMarker &&
            sanitizedBarcode.trim().all { it.isDigit() || it == '-' || it == ' ' }

        // Only extract standalone NID/DOB/etc. when it is not a plain retail product barcode
        val allowNidExtraction = !(isRetailFormat && !hasNidMarker) && !isPlainNumericBarcode

        val nidNumber = if (allowNidExtraction) {
            (xmlPin?.let(::normalizeDigits)?.let(::formatNidFromRaw)?.takeIf { it.isNotBlank() }
                ?: mrz.nidNumber.takeIf { it.isNotBlank() }
                ?: extractNidNumber(combinedLines, normalizedJoined)
                ).trim()
        } else {
            ""
        }

        val dob = if (allowNidExtraction) {
            (xmlDob?.let(::normalizeDigits)?.let(::normalizeDobText)?.takeIf { it.isNotBlank() }
                ?: mrz.dateOfBirth.takeIf { it.isNotBlank() }
                ?: extractDateOfBirth(combinedLines, normalizedJoined)
                ).trim()
        } else {
            ""
        }

        val bloodGroup = if (allowNidExtraction) (xmlBlood ?: extractBloodGroup(normalizedJoined)).trim() else ""
        val nameBangla = if (allowNidExtraction) extractBanglaName(combinedLines).trim() else ""
        val nameEnglish = if (allowNidExtraction) {
            (xmlName?.takeIf { it.isNotBlank() }
                ?: extractEnglishName(combinedLines).takeIf { it.isNotBlank() }
                ?: mrz.nameEnglish
                ).trim()
        } else {
            ""
        }
        val fatherName = if (allowNidExtraction) (xmlFather ?: extractParentName(combinedLines, isFather = true)).trim() else ""
        val motherName = if (allowNidExtraction) (xmlMother ?: extractParentName(combinedLines, isFather = false)).trim() else ""
        val address = if (allowNidExtraction) (xmlAddress ?: extractAddress(combinedLines)).trim() else ""

        val upperJoined = normalizedJoined.uppercase()
        val hasAnyNidField = nameEnglish.isNotBlank() || nameBangla.isNotBlank() ||
            nidNumber.isNotBlank() || dob.isNotBlank() || fatherName.isNotBlank() || motherName.isNotBlank()
        val cardHint = when {
            !allowNidExtraction && barcodeFormat.isNotBlank() -> "$barcodeFormat Payload"
            !allowNidExtraction -> "Barcode / QR Payload"
            mrz.nidNumber.isNotBlank() || "I<BGD" in upperJoined.replace(" ", "") -> "Smart NID Card (Back)"
            nidNumber.replace(" ", "").length == 10 ||
                "SMART" in upperJoined ||
                "NID NO" in upperJoined -> "Smart NID Card"
            nidNumber.replace(" ", "").length in setOf(13, 17) ||
                "ID NO" in upperJoined ||
                "<PIN>" in upperJoined -> "National ID Card"
            hasAnyNidField -> "Bangladesh NID"
            barcodeFormat.isNotBlank() -> "$barcodeFormat Payload"
            else -> "Barcode / QR Payload"
        }

        return BangladeshNidData(
            nameEnglish = nameEnglish,
            nameBangla = nameBangla,
            nidNumber = nidNumber,
            dateOfBirth = dob,
            bloodGroup = bloodGroup,
            fatherName = fatherName,
            motherName = motherName,
            address = address,
            rawOcrText = ocrText.trim(),
            rawBarcodeText = barcodeText.trim(),
            barcodeFormat = barcodeFormat,
            cardTypeHint = cardHint
        )
    }

    private fun extractXmlTag(text: String, tag: String): String? {
        if (text.isBlank()) return null
        val closed = Regex("<$tag\\s*>(.*?)</$tag\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(text)?.groupValues?.getOrNull(1)?.trim()
        if (!closed.isNullOrBlank()) return closed
        // Handle truncated/unclosed XML tags in damaged PDF417 reads
        val unclosed = Regex("<$tag\\s*>([^<]+)", RegexOption.IGNORE_CASE)
            .find(text)?.groupValues?.getOrNull(1)?.trim()
        return unclosed?.takeIf { it.isNotBlank() }
    }

    private fun extractKeyedToken(text: String, keys: List<String>): String? {
        if (text.isBlank()) return null
        val tokens = text.split('\n', '|', ';')
        for (line in tokens) {
            val clean = line.trim()
            for (k in keys) {
                val match = Regex("^${Regex.escape(k)}\\s*[:=]\\s*(.+)$", RegexOption.IGNORE_CASE).find(clean)
                if (match != null) {
                    return match.groupValues[1].trim().takeIf { it.isNotBlank() }
                }
            }
        }
        return null
    }

    private fun formatNidFromRaw(raw: String): String {
        val digits = fixOcrDigitsInNumericToken(raw).filter { it.isDigit() }
        return if (digits.length in listOf(10, 13, 17)) formatNidDigits(digits) else raw.trim()
    }

    private fun extractNidNumber(lines: List<String>, normalizedJoined: String): String {
        val labelRegex = Regex(
            "(?:NID\\s*No\\.?|ID\\s*NO\\.?|NID|এনআইডি|জাতীয়\\s*পরিচয়\\s*নম্বর|জাতীয়\\s*পরিচয়\\s*নম্বর|পরিচয়পত্র\\s*নং|পরিচয়পত্র\\s*নং|নম্বর|PIN)\\s*[:\\-\\.]?\\s*([A-Za-z0-9০-৯\\s\\-]{0,28})",
            RegexOption.IGNORE_CASE
        )

        for (i in lines.indices) {
            val lineNorm = normalizeDigits(lines[i])
            val match = labelRegex.find(lineNorm)
            if (match != null) {
                val inlineDigits = fixOcrDigitsInNumericToken(match.groupValues[1]).filter { it.isDigit() }
                if (inlineDigits.length in listOf(10, 13, 17)) {
                    return formatNidDigits(inlineDigits)
                }
                val nextLine = lines.getOrNull(i + 1)?.let(::normalizeDigits).orEmpty()
                val nextDigits = fixOcrDigitsInNumericToken(nextLine).filter { it.isDigit() }
                if (nextDigits.length in listOf(10, 13, 17)) {
                    return formatNidDigits(nextDigits)
                }
            }
        }

        // Standalone 10, 13, or 17 digit number
        val candidates = Regex("\\b(?:\\d[\\s-]?){10,17}\\b")
            .findAll(normalizedJoined)
            .map { it.value.filter { ch -> ch.isDigit() } }
            .filter { it.length in listOf(10, 13, 17) }
            .toList()

        val best = candidates.firstOrNull { it.length == 17 }
            ?: candidates.firstOrNull { it.length == 13 }
            ?: candidates.firstOrNull { it.length == 10 }
        return best?.let(::formatNidDigits).orEmpty()
    }

    private fun formatNidDigits(digits: String): String {
        return if (digits.length == 10) {
            "${digits.substring(0, 3)} ${digits.substring(3, 6)} ${digits.substring(6)}"
        } else {
            digits
        }
    }

    private fun extractDateOfBirth(lines: List<String>, normalizedJoined: String): String {
        val monthRegex = Regex(
            "\\b([0-9OIlS]{1,2}[\\s\\-/]*(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Sept|Oct|Nov|Dec)[a-z]*[\\s,\\-/]*[0-9OIl]{4})\\b",
            RegexOption.IGNORE_CASE
        )
        val numericRegex = Regex("\\b([0-9OIl]{1,2}[/\\-.][0-9OIl]{1,2}[/\\-.](?:19|20)[0-9OIl]{2})\\b")
        val isoRegex = Regex("\\b((?:19|20)\\d{2}[/\\-.]\\d{1,2}[/\\-.]\\d{1,2})\\b")

        for (i in lines.indices) {
            val lineNorm = normalizeDigits(lines[i])
            if (lineNorm.contains("Birth", true) ||
                lineNorm.contains("DOB", true) ||
                lines[i].contains("জন্ম")
            ) {
                val window = listOfNotNull(lineNorm, lines.getOrNull(i + 1)?.let(::normalizeDigits)).joinToString(" ")
                monthRegex.find(window)?.groupValues?.getOrNull(1)?.let { return normalizeDobText(it) }
                numericRegex.find(window)?.groupValues?.getOrNull(1)?.let { return normalizeDobText(it) }
                isoRegex.find(window)?.groupValues?.getOrNull(1)?.let { return normalizeDobText(it) }
                parseBengaliDate(window)?.let { return it }
            }
        }

        monthRegex.find(normalizedJoined)?.groupValues?.getOrNull(1)?.let { return normalizeDobText(it) }
        numericRegex.find(normalizedJoined)?.groupValues?.getOrNull(1)?.let { return normalizeDobText(it) }
        isoRegex.find(normalizedJoined)?.groupValues?.getOrNull(1)?.let { return normalizeDobText(it) }
        return parseBengaliDate(normalizedJoined).orEmpty()
    }

    private fun normalizeDobText(raw: String): String {
        val trimmed = raw.trim()
        // Handle compact "14Aug1994" or "14-Aug-1994" or "14 Aug 1994"
        val compactMatch = Regex(
            "^([0-9OIlS]{1,2})[\\s\\-/]*(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Sept|Oct|Nov|Dec)[a-z]*[\\s,\\-/]*([0-9OIl]{4})$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (compactMatch != null) {
            val day = fixOcrDigitsInNumericToken(compactMatch.groupValues[1]).filter { it.isDigit() }.padStart(2, '0')
            val month = compactMatch.groupValues[2].take(3).lowercase().replaceFirstChar { it.uppercase() }
            val year = fixOcrDigitsInNumericToken(compactMatch.groupValues[3]).filter { it.isDigit() }
            return "$day $month $year"
        }

        // Handle ISO YYYY-MM-DD
        val isoMatch = Regex("^((?:19|20)\\d{2})[/\\-.](\\d{1,2})[/\\-.](\\d{1,2})$").find(trimmed)
        if (isoMatch != null) {
            val year = isoMatch.groupValues[1]
            val mm = isoMatch.groupValues[2].toIntOrNull()
            val dd = isoMatch.groupValues[3].padStart(2, '0')
            if (mm != null && mm in 1..12) {
                return "$dd ${monthNamesShort[mm - 1]} $year"
            }
        }

        return fixOcrDigitsInNumericToken(trimmed).trim()
    }

    private fun parseBengaliDate(text: String): String? {
        for ((bnMonth, enMonth) in bengaliMonths) {
            val regex = Regex("(\\d{1,2})\\s+$bnMonth[,\\s]+(\\d{4})")
            val match = regex.find(text)
            if (match != null) {
                return "${match.groupValues[1].padStart(2, '0')} $enMonth ${match.groupValues[2]}"
            }
        }
        return null
    }

    private fun extractBloodGroup(normalizedText: String): String {
        val labeled = Regex(
            "(?:Blood\\s*Group|রক্তের\\s*গ্রুপ)\\s*[:\\-]?\\s*\\(?\\s*(AB|A|B|O|0|8|Q)\\s*([+-]|†|pos|neg|ve\\+|ve-|\\+ve|-ve)?\\s*\\)?",
            RegexOption.IGNORE_CASE
        ).find(normalizedText)
        if (labeled != null) {
            val rawGroup = labeled.groupValues[1].uppercase()
            val group = when (rawGroup) {
                "0", "Q" -> "O"
                "8" -> "B"
                else -> rawGroup
            }
            val signRaw = labeled.groupValues[2].lowercase()
            val sign = if (signRaw.contains("-") || signRaw.contains("neg")) "-" else "+"
            return "$group$sign"
        }

        // Fixed regex: do NOT use \b after '+' or '-' because they are non-word chars!
        val standalone = Regex("(?<![A-Za-z0-9])(AB|A|B|O)\\s*([+-])(?:ve)?(?![A-Za-z0-9])")
            .find(normalizedText)
        if (standalone != null) {
            return "${standalone.groupValues[1].uppercase()}${standalone.groupValues[2]}"
        }
        return ""
    }

    private fun extractEnglishName(lines: List<String>): String {
        val ignoredHeaders = listOf(
            "GOVERNMENT", "PEOPLE", "REPUBLIC", "BANGLADESH", "NATIONAL",
            "IDENTITY", "ID CARD", "NID", "BIRTH", "BLOOD", "ISSUE", "ADDRESS",
            "FATHER", "MOTHER", "SIGNATURE", "PLACE", "BGD"
        )

        for (i in lines.indices) {
            val line = lines[i]
            // Avoid matching "Father's Name", "Mother's Name", or "Husband's Name"
            if (line.contains("father", true) || line.contains("mother", true) || line.contains("husband", true)) {
                continue
            }
            val match = Regex("^(?:Name|Narne|Nane)\\s*[:\\-|]?\\s*(.*)$", RegexOption.IGNORE_CASE).find(line)
            if (match != null) {
                val inline = match.groupValues[1].trim()
                if (inline.isNotBlank() && isValidEnglishPersonName(inline, ignoredHeaders)) {
                    return inline
                }
                val next = lines.getOrNull(i + 1)?.trim().orEmpty()
                if (next.isNotBlank() && isValidEnglishPersonName(next, ignoredHeaders)) {
                    return next
                }
            }
        }

        return lines.firstOrNull { candidate ->
            val letters = candidate.count { it in 'A'..'Z' || it in 'a'..'z' }
            letters >= 5 &&
                candidate.contains(" ") &&
                candidate == candidate.uppercase() &&
                !candidate.contains("<") &&
                isValidEnglishPersonName(candidate, ignoredHeaders)
        }.orEmpty()
    }

    private fun isValidEnglishPersonName(value: String, ignoredHeaders: List<String>): Boolean {
        val upper = value.uppercase()
        if (ignoredHeaders.any { it in upper }) return false
        if (value.any { it.isDigit() }) return false
        if (value.contains("<") || value.contains(">")) return false
        val latinCount = value.count { it in 'A'..'Z' || it in 'a'..'z' }
        return latinCount >= 3
    }

    private fun extractBanglaName(lines: List<String>): String {
        val ignoredBn = listOf(
            "গণপ্রজাতন্ত্রী", "বাংলাদেশ", "সরকার", "জাতীয়", "জাতীয়",
            "পরিচয়", "পরিচয়", "পিতা", "মাতা", "স্বামী", "ঠিকানা", "জন্ম", "রক্তের", "প্রদান"
        )
        for (i in lines.indices) {
            val line = lines[i]
            // Explicitly skip "পিতার নাম:", "মাতার নাম:", "স্বামীর নাম:" so parent names never overwrite cardholder name
            if (line.contains("পিতা") || line.contains("মাতা") || line.contains("স্বামী")) {
                continue
            }
            val match = Regex("^.*?নাম\\s*[:\\-|।]?\\s*(.*)$").find(line)
            if (match != null) {
                val inline = match.groupValues[1].trim()
                if (containsBengali(inline) && ignoredBn.none { inline.contains(it) }) {
                    return inline
                }
                val next = lines.getOrNull(i + 1)?.trim().orEmpty()
                if (containsBengali(next) && ignoredBn.none { next.contains(it) }) {
                    return next
                }
            }
        }

        return lines.firstOrNull { line ->
            containsBengali(line) &&
                ignoredBn.none { line.contains(it) } &&
                !line.any { it.isDigit() } &&
                line.length in 3..45
        }.orEmpty()
    }

    private fun extractParentName(lines: List<String>, isFather: Boolean): String {
        val keywords = if (isFather) {
            listOf(
                "পিতার নাম", "স্বামীর নাম", "পিতা", "স্বামী",
                "Father's Name", "Father’s Name", "Fathers Name", "Father Name", "Father's", "Father’s", "Father"
            )
        } else {
            listOf(
                "মাতার নাম", "মাতা",
                "Mother's Name", "Mother’s Name", "Mothers Name", "Mother Name", "Mother's", "Mother’s", "Mother"
            )
        }

        val leftoverPrefixRegex = Regex("^(?:র\\s*নাম|নাম|['’]?s\\s*name|name|['’]s)\\s*[:\\-|।]?\\s*", RegexOption.IGNORE_CASE)

        for (i in lines.indices) {
            val line = lines[i]
            for (kw in keywords) {
                val regex = Regex("^.*?${Regex.escape(kw)}\\s*[:\\-|।]?\\s*(.*)$", RegexOption.IGNORE_CASE)
                val match = regex.find(line)
                if (match != null) {
                    val rawValue = match.groupValues[1].trim()
                    val value = rawValue.replace(leftoverPrefixRegex, "").trim()
                    if (value.length >= 2 && !isLabelOnlyLine(value)) return value
                    val next = lines.getOrNull(i + 1)?.trim().orEmpty()
                    if (next.length >= 2 && !next.contains(":") && !isLabelOnlyLine(next)) return next
                }
            }
        }
        return ""
    }

    private fun isLabelOnlyLine(value: String): Boolean {
        val clean = value.trim().lowercase()
        return clean in setOf("নাম", "name", "পিতা", "মাতা", "father", "mother", "date of birth", "nid no")
    }

    private fun extractAddress(lines: List<String>): String {
        val stopMarkers = listOf(
            "blood", "রক্তের", "প্রদানের", "প্রদানকারী", "issue",
            "nid no", "place of birth", "জন্মস্থান", "স্বাক্ষর", "signature", "i<bgd"
        )
        for (i in lines.indices) {
            val line = lines[i]
            val match = Regex("^.*?(?:ঠিকানা|Address)\\s*[:\\-|।]?\\s*(.*)$", RegexOption.IGNORE_CASE).find(line)
            if (match != null) {
                val collected = mutableListOf<String>()
                val firstPart = match.groupValues[1].trim()
                if (firstPart.isNotBlank()) collected.add(firstPart)

                var j = i + 1
                while (j < lines.size && collected.size < 4) {
                    val next = lines[j].trim()
                    if (stopMarkers.any { next.contains(it, ignoreCase = true) }) break
                    collected.add(next)
                    j++
                }
                return collected.joinToString(", ").trimEnd(',', ' ', '।')
            }
        }

        // Fallback for back-side cards where OCR missed the "ঠিকানা:" prefix line
        val addrParts = lines.filter { line ->
            line.contains("বাসা") || line.contains("হোল্ডিং") || line.contains("গ্রাম") ||
                line.contains("ডাকঘর") || line.contains("উপজেলা") || line.contains("Holding") ||
                line.contains("Post Office")
        }
        return addrParts.take(3).joinToString(", ").trimEnd(',', ' ', '।')
    }

    private fun containsBengali(text: String): Boolean =
        text.any { it in '\u0980'..'\u09FF' }
}
