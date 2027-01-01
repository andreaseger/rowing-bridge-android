package io.a6.rowingbridge

import android.content.SharedPreferences

class FakePreferences(
    vararg saved: Pair<String, Any>,
) : SharedPreferences {
    private val values = mutableMapOf<String, Any?>(*saved)

    override fun getAll(): Map<String, *> = values

    override fun contains(key: String) = key in values

    override fun getString(
        key: String,
        default: String?,
    ) = values[key] as String? ?: default

    override fun getInt(
        key: String,
        default: Int,
    ) = values[key] as Int? ?: default

    override fun getBoolean(
        key: String,
        default: Boolean,
    ) = values[key] as Boolean? ?: default

    override fun getStringSet(
        key: String,
        default: Set<String>?,
    ) = throw UnsupportedOperationException()

    override fun getLong(
        key: String,
        default: Long,
    ) = throw UnsupportedOperationException()

    override fun getFloat(
        key: String,
        default: Float,
    ) = throw UnsupportedOperationException()

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener,
    ) = Unit

    override fun edit(): SharedPreferences.Editor = Editor()

    private inner class Editor : SharedPreferences.Editor {
        private fun put(
            key: String,
            value: Any?,
        ) = apply { if (value == null) values -= key else values[key] = value }

        override fun putString(
            key: String,
            value: String?,
        ) = put(key, value)

        override fun putStringSet(
            key: String,
            value: Set<String>?,
        ) = put(key, value)

        override fun putInt(
            key: String,
            value: Int,
        ) = put(key, value)

        override fun putLong(
            key: String,
            value: Long,
        ) = put(key, value)

        override fun putFloat(
            key: String,
            value: Float,
        ) = put(key, value)

        override fun putBoolean(
            key: String,
            value: Boolean,
        ) = put(key, value)

        override fun remove(key: String) = put(key, null)

        override fun clear() = apply { values.clear() }

        override fun commit() = true

        override fun apply() = Unit
    }
}
