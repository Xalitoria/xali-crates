package mc.xalitoria.crates.paper.external

import com.nexomc.nexo.glyphs.GlyphTag
import com.nexomc.nexo.glyphs.ShiftTag
import dev.lone.itemsadder.api.FontImages.FontImageWrapper
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.Bukkit

/**
 * Isolated optional hooks expanding Nexo (`<glyph:id>`, `<shift:n>`) and ItemsAdder
 * (`:namespace:id:`, `:offset_n:`, `%img_id%`, `%img_offset_n%`, `<glyph:id>`, `<shift:n>`)
 * font tags inside server-authored inventory titles. Neither plugin's classes are touched unless enabled.
 */
object TitleTags {
    fun expand(text: String): String {
        if (text.isEmpty()) return text
        var result = text
        val pm = runCatching { Bukkit.getPluginManager() }.getOrNull() ?: return result
        if (pm.isPluginEnabled("Nexo") && '<' in result) {
            result = runCatching { NexoTitleBridge.expand(result) }.getOrDefault(result)
        }
        if (pm.isPluginEnabled("ItemsAdder") && (':' in result || '<' in result || '%' in result)) {
            result = runCatching { ItemsAdderTitleBridge.expand(result) }.getOrDefault(result)
        }
        return result
    }
}

private object NexoTitleBridge {
    private val TAG = Regex("<(?:shift|glyph):[^>]+>")
    private val MINI = MiniMessage.miniMessage()

    fun expand(text: String): String {
        if (!TAG.containsMatchIn(text)) return text
        return try {
            TAG.replace(text) { match ->
                val tag = match.value
                val resolver = if (tag.startsWith("<shift")) ShiftTag.RESOLVER else GlyphTag.RESOLVER
                try {
                    MINI.serialize(MINI.deserialize(tag, resolver))
                } catch (_: RuntimeException) {
                    tag
                }
            }
        } catch (_: LinkageError) {
            text
        }
    }
}

private object ItemsAdderTitleBridge {
    private val SHIFT_TAG = Regex("<(?:shift|s):(-?\\d+)>", RegexOption.IGNORE_CASE)
    private val IMG_OFFSET = Regex("%img_offset_(-?\\d+)%", RegexOption.IGNORE_CASE)
    private val COLON_OFFSET = Regex(":offset_(-?\\d+):", RegexOption.IGNORE_CASE)
    private val GLYPH_TAG = Regex("<(?:glyph|g|image):([^<>\\s]+)>", RegexOption.IGNORE_CASE)
    private val IMG_PLACEHOLDER = Regex("%img_([^%\\s]+)%", RegexOption.IGNORE_CASE)
    private val COLON_GLYPH = Regex(":[A-Za-z0-9_.-]+(?::[A-Za-z0-9_.-]+)?:")

    fun expand(text: String): String = try {
        var result = text
        val replaceShift: (MatchResult) -> CharSequence = { match ->
            val pixels = match.groupValues[1].toIntOrNull()
            if (pixels != null) offsetString(pixels) ?: match.value else match.value
        }
        if ('<' in result) result = SHIFT_TAG.replace(result, replaceShift)
        if ('%' in result) result = IMG_OFFSET.replace(result, replaceShift)
        if (':' in result) result = COLON_OFFSET.replace(result, replaceShift)
        if ('<' in result) {
            result = GLYPH_TAG.replace(result) { match ->
                glyphString(match.groupValues[1].trim()) ?: match.value
            }
        }
        if ('%' in result) {
            result = IMG_PLACEHOLDER.replace(result) { match ->
                glyphString(match.groupValues[1].trim()) ?: match.value
            }
        }
        if (':' in result && COLON_GLYPH.containsMatchIn(result)) {
            result = FontImageWrapper.replaceFontImages(result)
        }
        result
    } catch (_: LinkageError) {
        text
    } catch (_: RuntimeException) {
        text
    }

    private fun offsetString(pixels: Int): String? = runCatching {
        FontImageWrapper.applyPixelsOffsetToString("", pixels)?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun glyphString(id: String): String? = runCatching {
        val wrapper = FontImageWrapper(id)
        if (wrapper.exists()) wrapper.string?.takeIf { it.isNotEmpty() } else null
    }.getOrNull()
}
