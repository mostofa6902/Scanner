package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.BookmarkAdded
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Payment
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.preferences.AppLanguage
import com.example.domain.model.ScannedCodeResult
import com.example.domain.model.SmartContentType
import com.example.localization.LocalAppStrings
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.util.SmartActionHandler
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ScanResultSheet(
    result: ScannedCodeResult,
    language: AppLanguage,
    isSaved: Boolean,
    onSaveClick: () -> Unit,
    onDismiss: () -> Unit,
    onCopyFeedback: (String) -> Unit
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showSuspiciousUrlDialog by remember { mutableStateOf(false) }
    var showWifiPassword by remember { mutableStateOf(false) }

    val contentIcon = iconForContentType(result.contentType)
    val typeLabel = if (language == AppLanguage.BENGALI) {
        result.contentType.displayNameBn
    } else {
        result.contentType.displayName
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Icon(
                        imageVector = contentIcon,
                        contentDescription = typeLabel,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .padding(12.dp)
                            .size(26.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.scanResultTitle,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                            .format(Date(result.timestampMillis)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onSaveClick,
                    modifier = Modifier.testTag("result_save_button")
                ) {
                    Icon(
                        imageVector = if (isSaved) Icons.Default.BookmarkAdded else Icons.Default.BookmarkBorder,
                        contentDescription = if (isSaved) strings.savedToHistory else strings.saveToHistory,
                        tint = if (isSaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Format & Type Chips
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    onClick = {},
                    label = { Text("${strings.formatLabel}: ${result.format.displayName}") }
                )
                AssistChip(
                    onClick = {},
                    label = { Text(typeLabel) }
                )
            }

            // URL Security Warning if suspicious
            result.urlSecurityReport?.let { urlReport ->
                if (urlReport.isSuspicious) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = Icons.Default.WarningAmber,
                                contentDescription = strings.suspiciousUrlWarningTitle,
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = strings.suspiciousUrlWarningTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    fontWeight = FontWeight.Bold
                                )
                                urlReport.warningReasons.forEach { reason ->
                                    Text(
                                        text = "• $reason",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Structured Content Details
            when {
                result.wifiDetails != null -> {
                    val wifi = result.wifiDetails
                    DetailCard {
                        DetailRow("SSID", wifi.ssid.ifBlank { "-" })
                        DetailRow("Security", wifi.securityType)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Password",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = if (wifi.password.isBlank()) "(None)"
                                    else if (showWifiPassword) wifi.password
                                    else "•".repeat(wifi.password.length.coerceAtLeast(8)),
                                    style = MaterialTheme.typography.bodyLarge.copy(fontFamily = JetBrainsMonoFontFamily)
                                )
                            }
                            if (wifi.password.isNotBlank()) {
                                IconButton(onClick = { showWifiPassword = !showWifiPassword }) {
                                    Icon(
                                        imageVector = if (showWifiPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = "Toggle password visibility"
                                    )
                                }
                            }
                        }
                    }
                }
                result.contactDetails != null -> {
                    val c = result.contactDetails
                    DetailCard {
                        if (c.name.isNotBlank()) DetailRow("Name", c.name)
                        if (c.phone.isNotBlank()) DetailRow("Phone", c.phone)
                        if (c.email.isNotBlank()) DetailRow("Email", c.email)
                        if (c.organization.isNotBlank()) DetailRow("Organization", c.organization)
                        if (c.address.isNotBlank()) DetailRow("Address", c.address)
                    }
                }
                result.paymentDetails != null -> {
                    val p = result.paymentDetails
                    DetailCard {
                        DetailRow("Provider", p.providerHint)
                        if (p.merchantOrPayee.isNotBlank()) DetailRow("Merchant / Payee", p.merchantOrPayee)
                        if (p.amount.isNotBlank()) DetailRow("Amount", "${p.amount} ${p.currency}".trim())
                    }
                }
                result.nidData != null -> {
                    val nid = result.nidData
                    DetailCard {
                        if (nid.nameEnglish.isNotBlank()) DetailRow(strings.fieldNameEn, nid.nameEnglish)
                        if (nid.nameBangla.isNotBlank()) DetailRow(strings.fieldNameBn, nid.nameBangla)
                        if (nid.nidNumber.isNotBlank()) DetailRow(strings.fieldNidNumber, nid.nidNumber)
                        if (nid.dateOfBirth.isNotBlank()) DetailRow(strings.fieldDob, nid.dateOfBirth)
                        if (nid.bloodGroup.isNotBlank()) DetailRow(strings.fieldBloodGroup, nid.bloodGroup)
                        if (nid.fatherName.isNotBlank()) DetailRow(strings.fieldFather, nid.fatherName)
                        if (nid.motherName.isNotBlank()) DetailRow(strings.fieldMother, nid.motherName)
                        if (nid.address.isNotBlank()) DetailRow(strings.fieldAddress, nid.address)
                    }
                }
                result.productOriginHint != null -> {
                    DetailCard {
                        DetailRow("GS1 Classification", result.productOriginHint)
                        DetailRow("Barcode Value", result.rawValue, mono = true)
                    }
                }
            }

            // Raw Payload Box (sanitize binary <FP>/<ds> noise for NID PDF417 barcodes)
            val displayPayload = if (result.contentType == SmartContentType.NID_SMART_CARD) {
                com.example.scanner.nid.BangladeshNidParser.sanitizeReadableBarcode(result.rawValue)
            } else {
                result.rawValue
            }
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = displayPayload,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 10,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(14.dp)
                )
            }

            // Contextual Smart Actions
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                when (result.contentType) {
                    SmartContentType.WEBSITE_URL -> {
                        val report = result.urlSecurityReport
                        Button(
                            onClick = {
                                if (report != null && report.isSuspicious) {
                                    showSuspiciousUrlDialog = true
                                } else {
                                    SmartActionHandler.openSafeWebUrl(context, report?.normalizedUrl ?: result.rawValue)
                                }
                            },
                            colors = if (report?.isSuspicious == true) {
                                ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                            } else {
                                ButtonDefaults.buttonColors()
                            },
                            modifier = Modifier.testTag("action_open_website")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(strings.openWebsite)
                        }
                    }
                    SmartContentType.PHONE_NUMBER -> {
                        Button(
                            onClick = { SmartActionHandler.dialPhone(context, result.displayTitle) },
                            modifier = Modifier.testTag("action_call")
                        ) {
                            Icon(Icons.Default.Call, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(strings.call)
                        }
                    }
                    SmartContentType.EMAIL_ADDRESS -> {
                        val email = result.emailDetails
                        Button(
                            onClick = {
                                if (email != null) SmartActionHandler.sendEmail(context, email)
                            },
                            modifier = Modifier.testTag("action_email")
                        ) {
                            Icon(Icons.Default.Email, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(strings.sendEmail)
                        }
                    }
                    SmartContentType.SMS_MESSAGE -> {
                        val sms = result.smsDetails
                        Button(
                            onClick = {
                                if (sms != null) SmartActionHandler.sendSms(context, sms)
                            },
                            modifier = Modifier.testTag("action_sms")
                        ) {
                            Icon(Icons.Default.Sms, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(strings.sendSms)
                        }
                    }
                    SmartContentType.CONTACT_VCARD -> {
                        val contact = result.contactDetails
                        Button(
                            onClick = {
                                if (contact != null) SmartActionHandler.saveContact(context, contact)
                            },
                            modifier = Modifier.testTag("action_save_contact")
                        ) {
                            Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(strings.saveContact)
                        }
                    }
                    SmartContentType.WIFI_CONFIG -> {
                        val wifi = result.wifiDetails
                        if (wifi != null && wifi.password.isNotBlank()) {
                            Button(
                                onClick = {
                                    SmartActionHandler.copyToClipboard(context, "Wi-Fi Password", wifi.password)
                                    onCopyFeedback(strings.copiedToClipboard)
                                }
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Copy Password")
                            }
                        }
                        FilledTonalButton(onClick = { SmartActionHandler.openWifiSettings(context) }) {
                            Icon(Icons.Default.Wifi, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(strings.openWifiSettings)
                        }
                    }
                    SmartContentType.PRODUCT_BARCODE, SmartContentType.PLAIN_TEXT -> {
                        FilledTonalButton(
                            onClick = { SmartActionHandler.searchWeb(context, result.rawValue) }
                        ) {
                            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(strings.searchWeb)
                        }
                    }
                    else -> Unit
                }

                FilledTonalButton(
                    onClick = {
                        SmartActionHandler.copyToClipboard(context, result.displayTitle, result.rawValue)
                        onCopyFeedback(strings.copiedToClipboard)
                    },
                    modifier = Modifier.testTag("action_copy")
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(strings.copy)
                }

                OutlinedButton(
                    onClick = {
                        SmartActionHandler.shareText(context, result.displayTitle, result.rawValue)
                    },
                    modifier = Modifier.testTag("action_share")
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(strings.share)
                }
            }

            Spacer(Modifier.height(4.dp))
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.End)
                    .testTag("result_scan_again_button")
            ) {
                Text(strings.scanAgain)
            }
        }
    }

    if (showSuspiciousUrlDialog) {
        val url = result.urlSecurityReport?.normalizedUrl ?: result.rawValue
        val canOpenHttp = url.lowercase().startsWith("http://") || url.lowercase().startsWith("https://")
        AlertDialog(
            onDismissRequest = { showSuspiciousUrlDialog = false },
            icon = { Icon(Icons.Default.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(strings.suspiciousUrlWarningTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(strings.suspiciousUrlWarningBody)
                    Text(
                        text = url,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            confirmButton = {
                if (canOpenHttp) {
                    TextButton(
                        onClick = {
                            showSuspiciousUrlDialog = false
                            SmartActionHandler.openSafeWebUrl(context, url)
                        }
                    ) {
                        Text(strings.openAnyway, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            dismissButton = {
                Button(onClick = { showSuspiciousUrlDialog = false }) {
                    Text(strings.cancel)
                }
            }
        )
    }
}

@Composable
private fun DetailCard(content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            content()
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String, mono: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = if (mono) {
                MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily)
            } else {
                MaterialTheme.typography.bodyLarge
            },
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

fun iconForContentType(type: SmartContentType): ImageVector = when (type) {
    SmartContentType.WEBSITE_URL -> Icons.Default.Language
    SmartContentType.PHONE_NUMBER -> Icons.Default.Call
    SmartContentType.EMAIL_ADDRESS -> Icons.Default.Email
    SmartContentType.WIFI_CONFIG -> Icons.Default.Wifi
    SmartContentType.CONTACT_VCARD -> Icons.Default.PersonAdd
    SmartContentType.SMS_MESSAGE -> Icons.Default.Sms
    SmartContentType.PRODUCT_BARCODE -> Icons.Default.ShoppingBag
    SmartContentType.NID_SMART_CARD -> Icons.Default.Badge
    SmartContentType.PAYMENT_QR -> Icons.Default.Payment
    SmartContentType.PLAIN_TEXT -> Icons.Default.TextFields
}
