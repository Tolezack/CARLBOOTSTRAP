package git.artdeell.dnbootstrap;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;

/**
 * Converts Vintage Story's JSON5-style asset syntax into strict JSON for Android's
 * org.json parser. Vintage Story assets allow comments, unquoted keys, single-quoted
 * strings and trailing commas; strict Android JSON rejects those valid game assets.
 *
 * The input is read-only. This class never rewrites game assets or world data.
 */
public final class CarlJson5 {
    private CarlJson5() {}

    public static JSONObject parseObject(byte[] utf8) throws JSONException {
        return new JSONObject(normalize(decode(utf8)));
    }

    public static JSONArray parseArray(byte[] utf8) throws JSONException {
        return new JSONArray(normalize(decode(utf8)));
    }

    static String normalize(String source) {
        if (source == null) throw new IllegalArgumentException("JSON ausente");
        if (!source.isEmpty() && source.charAt(0) == '\ufeff') {
            source = source.substring(1);
        }
        return normalizeBareTokens(stripCommentsAndNormalizeStrings(source));
    }

    private static String decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("arquivo JSON vazio");
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static String stripCommentsAndNormalizeStrings(String source) {
        StringBuilder out = new StringBuilder(source.length());
        int i = 0;
        while (i < source.length()) {
            char c = source.charAt(i);
            if (c == '/' && i + 1 < source.length()) {
                char next = source.charAt(i + 1);
                if (next == '/') {
                    i += 2;
                    while (i < source.length() && source.charAt(i) != '\n'
                            && source.charAt(i) != '\r') i++;
                    continue;
                }
                if (next == '*') {
                    int close = source.indexOf("*/", i + 2);
                    if (close < 0) {
                        throw syntax("comentário de bloco não terminado", i);
                    }
                    i = close + 2;
                    continue;
                }
            }
            if (c == '"' || c == '\'') {
                i = appendQuotedString(source, i, c, out);
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private static int appendQuotedString(String source, int start, char quote,
                                          StringBuilder out) {
        out.append('"');
        int i = start + 1;
        while (i < source.length()) {
            char c = source.charAt(i++);
            if (c == quote) {
                out.append('"');
                return i;
            }
            if (c == '\\') {
                if (i >= source.length()) throw syntax("escape incompleto", i - 1);
                char escaped = source.charAt(i++);
                switch (escaped) {
                    case '\n':
                        continue;
                    case '\r':
                        if (i < source.length() && source.charAt(i) == '\n') i++;
                        continue;
                    case '\'':
                        // A single quote needs no escaping in strict JSON strings.
                        out.append('\'');
                        break;
                    case '"':
                        out.append("\\\"");
                        break;
                    case '\\':
                        out.append("\\\\");
                        break;
                    case 'b':
                    case 'f':
                    case 'n':
                    case 'r':
                    case 't':
                        out.append('\\').append(escaped);
                        break;
                    case 'v':
                        out.append("\\u000b");
                        break;
                    case '0':
                        if (i < source.length() && Character.isDigit(source.charAt(i))) {
                            throw syntax("escape octal não suportado", i - 2);
                        }
                        out.append("\\u0000");
                        break;
                    case 'x':
                        if (i + 2 > source.length()) throw syntax("escape hexadecimal incompleto", i - 2);
                        out.append("\\u00").append(source, i, i + 2);
                        if (!isHex(source.charAt(i)) || !isHex(source.charAt(i + 1))) {
                            throw syntax("escape hexadecimal inválido", i - 2);
                        }
                        i += 2;
                        break;
                    case 'u':
                        if (i + 4 > source.length()) throw syntax("escape Unicode incompleto", i - 2);
                        out.append("\\u").append(source, i, i + 4);
                        for (int n = 0; n < 4; n++) {
                            if (!isHex(source.charAt(i + n))) {
                                throw syntax("escape Unicode inválido", i - 2);
                            }
                        }
                        i += 4;
                        break;
                    default:
                        // JSON5 permits escaping otherwise-unescapable characters.
                        out.append(escaped);
                        break;
                }
                continue;
            }
            if (c == '\n' || c == '\r') {
                throw syntax("quebra de linha sem escape em string", i - 1);
            }
            if (c < 0x20 || c == '\u2028' || c == '\u2029') {
                appendUnicodeEscape(out, c);
            } else {
                out.append(c);
            }
        }
        throw syntax("string não terminada", start);
    }

    private static String normalizeBareTokens(String source) {
        StringBuilder out = new StringBuilder(source.length() + 32);
        int i = 0;
        while (i < source.length()) {
            char c = source.charAt(i);
            if (c == '"') {
                int end = copyJsonString(source, i, out);
                i = end;
                continue;
            }
            if (c == ',') {
                // Remove JSON5 trailing commas immediately before a closing bracket or brace.
                int next = skipWhitespace(source, i + 1);
                if (next < source.length()
                        && (source.charAt(next) == '}' || source.charAt(next) == ']')) {
                    i++;
                    continue;
                }
                out.append(c);
                i++;
                continue;
            }
            if (isIdentifierStart(c)) {
                int end = i + 1;
                while (end < source.length() && isIdentifierPart(source.charAt(end))) end++;
                int after = skipWhitespace(source, end);
                String token = source.substring(i, end);
                if (after < source.length() && source.charAt(after) == ':') {
                    out.append('"').append(token).append('"');
                } else if ("NaN".equals(token) || "Infinity".equals(token)
                        || "undefined".equals(token)) {
                    out.append("null");
                } else {
                    out.append(token);
                }
                i = end;
                continue;
            }
            if (c == '+' || c == '-' || c == '.' || Character.isDigit(c)) {
                int end = scanValueToken(source, i);
                String token = source.substring(i, end);
                String normalized = normalizeNumber(token);
                if (normalized == null) out.append(token);
                else out.append(normalized);
                i = end;
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private static int copyJsonString(String source, int start, StringBuilder out) {
        int i = start;
        out.append(source.charAt(i++));
        while (i < source.length()) {
            char c = source.charAt(i++);
            out.append(c);
            if (c == '\\' && i < source.length()) {
                out.append(source.charAt(i++));
            } else if (c == '"') {
                return i;
            }
        }
        return i;
    }

    private static int scanValueToken(String source, int start) {
        int i = start;
        while (i < source.length()) {
            char c = source.charAt(i);
            if (Character.isWhitespace(c) || c == ',' || c == '}' || c == ']'
                    || c == '[' || c == '{' || c == ':') break;
            i++;
        }
        return Math.max(start + 1, i);
    }

    private static String normalizeNumber(String token) {
        if (token == null || token.isEmpty()) return null;
        if ("Infinity".equals(token) || "+Infinity".equals(token)
                || "-Infinity".equals(token) || "NaN".equals(token)
                || "+NaN".equals(token) || "-NaN".equals(token)) return "null";
        String value = token.startsWith("+") ? token.substring(1) : token;
        boolean negative = value.startsWith("-");
        String unsigned = negative ? value.substring(1) : value;
        try {
            if (unsigned.startsWith("0x") || unsigned.startsWith("0X")) {
                BigInteger parsed = new BigInteger(unsigned.substring(2), 16);
                return (negative ? parsed.negate() : parsed).toString();
            }
            if (value.startsWith(".")) value = "0" + value;
            else if (value.startsWith("-.")) value = "-0" + value.substring(1);
            else if (value.endsWith(".")) value += "0";
            // BigDecimal also accepts JSON5 leading-zero decimals and exponents.
            return new BigDecimal(value).toString();
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static int skipWhitespace(String value, int from) {
        int i = from;
        while (i < value.length() && Character.isWhitespace(value.charAt(i))) i++;
        return i;
    }

    private static boolean isIdentifierStart(char c) {
        return Character.isLetter(c) || c == '_' || c == '$' || c >= 0x80;
    }

    private static boolean isIdentifierPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c >= 0x80 || c == '-';
    }

    private static boolean isHex(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }

    private static void appendUnicodeEscape(StringBuilder out, char c) {
        final char[] hex = "0123456789abcdef".toCharArray();
        out.append("\\u")
                .append(hex[(c >> 12) & 0xf])
                .append(hex[(c >> 8) & 0xf])
                .append(hex[(c >> 4) & 0xf])
                .append(hex[c & 0xf]);
    }

    private static IllegalArgumentException syntax(String message, int index) {
        return new IllegalArgumentException(message + " na posição " + Math.max(0, index));
    }
}
