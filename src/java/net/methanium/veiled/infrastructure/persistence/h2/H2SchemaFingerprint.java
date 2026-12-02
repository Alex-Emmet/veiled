package net.methanium.veiled.infrastructure.persistence.h2;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

final class H2SchemaFingerprint {
    private enum Kind { WORD, IDENTIFIER, STRING, NUMBER, SYMBOL }
    private record Token(Kind kind, String text) {
        boolean word(String expected) { return kind == Kind.WORD && text.equals(expected); }
        boolean symbol(String expected) { return kind == Kind.SYMBOL && text.equals(expected); }
    }

    static final String CONTRACT = "veiled-h2-script-structure-v2";

    enum Scope {
        PUBLIC(" SCHEMA PUBLIC"), MAP_STORAGE(" SCHEMA MAP_STORAGE"),
        PHOTOGRAPH_STORAGE(" SCHEMA PHOTOGRAPH_STORAGE"), NATIVE(" SCHEMA VEILED_NATIVE"), PROFILE("");

        private final String suffix;

        Scope(String suffix) { this.suffix = suffix; }
    }

    record CanonicalSchema(String contract, List<String> statements, byte[] sha256) {
        CanonicalSchema {
            statements = List.copyOf(statements);
            sha256 = sha256.clone();
        }

        @Override
        public byte[] sha256() { return sha256.clone(); }

        boolean matches(CanonicalSchema other) {
            return contract.equals(other.contract) && MessageDigest.isEqual(sha256, other.sha256);
        }
    }

    static final class UnsupportedGrammarException extends IllegalArgumentException {
        UnsupportedGrammarException(String message) { super(message); }
    }

    static List<String> script(Connection connection, Scope scope) throws SQLException {
        var script = new ArrayList<String>();
        try (var statement = connection.createStatement();
                var rows = statement.executeQuery("SCRIPT NODATA NOPASSWORDS NOSETTINGS" + scope.suffix)) {
            while (rows.next()) script.add(rows.getString(1));
        }
        return List.copyOf(script);
    }

    static CanonicalSchema read(Connection connection, Scope scope) throws SQLException {
        return canonicalize(script(connection, scope));
    }

    static CanonicalSchema canonicalize(List<String> script) {
        var statements = new ArrayList<String>();
        for (String statement : script) {
            var tokens = tokenize(statement);
            if (!tokens.isEmpty()) statements.add(canonical(tokens));
        }
        Collections.sort(statements);
        return new CanonicalSchema(CONTRACT, statements, sha256(encode(out -> {
            write(out, CONTRACT);
            out.writeInt(statements.size());
            for (String statement : statements) write(out, statement);
        })));
    }

    private static String canonical(List<Token> source) {
        var tokens = new ArrayList<>(source);
        if (tokens.size() >= 3 && tokens.get(0).word("CREATE")
                && (tokens.get(1).word("MEMORY") || tokens.get(1).word("CACHED"))
                && tokens.get(2).word("TABLE")) {
            tokens.set(1, new Token(Kind.WORD, "CACHED"));
        }
        boolean[] omitted = new boolean[tokens.size()];
        if (tokens.size() >= 3 && tokens.get(0).word("CREATE")
                && tokens.get(1).word("CACHED") && tokens.get(2).word("TABLE")) {
            stripTableStatistics(tokens, omitted);
        }
        return Base64.getEncoder().encodeToString(encode(out -> {
            for (int i = 0; i < tokens.size(); i++) {
                if (omitted[i]) continue;
                out.writeByte(tokens.get(i).kind().ordinal());
                write(out, tokens.get(i).text());
            }
        }));
    }

    private static void stripTableStatistics(List<Token> tokens, boolean[] omitted) {
        int depth = 0;
        int columnStart = -1;
        boolean found = false;
        for (int index = 3; index < tokens.size(); index++) {
            var token = tokens.get(index);
            if (token.symbol("(")) {
                if (depth++ == 0) { columnStart = index + 1; found = true; }
            } else if (token.symbol(")")) {
                if (--depth < 0) throw new UnsupportedGrammarException("Unbalanced schema SQL");
                if (depth == 0) {
                    stripColumnStatistics(tokens, omitted, columnStart, index);
                    return;
                }
            } else if (depth == 1 && token.symbol(",")) {
                stripColumnStatistics(tokens, omitted, columnStart, index);
                columnStart = index + 1;
            }
        }
        if (!found || depth != 0) throw new UnsupportedGrammarException("Unsupported CREATE TABLE script");
    }

    private static void stripColumnStatistics(List<Token> tokens, boolean[] omitted, int start, int end) {
        // Pinned H2 SCRIPT quotes column identifiers. Table constraints are not columns.
        if (start >= end || tokens.get(start).kind() != Kind.IDENTIFIER) return;
        int tail = end;
        if (tail >= start + 2 && tokens.get(tail - 2).word("NOT") && tokens.get(tail - 1).word("NULL")) tail -= 2;
        if (tail >= start + 3 && tokens.get(tail - 2).word("SELECTIVITY")
                && tokens.get(tail - 1).kind() == Kind.NUMBER) {
            omitted[tail - 2] = true;
            omitted[tail - 1] = true;
        }
        // Unknown column-level placement is a compatibility failure, not a rewrite guess.
        int depth = 0;
        for (int i = start + 1; i < end; i++) {
            if (tokens.get(i).symbol("(")) depth++;
            else if (tokens.get(i).symbol(")")) depth--;
            else if (depth == 0 && tokens.get(i).word("SELECTIVITY") && !omitted[i])
                throw new UnsupportedGrammarException("Unsupported SELECTIVITY clause placement");
        }
    }

    private static List<Token> tokenize(String sql) {
        var result = new ArrayList<Token>();
        for (int i = 0; i < sql.length();) {
            char current = sql.charAt(i);
            if (Character.isWhitespace(current)) { i++; continue; }
            if (sql.startsWith("--", i)) {
                i += 2;
                while (i < sql.length() && sql.charAt(i) != '\n' && sql.charAt(i) != '\r') i++;
                continue;
            }
            if (sql.startsWith("/*", i)) {
                i += 2;
                int nested = 1;
                while (nested != 0 && i < sql.length()) {
                    if (sql.startsWith("/*", i)) { nested++; i += 2; }
                    else if (sql.startsWith("*/", i)) { nested--; i += 2; }
                    else i++;
                }
                if (nested != 0) throw new UnsupportedGrammarException("Unterminated SQL comment");
                continue;
            }
            int start = i;
            if (current == '\'' || current == '"') {
                i++;
                boolean closed = false;
                while (i < sql.length()) {
                    if (sql.charAt(i++) == current) {
                        if (i < sql.length() && sql.charAt(i) == current) i++;
                        else { closed = true; break; }
                    }
                }
                if (!closed) throw new UnsupportedGrammarException("Unterminated quoted SQL value");
                result.add(new Token(current == '\'' ? Kind.STRING : Kind.IDENTIFIER, sql.substring(start, i)));
            } else if (Character.isLetter(current) || current == '_') {
                i++;
                while (i < sql.length() && (Character.isLetterOrDigit(sql.charAt(i)) || sql.charAt(i) == '_')) i++;
                result.add(new Token(Kind.WORD, sql.substring(start, i).toUpperCase(Locale.ROOT)));
            } else if (current >= '0' && current <= '9') {
                i++;
                while (i < sql.length() && sql.charAt(i) >= '0' && sql.charAt(i) <= '9') i++;
                result.add(new Token(Kind.NUMBER, sql.substring(start, i)));
            } else {
                if (current == '$') throw new UnsupportedGrammarException("Dollar quoting is outside the pinned SCRIPT grammar");
                result.add(new Token(Kind.SYMBOL, sql.substring(i, ++i)));
            }
        }
        return result;
    }

    @FunctionalInterface private interface Encoder { void write(DataOutputStream out) throws IOException; }
    private static byte[] encode(Encoder encoder) {
        var buffer = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(buffer)) { encoder.write(out); }
        catch (IOException impossible) { throw new IllegalStateException(impossible); }
        return buffer.toByteArray();
    }
    private static void write(DataOutputStream out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }
    private static byte[] sha256(byte[] bytes) {
        try { return MessageDigest.getInstance("SHA-256").digest(bytes); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
