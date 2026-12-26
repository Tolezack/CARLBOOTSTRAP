package git.artdeell.dnbootstrap;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;

/**
 * Converts the JSON dialect documented by Vintage Story into strict JSON for
 * Android's org.json parser. This is intentionally the Vintage Story subset,
 * not full JSON5: comments, unquoted identifier keys, single-quoted strings,
 * trailing commas, hexadecimal numbers, Infinity and NaN are handled.
 *
 * Game files are never rewritten; normalization happens in memory only.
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
                    // A comment is whitespace. Keep the line ending for diagnostics.
                    out.append(' ');
                    i += 2;
                    while (i < source.length() && source.charAt(i) != '\n'
                            && source.charAt(i) != '\r') i++;
                    continue;
                }
                if (next == '*') {
                    int close = source.indexOf("*/", i + 2);
                    if (close < 0) throw syntax("comentário de bloco não terminado", i);

                    // Preserve line breaks and token separation. Removing a comment
                    // without whitespace could merge two adjacent identifiers.
                    out.append(' ');
                    for (int n = i + 2; n < close; n++) {
                        char inside = source.charAt(n);
                        if (inside == '\n' || inside == '\r') out.append(inside);
                    }
                    out.append(' ');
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
                    case '"':
                        out.append("\\\"");
                        break;
                    case '\'':
                        out.append('\'');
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
                    case 'u':
                        if (i + 4 > source.length()) {
                            throw syntax("escape Unicode incompleto", i - 2);
                        }
                        out.append("\\u").append(source, i, i + 4);
                        for (int n = 0; n < 4; n++) {
                            if (!isHex(source.charAt(i + n))) {
                                throw syntax("escape Unicode inválido", i - 2);
                            }
                        }
                        i += 4;
                        break;
                    case '\n':
                    case '\r':
                        throw syntax("quebra de linha escapada não suportada pelo Vintage Story", i - 2);
                    default:
                        throw syntax("escape não suportado pelo Vintage Story: \\" + escaped, i - 2);
                }
                continue;
            }
            if (quote == '\'' && c == '"') {
                // A raw double quote is legal inside a single-quoted VS string,
                // but must be escaped after converting the delimiter to JSON ".
                out.append("\\\"");
                continue;
            }
            if (c == '\n' || c == '\r' || c < 0x20) {
                throw syntax("caractere de controle sem escape em string", i - 1);
            }
            if (c == '\u2028' || c == '\u2029') appendUnicodeEscape(out, c);
            else out.append(c);
        }
        throw syntax("string não terminada", start);
    }

    private static String normalizeBareTokens(String source) {
        StringBuilder out = new StringBuilder(source.length() + 32);
        int i = 0;
        while (i < source.length()) {
            char c = source.charAt(i);
            if (c == '"') {
                i = copyJsonString(source, i, out);
                continue;
            }
            if (c == ',') {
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
                } else if ("NaN".equals(token) || "Infinity".equals(token)) {
                    // org.json cannot represent non-finite numbers in strict JSON.
                    // The profile mesh does not use these values as coordinates.
                    out.append("null");
                } else {
                    out.append(token);
                }
                i = end;
                continue;
            }
            if (c == '-' || c == '.' || Character.isDigit(c)) {
                int end = scanValueToken(source, i);
                String token = source.substring(i, end);
                String normalized = normalizeNumber(token);
                out.append(normalized == null ? token : normalized);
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
        if ("Infinity".equals(token) || "-Infinity".equals(token)
                || "NaN".equals(token) || "-NaN".equals(token)) return "null";

        boolean negative = token.startsWith("-");
        String unsigned = negative ? token.substring(1) : token;
        try {
            if (unsigned.startsWith("0x") || unsigned.startsWith("0X")) {
                BigInteger parsed = new BigInteger(unsigned.substring(2), 16);
                return (negative ? parsed.negate() : parsed).toString();
            }

            String value = token;
            if (value.startsWith(".")) value = "0" + value;
            else if (value.startsWith("-.")) value = "-0" + value.substring(1);
            if (value.endsWith(".")) value += "0";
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
        // Vintage Story uses JavaScript identifiers, not arbitrary hyphenated keys.
        return Character.isLetterOrDigit(c) || c == '_' || c >= 0x80;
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
