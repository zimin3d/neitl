package com.neitl.launcher.provider

import android.Manifest
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.ContentValues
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

    fun hasWriteContactsPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CONTACTS) ==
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
        val results = ArrayList<ContactEntry>()
        val seen = HashSet<String>()

        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                null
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
        results.sortWith(
            compareByDescending<ContactEntry> { it.starred }
                .thenBy { it.name.lowercase() }
        )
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

    /**
     * Inserts a new local contact directly into Android Contacts Provider.
     * Works even when the stock Contacts app is removed. MUST be called off the main thread.
     */
    fun addContact(name: String, phone: String): Boolean {
        if (!hasWriteContactsPermission()) return false
        val cleanName = name.trim()
        val cleanPhone = phone.trim()
        if (cleanName.isEmpty() || cleanPhone.isEmpty()) return false

        val ops = ArrayList<ContentProviderOperation>(3).apply {
            add(
                ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null)
                    .build()
            )
            add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE
                    )
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, cleanName)
                    .build()
            )
            add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE
                    )
                    .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, cleanPhone)
                    .withValue(
                        ContactsContract.CommonDataKinds.Phone.TYPE,
                        ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                    )
                    .build()
            )
        }
        return try {
            context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Updates display name and phone number of an existing contact.
     * MUST be called off the main thread.
     */
    fun updateContact(contactId: Long, oldNumber: String, newName: String, newPhone: String): Boolean {
        if (!hasWriteContactsPermission()) return false
        val cleanName = newName.trim()
        val cleanPhone = newPhone.trim()
        if (cleanName.isEmpty() || cleanPhone.isEmpty()) return false

        val rawContactId = findRawContactId(contactId) ?: return false
        val ops = ArrayList<ContentProviderOperation>()

        val hasNameRow = hasDataRow(
            rawContactId,
            ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE
        )
        if (hasNameRow) {
            ops.add(
                ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                    .withSelection(
                        "${ContactsContract.Data.RAW_CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?",
                        arrayOf(
                            rawContactId.toString(),
                            ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE
                        )
                    )
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, cleanName)
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.GIVEN_NAME, cleanName)
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.MIDDLE_NAME, null)
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.FAMILY_NAME, null)
                    .build()
            )
        } else {
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawContactId)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE
                    )
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, cleanName)
                    .build()
            )
        }

        val phoneRowId = findPhoneDataId(rawContactId, oldNumber)
        if (phoneRowId != null) {
            ops.add(
                ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                    .withSelection("${ContactsContract.Data._ID} = ?", arrayOf(phoneRowId.toString()))
                    .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, cleanPhone)
                    .build()
            )
        } else {
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawContactId)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE
                    )
                    .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, cleanPhone)
                    .withValue(
                        ContactsContract.CommonDataKinds.Phone.TYPE,
                        ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                    )
                    .build()
            )
        }

        return try {
            context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Stars or unstars a contact. MUST be called off the main thread.
     */
    fun setStarred(contactId: Long, starred: Boolean): Boolean {
        if (!hasWriteContactsPermission()) return false
        return try {
            val values = ContentValues().apply {
                put(ContactsContract.Contacts.STARRED, if (starred) 1 else 0)
            }
            val uri = ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, contactId)
            context.contentResolver.update(uri, values, null, null) > 0
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Deletes a contact by contactId. MUST be called off the main thread.
     */
    fun deleteContact(contactId: Long): Boolean {
        if (!hasWriteContactsPermission()) return false
        return try {
            context.contentResolver.delete(
                ContactsContract.RawContacts.CONTENT_URI,
                "${ContactsContract.RawContacts.CONTACT_ID} = ?",
                arrayOf(contactId.toString())
            ) > 0
        } catch (_: Exception) {
            false
        }
    }

    private fun findRawContactId(contactId: Long): Long? {
        return try {
            context.contentResolver.query(
                ContactsContract.RawContacts.CONTENT_URI,
                arrayOf(ContactsContract.RawContacts._ID),
                "${ContactsContract.RawContacts.CONTACT_ID} = ? AND ${ContactsContract.RawContacts.DELETED} = 0",
                arrayOf(contactId.toString()),
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun hasDataRow(rawContactId: Long, mimeType: String): Boolean {
        return try {
            context.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf(ContactsContract.Data._ID),
                "${ContactsContract.Data.RAW_CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?",
                arrayOf(rawContactId.toString(), mimeType),
                null
            )?.use { it.moveToFirst() } ?: false
        } catch (_: Exception) {
            false
        }
    }

    private fun findPhoneDataId(rawContactId: Long, oldNumber: String): Long? {
        val targetNorm = PhoneUtils.normalize(oldNumber)
        return try {
            context.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf(ContactsContract.Data._ID, ContactsContract.CommonDataKinds.Phone.NUMBER),
                "${ContactsContract.Data.RAW_CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?",
                arrayOf(rawContactId.toString(), ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE),
                null
            )?.use { cursor ->
                var fallbackId: Long? = null
                while (cursor.moveToNext()) {
                    val rowId = cursor.getLong(0)
                    val num = cursor.getString(1).orEmpty()
                    if (fallbackId == null) fallbackId = rowId
                    if (num == oldNumber || (targetNorm.isNotEmpty() && PhoneUtils.normalize(num) == targetNorm)) {
                        return@use rowId
                    }
                }
                fallbackId
            }
        } catch (_: Exception) {
            null
        }
    }
}
