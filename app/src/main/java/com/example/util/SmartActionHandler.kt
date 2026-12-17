package com.example.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Settings
import com.example.domain.model.ContactDetails
import com.example.domain.model.EmailDetails
import com.example.domain.model.SmsDetails
import java.net.URLEncoder

object SmartActionHandler {

    fun copyToClipboard(context: Context, label: String, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    fun openSafeWebUrl(context: Context, url: String): Boolean {
        val lower = url.trim().lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return false
        }
        return launchIntent(context, Intent(Intent.ACTION_VIEW, Uri.parse(url.trim())))
    }

    fun searchWeb(context: Context, query: String): Boolean {
        val encoded = runCatching { URLEncoder.encode(query, "UTF-8") }.getOrDefault(query)
        val uri = Uri.parse("https://www.google.com/search?q=$encoded")
        return launchIntent(context, Intent(Intent.ACTION_VIEW, uri))
    }

    fun dialPhone(context: Context, phone: String): Boolean {
        val clean = phone.removePrefix("tel:").trim()
        return launchIntent(context, Intent(Intent.ACTION_DIAL, Uri.parse("tel:$clean")))
    }

    fun sendSms(context: Context, sms: SmsDetails): Boolean {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${sms.phoneNumber}")).apply {
            if (sms.message.isNotBlank()) putExtra("sms_body", sms.message)
        }
        return launchIntent(context, intent)
    }

    fun sendEmail(context: Context, email: EmailDetails): Boolean {
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:${email.address}")
            if (email.subject.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, email.subject)
            if (email.body.isNotBlank()) putExtra(Intent.EXTRA_TEXT, email.body)
        }
        return launchIntent(context, intent)
    }

    fun saveContact(context: Context, contact: ContactDetails): Boolean {
        val intent = Intent(ContactsContract.Intents.Insert.ACTION).apply {
            type = ContactsContract.RawContacts.CONTENT_TYPE
            if (contact.name.isNotBlank()) putExtra(ContactsContract.Intents.Insert.NAME, contact.name)
            if (contact.phone.isNotBlank()) putExtra(ContactsContract.Intents.Insert.PHONE, contact.phone)
            if (contact.email.isNotBlank()) putExtra(ContactsContract.Intents.Insert.EMAIL, contact.email)
            if (contact.organization.isNotBlank()) putExtra(ContactsContract.Intents.Insert.COMPANY, contact.organization)
            if (contact.address.isNotBlank()) putExtra(ContactsContract.Intents.Insert.POSTAL, contact.address)
        }
        return launchIntent(context, intent)
    }

    fun openWifiSettings(context: Context): Boolean {
        return launchIntent(context, Intent(Settings.ACTION_WIFI_SETTINGS))
    }

    fun shareText(context: Context, title: String, text: String): Boolean {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooser = Intent.createChooser(sendIntent, title)
        return launchIntent(context, chooser)
    }

    fun openAppSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        )
        launchIntent(context, intent)
    }

    private fun launchIntent(context: Context, intent: Intent): Boolean {
        return runCatching {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
