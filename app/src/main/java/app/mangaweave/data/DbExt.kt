package app.mangaweave.data

import android.database.Cursor

internal fun Cursor.str(name: String): String = getString(getColumnIndexOrThrow(name)) ?: ""

internal fun Cursor.strOr(name: String, fallback: String = ""): String {
    val index = getColumnIndex(name)
    if (index < 0 || isNull(index)) return fallback
    return getString(index) ?: fallback
}

internal fun Cursor.long(name: String): Long {
    val index = getColumnIndexOrThrow(name)
    return if (isNull(index)) 0L else getLong(index)
}

internal fun Cursor.longOr(name: String, fallback: Long = 0L): Long {
    val index = getColumnIndex(name)
    if (index < 0 || isNull(index)) return fallback
    return getLong(index)
}

internal fun Cursor.int(name: String): Int {
    val index = getColumnIndexOrThrow(name)
    return if (isNull(index)) 0 else getInt(index)
}

internal fun Cursor.intOr(name: String, fallback: Int = 0): Int {
    val index = getColumnIndex(name)
    if (index < 0 || isNull(index)) return fallback
    return getInt(index)
}

internal fun Cursor.bool(name: String): Boolean = int(name) != 0
