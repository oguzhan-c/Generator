// ReportJson.kt: .cfxreport dosyasını yazmak: .NET'in girintili JSON biçimiyle aynı (diff'te yalnızca değişen satırlar görünür).
package com.canfx.canfxgen.report

/**
 * Ağacı .NET'in (System.Text.Json, WriteIndented, gevşek kaçış) yazdığı biçimde yazar: iki boşluk girinti,
 * `"anahtar": değer`, boş dizi `[]`, boş nesne `{}`, tam sayılar `.0` olmadan, Türkçe karakterler kaçışsız.
 * Anahtarların sırası korunur (okuyucu LinkedHashMap verir): tasarımcı yalnızca değiştirdiği değerleri değiştirir.
 */
internal object ReportJson {
    fun write(value: Any?): String = StringBuilder().also { write(it, value, 0) }.append('\n').toString()

    private fun write(out: StringBuilder, value: Any?, depth: Int) {
        when (value) {
            null -> out.append("null")
            is Boolean -> out.append(value.toString())
            is Number -> out.append(number(value.toDouble()))
            is String -> string(out, value)
            is Map<*, *> -> {
                if (value.isEmpty()) { out.append("{}"); return }
                out.append("{\n")
                value.entries.forEachIndexed { index, (key, item) ->
                    indent(out, depth + 1)
                    string(out, key.toString())
                    out.append(": ")
                    write(out, item, depth + 1)
                    if (index < value.size - 1) out.append(',')
                    out.append('\n')
                }
                indent(out, depth)
                out.append('}')
            }
            is List<*> -> {
                if (value.isEmpty()) { out.append("[]"); return }
                out.append("[\n")
                value.forEachIndexed { index, item ->
                    indent(out, depth + 1)
                    write(out, item, depth + 1)
                    if (index < value.size - 1) out.append(',')
                    out.append('\n')
                }
                indent(out, depth)
                out.append(']')
            }
            else -> string(out, value.toString())
        }
    }

    /** 10.0 → 10, 12.5 → 12.5 (milimetreler yuvarlanmış gelir: 0.1 mm). */
    fun number(value: Double): String {
        if (value.isNaN() || value.isInfinite()) return "0"
        val rounded = Math.round(value * 1000.0) / 1000.0
        return if (rounded == Math.rint(rounded) && Math.abs(rounded) < 1e15) rounded.toLong().toString() else rounded.toBigDecimal().stripTrailingZeros().toPlainString()
    }

    private fun string(out: StringBuilder, text: String) {
        out.append('"')
        for (c in text) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c < ' ' -> out.append(String.format("\\u%04X", c.code))
                else -> out.append(c)
            }
        }
        out.append('"')
    }

    private fun indent(out: StringBuilder, depth: Int) {
        repeat(depth) { out.append("  ") }
    }
}

// ---------------------------------------------------------------- ağaç yardımcıları (okuyucu LinkedHashMap / ArrayList verir)

@Suppress("UNCHECKED_CAST")
internal fun Any?.mutableObj(): MutableMap<String, Any?>? = this as? MutableMap<String, Any?>

@Suppress("UNCHECKED_CAST")
internal fun Any?.mutableArr(): MutableList<Any?>? = this as? MutableList<Any?>

internal fun Map<String, Any?>.num(key: String, default: Double = 0.0): Double = (this[key] as? Number)?.toDouble() ?: default

internal fun Map<String, Any?>.flag(key: String, default: Boolean = false): Boolean = this[key] as? Boolean ?: default

internal fun Map<String, Any?>.text(key: String): String? = this[key] as? String

/** Milimetreyi 0.1 mm'ye yuvarlar (dosyada 12.300000001 gibi değerler olmasın). */
internal fun mm(value: Double): Double = Math.round(value * 10.0) / 10.0
