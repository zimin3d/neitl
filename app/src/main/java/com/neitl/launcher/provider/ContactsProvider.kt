package com.neitl.launcher.provider

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CallLog
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.neitl.launcher.data.CallDirection
import com.neitl.launcher.data.CallLogEntry
import com.neitl.launcher.data.ContactEntry
import com.neitl.launcher.util.PhoneUtils

class ContactsProvider(private val context: Context) {

    fun hasContactsPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    fun hasCallLogPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) ==
            PackageManager.PERMISSION_GRANTED

    fun hasCallPhonePermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Loads device contacts deduplicated by (contactId, normalizedNumber), starred first.
     * MUST be called off the main thread.
     */
    fun loadContacts(limit: Int = 500): List<ContactEntry> {
        if (!hasContactsPermission()) return emptyList()

        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.STARRED
        )
        val sortOrder =
            "${ContactsContract.CommonDataKinds.Phone.STARRED} DESC, " +
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} COLLATE NOCASE ASC"

        val results = ArrayList<ContactEntry>()
        val seen = HashSet<String>()

        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                sortOrder
            )?.use { cursor ->
                while (cursor.moveToNext() && results.size < limit) {
                    val contactId = cursor.getLong(0)
                    val lookupKey = cursor.getString(1).orEmpty()
                    val name = cursor.getString(2)?.trim().orEmpty()
                    val rawNumber = cursor.getString(3)?.trim().orEmpty()
                    val starred = cursor.getInt(4) != 0
                    val norm = PhoneUtils.normalize(rawNumber)
                    if (norm.isEmpty()) continue

                    val dedupKey = "$contactId|$norm"
                    if (!seen.add(dedupKey)) continue

                    results.add(
                        ContactEntry(
                            id = contactId,
                            lookupKey = lookupKey,
                            name = name.ifEmpty { PhoneUtils.formatNumber(norm) },
                            number = rawNumber,
                            normalizedNumber = norm,
                            starred = starred
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        return results
    }

    /**
     * Loads recent call log entries ordered newest first.
     * MUST be called off the main thread.
     */
    fun loadRecentCalls(limit: Int = 60): List<CallLogEntry> {
        if (!hasCallLogPermission()) return emptyList()

        val projection = arrayOf(
            CallLog.Calls._ID,
            CallLog.Calls.NUMBER,
            CallLog.Calls.CACHED_NAME,
            CallLog.Calls.TYPE,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION
        )
        val sortOrder = "${CallLog.Calls.DATE} DESC"

        val results = ArrayList<CallLogEntry>()
        try {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                null,
                null,
                sortOrder
            )?.use { cursor ->
                while (cursor.moveToNext() && results.size < limit) {
                    val id = cursor.getLong(0)
                    val number = cursor.getString(1)?.trim().orEmpty()
                    val cachedName = cursor.getString(2)?.trim().orEmpty()
                    val type = cursor.getInt(3)
                    val dateMs = cursor.getLong(4)
                    val durationSec = cursor.getLong(5)

                    val direction = when (type) {
                        CallLog.Calls.INCOMING_TYPE -> CallDirection.INCOMING
                        CallLog.Calls.OUTGOING_TYPE -> CallDirection.OUTGOING
                        CallLog.Calls.MISSED_TYPE, CallLog.Calls.REJECTED_TYPE -> CallDirection.MISSED
                        else -> CallDirection.OTHER
                    }

                    results.add(
                        CallLogEntry(
                            id = id,
                            number = number,
                            cachedName = cachedName,
                            direction = direction,
                            timestampMillis = dateMs,
                            durationSec = durationSec
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        return results
    }
}
