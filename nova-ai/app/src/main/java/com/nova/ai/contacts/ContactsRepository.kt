package com.nova.ai.contacts

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class CallLogEntry(val number: String, val name: String?, val timestamp: Long, val type: Int, val durationSec: Long)

@Singleton
class ContactsRepository @Inject constructor(@ApplicationContext private val context: Context) {
    @Volatile private var cache: Pair<Long, List<Contact>>? = null

    private fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED

    suspend fun all(forceRefresh: Boolean = false): List<Contact> = withContext(Dispatchers.IO) {
        if (!granted(Manifest.permission.READ_CONTACTS)) throw SecurityException("READ_CONTACTS")
        cache?.let { (t, list) -> if (!forceRefresh && System.currentTimeMillis() - t < 60_000) return@withContext list }
        val phones = HashMap<Long, MutableList<PhoneNumber>>()
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID, ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.LABEL,
                ContactsContract.CommonDataKinds.Phone.IS_PRIMARY,
            ), null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val number = c.getString(1) ?: continue
                val label = ContactsContract.CommonDataKinds.Phone.getTypeLabel(context.resources, c.getInt(2), c.getString(3)).toString()
                phones.getOrPut(id) { mutableListOf() }.add(PhoneNumber(number, label, c.getInt(4) != 0))
            }
        }
        val nicknames = HashMap<Long, String>()
        context.contentResolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data.CONTACT_ID, ContactsContract.CommonDataKinds.Nickname.NAME),
            "${ContactsContract.Data.MIMETYPE} = ?", arrayOf(ContactsContract.CommonDataKinds.Nickname.CONTENT_ITEM_TYPE), null,
        )?.use { c -> while (c.moveToNext()) c.getString(1)?.let { nicknames[c.getLong(0)] = it } }

        val out = mutableListOf<Contact>()
        context.contentResolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY, ContactsContract.Contacts.STARRED, ContactsContract.Contacts.TIMES_CONTACTED),
            "${ContactsContract.Contacts.HAS_PHONE_NUMBER} = 1", null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val name = c.getString(1) ?: continue
                out += Contact(id, name, phones[id].orEmpty().distinctBy { it.number.filter(Char::isDigit) }, c.getInt(2) == 1, c.getInt(3), nicknames[id])
            }
        }
        cache = System.currentTimeMillis() to out
        out
    }

    suspend fun emails(contactId: Long): List<String> = withContext(Dispatchers.IO) {
        if (!granted(Manifest.permission.READ_CONTACTS)) throw SecurityException("READ_CONTACTS")
        val out = mutableListOf<String>()
        context.contentResolver.query(ContactsContract.CommonDataKinds.Email.CONTENT_URI, arrayOf(ContactsContract.CommonDataKinds.Email.ADDRESS),
            "${ContactsContract.CommonDataKinds.Email.CONTACT_ID} = ?", arrayOf(contactId.toString()), null)?.use { c -> while (c.moveToNext()) c.getString(0)?.let(out::add) }
        out
    }

    suspend fun resolve(query: String): ContactResolution = ContactMatcher.resolve(query, all())

    suspend fun missedCalls(sinceMs: Long): List<CallLogEntry> = withContext(Dispatchers.IO) {
        if (!granted(Manifest.permission.READ_CALL_LOG)) throw SecurityException("READ_CALL_LOG")
        val out = mutableListOf<CallLogEntry>()
        context.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.DATE, CallLog.Calls.TYPE, CallLog.Calls.DURATION),
            "${CallLog.Calls.TYPE} = ? AND ${CallLog.Calls.DATE} >= ?", arrayOf(CallLog.Calls.MISSED_TYPE.toString(), sinceMs.toString()),
            "${CallLog.Calls.DATE} DESC",
        )?.use { c -> while (c.moveToNext()) out += CallLogEntry(c.getString(0) ?: "", c.getString(1), c.getLong(2), c.getInt(3), c.getLong(4)) }
        out
    }

    /**
     * Places a call through the Telecom framework when CALL_PHONE is granted (only after NOVA's approval
     * step). TelecomManager.placeCall works from the NOVA LIVE foreground service without launching an
     * activity. Without the permission the dialer is opened pre-filled so the user presses call.
     * Returns true if the call was handed to Telecom.
     */
    @android.annotation.SuppressLint("MissingPermission")
    fun call(number: String): Boolean {
        val uri = Uri.fromParts("tel", number, null)
        if (granted(Manifest.permission.CALL_PHONE)) {
            val telecom = context.getSystemService(android.telecom.TelecomManager::class.java)
            if (telecom != null) { telecom.placeCall(uri, android.os.Bundle()); return true }
        }
        context.startActivity(Intent(Intent.ACTION_DIAL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return false
    }
}
