package com.example.scanner.nid

import com.example.domain.model.BangladeshNidData

/**
 * High-accuracy parser for Bangladesh Old/Laminated NID and Smart NID cards (front & back).
 * Handles Bengali/English OCR output, common OCR digit/character confusions, missing colons,
 * Bengali visarga (ঃ) separators, and XML/tagged PDF417 barcode payloads.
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
            .replace('\u0983', ':') // Bengali visarga ঃ often used as colon
            .replace('：', ':')
            .replace(Regex("\\s+"), " ")
    }

    /**
     * Fast check used by live camera ImageAnalysis to detect whether a Bangladesh NID or Smart Card
     * is currently visible in the camera frame so auto-capture can start immediately.
     */
    fun looksLikeBangladeshNid(ocrText: String, barcodeText: String = ""): Boolean {
        val upper = normalizeDigits("$ocrText\n$barcodeText").uppercase()
        if (barcodeText.isNotBlank() && ("<PIN>" in upper || ("NID" in upper && "DOB" in upper))) {
            return true
        }
        var score = 0
        val strongMarkers = listOf(
            "NATIONAL ID", "IDENTITY CARD", "BANGLADESH", "PEOPLE'S REPUBLIC",
            "NID NO", "ID NO", "DATE OF BIRTH", "BLOOD GROUP",
            "জাতীয় পরিচয়", "গণপ্রজাতন্ত্রী", "বাংলাদেশ সরকার", "জন্ম তারিখ", "রক্তের গ্রুপ"
        )
        for (marker in strongMarkers) {
            if (marker in upper) score += 2
        }
        val weakMarkers = listOf("NAME", "FATHER", "MOTHER", "ADDRESS", "নাম", "পিতা", "মাতা", "ঠিকানা")
        for (marker in weakMarkers) {
            if (marker in upper) score += 1
        }
        if (Regex("\\b(?:\\d[\\s-]?){10,17}\\b").containsMatchIn(upper)) {
            score += 2
        }
        return score >= 4
    }

    fun parse(
        ocrText: String,
        barcodeText: String = "",
        barcodeFormat: String = ""
    ): BangladeshNidData {
        val combinedLines = (ocrText.lines() + barcodeText.lines())
            .map(::normalizeLabelLine)
            .filter { it.isNotBlank() }

        val joined = combinedLines.joinToString("\n")
        val normalizedJoined = normalizeDigits(joined)

        // Check XML/tagged PDF417 barcode payload (<pin>...</pin>, <name>...</name>, NM:, etc.)
        val xmlPin = extractXmlTag(barcodeText, "pin") ?: extractXmlTag(barcodeText, "nid")
            ?: extractKeyedToken(barcodeText, listOf("PIN", "NID"))
        val xmlName = extractXmlTag(barcodeText, "name")
            ?: extractKeyedToken(barcodeText, listOf("NM"))
        val xmlDob = extractXmlTag(barcodeText, "DOB") ?: extractXmlTag(barcodeText, "dob")
            ?: extractKeyedToken(barcodeText, listOf("DB", "DOB"))
        val xmlFather = extractXmlTag(barcodeText, "father")
            ?: extractKeyedToken(barcodeText, listOf("FN"))
        val xmlMother = extractXmlTag(barcodeText, "mother")
            ?: extractKeyedToken(barcodeText, listOf("MN"))
        val xmlAddress = extractXmlTag(barcodeText, "address")
            ?: extractKeyedToken(barcodeText, listOf("AD"))
        val xmlBlood = extractXmlTag(barcodeText, "blood")
            ?: extractKeyedToken(barcodeText, listOf("BG"))

        val nidNumber = (xmlPin?.let(::normalizeDigits)?.let(::formatNidFromRaw)
            ?: extractNidNumber(combinedLines, normalizedJoined)).trim()
        val dob = (xmlDob?.let(::normalizeDigits) ?: extractDateOfBirth(combinedLines, normalizedJoined)).trim()
        val bloodGroup = (xmlBlood ?: extractBloodGroup(normalizedJoined)).trim()
        val nameBangla = extractBanglaName(combinedLines).trim()
        val nameEnglish = (xmlName ?: extractEnglishName(combinedLines)).trim()
        val fatherName = (xmlFather ?: extractParentName(combinedLines, isFather = true)).trim()
        val motherName = (xmlMother ?: extractParentName(combinedLines, isFather = false)).trim()
        val address = (xmlAddress ?: extractAddress(combinedLines)).trim()

        val cardHint = when {
            nidNumber.replace(" ", "").length == 10 ||
                "SMART" in normalizedJoined.uppercase() ||
                "NID NO" in normalizedJoined.uppercase() -> "Smart NID Card"
            nidNumber.replace(" ", "").length in setOf(13, 17) ||
                "ID NO" in normalizedJoined.uppercase() -> "National ID Card"
            else -> "Bangladesh NID"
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
        val regex = Regex("<$tag>(.*?)</$tag>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        return regex.find(text)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
    }

    private fun extractKeyedToken(text: String, keys: List<String>): String? {
        if (text.isBlank()) return null
        for (line in text.lines()) {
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
            "(?:NID\\s*No\\.?|ID\\s*NO\\.?|NID|এনআইডি|পরিচয়পত্র\\s*নং|পরিচয়পত্র\\s*নং|নম্বর)\\s*[:\\-]?\\s*([A-Za-z0-9০-৯\\s\\-]{0,24})$",
            RegexOption.IGNORE_CASE
        )

        // Check label line and adjacent line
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
            "\\b([0-9OIlS]{1,2}[\\s\\-/]+(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Sept|Oct|Nov|Dec)[a-z]*[\\s,\\-/]+[0-9OIl]{4})\\b",
            RegexOption.IGNORE_CASE
        )
        val numericRegex = Regex("\\b([0-9OIl]{1,2}[/\\-.][0-9OIl]{1,2}[/\\-.](?:19|20)[0-9OIl]{2})\\b")

        for (i in lines.indices) {
            val lineNorm = normalizeDigits(lines[i])
            if (lineNorm.contains("Birth", true) ||
                lineNorm.contains("DOB", true) ||
                lines[i].contains("জন্ম")
            ) {
                val window = listOfNotNull(lineNorm, lines.getOrNull(i + 1)?.let(::normalizeDigits)).joinToString(" ")
                monthRegex.find(window)?.groupValues?.getOrNull(1)?.let { return normalizeDobText(it) }
                numericRegex.find(window)?.groupValues?.getOrNull(1)?.let { return normalizeDobText(it) }
                parseBengaliDate(window)?.let { return it }
            }
        }

        monthRegex.find(normalizedJoined)?.groupValues?.getOrNull(1)?.let { return normalizeDobText(it) }
        numericRegex.find(normalizedJoined)?.groupValues?.getOrNull(1)?.let { return normalizeDobText(it) }
        return parseBengaliDate(normalizedJoined).orEmpty()
    }

    private fun normalizeDobText(raw: String): String {
        val parts = raw.trim().split(Regex("\\s+"))
        if (parts.size == 3 && parts[1].any { it.isLetter() }) {
            val day = fixOcrDigitsInNumericToken(parts[0]).filter { it.isDigit() }.padStart(2, '0')
            val month = parts[1].replace(",", "").take(3).lowercase().replaceFirstChar { it.uppercase() }
            val year = fixOcrDigitsInNumericToken(parts[2]).filter { it.isDigit() }
            return "$day $month $year".trim()
        }
        return fixOcrDigitsInNumericToken(raw).trim()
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
            "(?:Blood\\s*Group|রক্তের\\s*গ্রুপ)\\s*[:\\-]?\\s*(AB|A|B|O|0|8)\\s*([+-]|pos|neg|ve\\+|ve-|\\+ve|-ve)?",
            RegexOption.IGNORE_CASE
        ).find(normalizedText)
        if (labeled != null) {
            val rawGroup = labeled.groupValues[1].uppercase()
            val group = when (rawGroup) {
                "0" -> "O"
                "8" -> "B"
                else -> rawGroup
            }
            val signRaw = labeled.groupValues[2].lowercase()
            val sign = if (signRaw.contains("-") || signRaw.contains("neg")) "-" else "+"
            return "$group$sign"
        }

        val standalone = Regex("\\b(AB|A|B|O)\\s*([+-])(?:ve)?\\b").find(normalizedText)
        if (standalone != null) {
            return "${standalone.groupValues[1].uppercase()}${standalone.groupValues[2]}"
        }
        return ""
    }

    private fun extractEnglishName(lines: List<String>): String {
        val ignoredHeaders = listOf(
            "GOVERNMENT", "PEOPLE", "REPUBLIC", "BANGLADESH", "NATIONAL",
            "IDENTITY", "ID CARD", "NID", "BIRTH", "BLOOD", "ISSUE", "ADDRESS",
            "FATHER", "MOTHER", "SIGNATURE", "PLACE"
        )

        for (i in lines.indices) {
            val line = lines[i]
            val match = Regex("^Name\\s*[:\\-]?\\s*(.*)$", RegexOption.IGNORE_CASE).find(line)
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
                isValidEnglishPersonName(candidate, ignoredHeaders)
        }.orEmpty()
    }

    private fun isValidEnglishPersonName(value: String, ignoredHeaders: List<String>): Boolean {
        val upper = value.uppercase()
        if (ignoredHeaders.any { it in upper }) return false
        if (value.any { it.isDigit() }) return false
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
            val match = Regex("^নাম\\s*[:\\-|।]?\\s*(.*)$").find(line)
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
            listOf("পিতা", "স্বামী", "Father's Name", "Father Name", "Father")
        } else {
            listOf("মাতা", "Mother's Name", "Mother Name", "Mother")
        }

        for (i in lines.indices) {
            val line = lines[i]
            for (kw in keywords) {
                val regex = Regex("^.*?${Regex.escape(kw)}\\s*[:\\-|।]?\\s*(.*)$", RegexOption.IGNORE_CASE)
                val match = regex.find(line)
                if (match != null) {
                    val value = match.groupValues[1].trim()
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
            "nid no", "place of birth", "জন্মস্থান", "স্বাক্ষর", "signature"
        )
        for (i in lines.indices) {
            val line = lines[i]
            val match = Regex("^(?:ঠিকানা|Address)\\s*[:\\-|।]?\\s*(.*)$", RegexOption.IGNORE_CASE).find(line)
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
        return ""
    }

    private fun containsBengali(text: String): Boolean =
        text.any { it in '\u0980'..'\u09FF' }
}
