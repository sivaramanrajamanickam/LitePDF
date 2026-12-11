package app.litepdf.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.litepdf.compress.Preset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore("settings")

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class TriState {
    AUTO, ON, OFF;
    fun resolve(auto: Boolean) = when (this) { AUTO -> auto; ON -> true; OFF -> false }
}
enum class ReaderFont(val label: String) { SERIF("Serif"), SANS("Sans"), MONO("Mono") }

data class Settings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val nightPages: Boolean = true,
    val lowMemoryMode: TriState = TriState.AUTO,
    val cacheSizeMb: Int = 150,
    val defaultPreset: Preset = Preset.BALANCED,
    val readerFontSize: Float = 18f,
    val readerFont: ReaderFont = ReaderFont.SERIF,
    val readerLineSpacing: Float = 1.5f,
    val ttsSpeed: Float = 1.0f,
    val ttsVoice: String = "",
    val keepScreenOn: Boolean = true,
)

class SettingsStore(private val context: Context) {
    private object K {
        val theme = stringPreferencesKey("theme")
        val nightPages = booleanPreferencesKey("night_pages")
        val lowMem = stringPreferencesKey("low_mem")
        val cache = intPreferencesKey("cache_mb")
        val preset = stringPreferencesKey("preset")
        val fontSize = floatPreferencesKey("font_size")
        val font = stringPreferencesKey("font")
        val lineSpacing = floatPreferencesKey("line_spacing")
        val ttsSpeed = floatPreferencesKey("tts_speed")
        val ttsVoice = stringPreferencesKey("tts_voice")
        val keepOn = booleanPreferencesKey("keep_on")
    }

    val flow: Flow<Settings> = context.dataStore.data
        .catch { emit(androidx.datastore.preferences.core.emptyPreferences()) }
        .map { it.toSettings() }

    suspend fun current(): Settings = flow.first()

    private fun Preferences.toSettings(): Settings {
        val d = Settings()
        return Settings(
            theme = enumOr(this[K.theme], d.theme),
            nightPages = this[K.nightPages] ?: d.nightPages,
            lowMemoryMode = enumOr(this[K.lowMem], d.lowMemoryMode),
            cacheSizeMb = this[K.cache] ?: d.cacheSizeMb,
            defaultPreset = enumOr(this[K.preset], d.defaultPreset),
            readerFontSize = this[K.fontSize] ?: d.readerFontSize,
            readerFont = enumOr(this[K.font], d.readerFont),
            readerLineSpacing = this[K.lineSpacing] ?: d.readerLineSpacing,
            ttsSpeed = this[K.ttsSpeed] ?: d.ttsSpeed,
            ttsVoice = this[K.ttsVoice] ?: d.ttsVoice,
            keepScreenOn = this[K.keepOn] ?: d.keepScreenOn,
        )
    }

    suspend fun update(change: (Settings) -> Settings) {
        context.dataStore.edit { p ->
            val s = change(p.toSettings())
            p[K.theme] = s.theme.name
            p[K.nightPages] = s.nightPages
            p[K.lowMem] = s.lowMemoryMode.name
            p[K.cache] = s.cacheSizeMb
            p[K.preset] = s.defaultPreset.name
            p[K.fontSize] = s.readerFontSize
            p[K.font] = s.readerFont.name
            p[K.lineSpacing] = s.readerLineSpacing
            p[K.ttsSpeed] = s.ttsSpeed
            p[K.ttsVoice] = s.ttsVoice
            p[K.keepOn] = s.keepScreenOn
        }
    }
}

private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
    name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: default
