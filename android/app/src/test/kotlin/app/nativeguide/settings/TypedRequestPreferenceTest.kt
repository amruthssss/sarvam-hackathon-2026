package app.nativeguide.settings

import android.content.SharedPreferences
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Spec 14.1: "Type my request instead of speaking" is a plain boolean preference, off by default. */
class TypedRequestPreferenceTest {
    /** SharedPreferences over a map, holding values with their own types. */
    private class MapPrefs : SharedPreferences {
        val values = LinkedHashMap<String, Any?>()

        override fun getAll(): Map<String, *> = values

        override fun getString(key: String, defValue: String?): String? = values[key] as? String ?: defValue

        override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? = defValues

        override fun getInt(key: String, defValue: Int): Int = values[key] as? Int ?: defValue

        override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue

        override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue

        /** Like the platform's: a stored value of another type throws ClassCastException. */
        override fun getBoolean(key: String, defValue: Boolean): Boolean = if (key in values) values[key] as Boolean else defValue

        override fun contains(key: String): Boolean = key in values

        override fun edit(): SharedPreferences.Editor = Editor()

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit

        inner class Editor : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private val removals = mutableSetOf<String>()

            override fun putString(key: String, value: String?) = apply { pending[key] = value }

            override fun putStringSet(key: String, values: Set<String>?) = apply { pending[key] = values }

            override fun putInt(key: String, value: Int) = apply { pending[key] = value }

            override fun putLong(key: String, value: Long) = apply { pending[key] = value }

            override fun putFloat(key: String, value: Float) = apply { pending[key] = value }

            override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }

            override fun remove(key: String) = apply { removals += key }

            override fun clear() = apply { removals += values.keys }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                removals.forEach { values.remove(it) }
                values.putAll(pending)
            }
        }
    }

    @Test
    fun offByDefaultAndStoredAsAPlainBoolean() {
        val prefs = MapPrefs()
        val setting = TypedRequestPreference(prefs)
        assertFalse(setting.get())
        setting.set(true)
        assertTrue(setting.get())
        assertEquals(mapOf("typed_requests" to true), prefs.values) // a boolean, under its own plain name
        setting.set(false)
        assertFalse(setting.get())
        assertEquals(false, prefs.values["typed_requests"])
    }

    @Test
    fun anythingElseStoredReadsAsOff() {
        val prefs = MapPrefs()
        prefs.values["typed_requests"] = "true" // not a boolean
        assertFalse(TypedRequestPreference(prefs).get())
    }
}
