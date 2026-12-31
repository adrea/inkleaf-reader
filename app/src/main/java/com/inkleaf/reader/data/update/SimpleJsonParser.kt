package com.inkleaf.reader.data.update

/**
 * Lightweight, zero-dependency RFC 8259 JSON parser implemented in pure Kotlin so JSON parsing
 * works identically on Android and in plain JVM unit tests without reflection or ProGuard rules.
 */
internal object SimpleJsonParser {

    fun parseObject(input: String): Map<String, Any?> {
        val parser = Parser(input)
        val value = parser.parseValue()
        parser.skipWhitespace()
        if (!parser.isAtEnd()) {
            throw IllegalArgumentException("JSON 内容末尾包含多余字符")
        }
        @Suppress("UNCHECKED_CAST")
        return value as? Map<String, Any?>
            ?: throw IllegalArgumentException("JSON 根节点不是对象")
    }

    private class Parser(private val text: String) {
        private var index = 0

        fun isAtEnd(): Boolean = index >= text.length

        fun skipWhitespace() {
            while (index < text.length && text[index].isJsonWhitespace()) {
                index++
            }
        }

        fun parseValue(): Any? {
            skipWhitespace()
            if (isAtEnd()) throw IllegalArgumentException("JSON 意外结束")
            return when (val ch = text[index]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("JSON 包含非法字符 '$ch' (位置 $index)")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            expect('{')
            skipWhitespace()
            val result = LinkedHashMap<String, Any?>()
            if (peek() == '}') {
                index++
                return result
            }
            while (true) {
                skipWhitespace()
                if (peek() != '"') {
                    throw IllegalArgumentException("JSON 对象键必须为字符串 (位置 $index)")
                }
                val key = parseString()
                skipWhitespace()
                expect(':')
                val value = parseValue()
                result[key] = value
                skipWhitespace()
                when (peek()) {
                    ',' -> index++
                    '}' -> {
                        index++
                        return result
                    }
                    else -> throw IllegalArgumentException("JSON 对象缺少逗号或结束符 (位置 $index)")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            skipWhitespace()
            val result = ArrayList<Any?>()
            if (peek() == ']') {
                index++
                return result
            }
            while (true) {
                result.add(parseValue())
                skipWhitespace()
                when (peek()) {
                    ',' -> index++
                    ']' -> {
                        index++
                        return result
                    }
                    else -> throw IllegalArgumentException("JSON 数组缺少逗号或结束符 (位置 $index)")
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (index < text.length) {
                val ch = text[index++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (isAtEnd()) throw IllegalArgumentException("JSON 字符串转义未闭合")
                        when (val esc = text[index++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (index + 4 > text.length) {
                                    throw IllegalArgumentException("JSON Unicode 转义不完整")
                                }
                                val hex = text.substring(index, index + 4)
                                val code = hex.toIntOrNull(16)
                                    ?: throw IllegalArgumentException("非法 Unicode 转义: \\u$hex")
                                sb.append(code.toChar())
                                index += 4
                            }
                            else -> throw IllegalArgumentException("不支持的转义字符: \\$esc")
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            throw IllegalArgumentException("JSON 字符串未闭合")
        }

        private fun parseNumber(): Number {
            val start = index
            if (peek() == '-') index++
            if (isAtEnd() || text[index] !in '0'..'9') {
                throw IllegalArgumentException("非法数字 (位置 $start)")
            }
            if (text[index] == '0') {
                index++
            } else {
                while (index < text.length && text[index] in '0'..'9') index++
            }
            var isFloating = false
            if (peek() == '.') {
                isFloating = true
                index++
                if (isAtEnd() || text[index] !in '0'..'9') {
                    throw IllegalArgumentException("非法小数 (位置 $start)")
                }
                while (index < text.length && text[index] in '0'..'9') index++
            }
            if (peek() == 'e' || peek() == 'E') {
                isFloating = true
                index++
                if (peek() == '+' || peek() == '-') index++
                if (isAtEnd() || text[index] !in '0'..'9') {
                    throw IllegalArgumentException("非法科学计数法 (位置 $start)")
                }
                while (index < text.length && text[index] in '0'..'9') index++
            }
            val raw = text.substring(start, index)
            return if (isFloating) {
                raw.toDoubleOrNull() ?: throw IllegalArgumentException("无法解析浮点数: $raw")
            } else {
                raw.toLongOrNull() ?: raw.toDoubleOrNull()
                    ?: throw IllegalArgumentException("无法解析整数: $raw")
            }
        }

        private fun parseLiteral(expected: String, value: Any?): Any? {
            if (!text.startsWith(expected, startIndex = index)) {
                throw IllegalArgumentException("期望字面量 $expected (位置 $index)")
            }
            index += expected.length
            return value
        }

        private fun expect(expected: Char) {
            if (isAtEnd() || text[index] != expected) {
                throw IllegalArgumentException("期望字符 '$expected' (位置 $index)")
            }
            index++
        }

        private fun peek(): Char? = if (index < text.length) text[index] else null

        private fun Char.isJsonWhitespace(): Boolean =
            this == ' ' || this == '\n' || this == '\r' || this == '\t'
    }
}
